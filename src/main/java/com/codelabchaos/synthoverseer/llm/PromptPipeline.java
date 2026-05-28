package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.ToolCall;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.ToolRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The end-to-end orchestrator for one LLM round-trip: {@code system prompt + live player
 * context + user prompt} → {@code ChatRequest} → off-thread HTTP → response → completion
 * callback hopped back to the world thread.
 *
 * <p>This is the seam Story 2.Y carves out so the two surfaces that talk to the LLM
 * ({@code OsCommand}'s {@code /os <prompt>} and {@code OverseerPromptPage}'s in-UI chat) share
 * the full flow rather than reimplementing the threading/error/build dance each time. It also
 * pins the extension point for M3+ work: streaming, tool-call rounds, conversation memory,
 * rate limiting — all of those wrap or replace this class, with no caller changes required.
 *
 * <h2>Threading contract</h2>
 *
 * <ul>
 *   <li>{@link #send} <b>must</b> be called on the world thread (the caller's
 *       {@code Store<EntityStore>} access already requires it; context providers read live
 *       components during request construction).</li>
 *   <li>The HTTP call runs on the plugin's {@code Overseer-LLM} executor (single-threaded
 *       daemon) so the world thread is never blocked.</li>
 *   <li>The {@link Completion} callback is <b>always</b> dispatched via
 *       {@link World#execute(Runnable)} so it lands on the world thread — safe to call
 *       {@code rebuild()} / {@code sendUpdate()} / chat / spawn / any SDK operation from
 *       inside it. This is the rule that {@code rebuild()} alone enforces with
 *       {@code Store.assertThread} — see {@code customui-learnings.md}.</li>
 *   <li>The callback is invoked exactly once per {@link #send}, with exactly one of
 *       {@code response} or {@code error} non-null. {@link Completion} implementations should
 *       not throw — anything they throw is swallowed inside the world's task queue.</li>
 * </ul>
 *
 * <h2>Sequence (one call)</h2>
 *
 * <pre>{@code
 *  caller (world thread)        Overseer-LLM thread             OpenRouter/LM-Studio/...
 *  ────────────────────────────────────────────────────────────────────────────────────────
 *  send(sys, user, ref, ...) ─┐
 *    PromptBuilder.build()    │  ← gathers live context here
 *    submit(task) ────────────┼──► task.run()
 *                             │     LlmClient.chat(req) ──HTTP──► /chat/completions
 *                             │                          ◄──HTTP── 200 OK + body
 *                             │     world.execute(λ) ──┐
 *                             │                       │
 *  completion.onComplete() ◄──┘ ◄─────────────────────┘  ← world-thread hop
 * }</pre>
 *
 * <h2>Logging</h2>
 *
 * Every call gets a sequence id ({@code [pipeline #N]}) that pairs with {@code OpenAiClient}'s
 * own {@code [llm #M]} ids in the server log. Reading them together gives the full per-call
 * trace: submit → request body → HTTP status → response body → decode → completion fired.
 */
public final class PromptPipeline {

    private static final Logger LOG = Logger.getLogger(PromptPipeline.class.getName());
    private static final AtomicLong CALL_COUNTER = new AtomicLong();
    /** Bound on tool-call rounds per send to prevent a runaway model from looping forever. */
    private static final int MAX_TOOL_ROUNDS = 5;

    /**
     * Callback fired on the world thread when {@link #send} resolves. Exactly one of
     * {@code response} or {@code error} is non-null; the other is {@code null}.
     *
     * <p>Implementations should treat this as the final step of the call — do not re-enter
     * {@link #send} synchronously (use a fresh {@link #send} from a follow-up event/action
     * instead).
     */
    @FunctionalInterface
    public interface Completion {
        void onComplete(@Nullable ChatResponse response, @Nullable Throwable error);
    }

    private final SynthOverseerPlugin plugin;

    public PromptPipeline(@Nonnull SynthOverseerPlugin plugin) {
        this.plugin = plugin;
    }

    /**
     * Build a request, dispatch it off-thread, deliver the result back on the world thread.
     *
     * @param systemPrompt    surface-specific instructions (chat-tone for {@code /os}, panel-tone
     *                        for the UI page, etc.). Context segments from
     *                        {@link com.codelabchaos.synthoverseer.context.ContextRegistry} are
     *                        appended automatically.
     * @param userPrompt      the player's input, already trimmed/validated by the caller.
     * @param playerEntity    nullable — when non-null and valid, all enabled context providers
     *                        gather from this entity. Null (or invalid) skips context entirely;
     *                        useful for RCON/console invocations that have no player attached.
     * @param store           world's entity store; passed through to context providers and used
     *                        to derive the world reference when {@code world} isn't provided.
     * @param world           target world for the completion thread hop. Caller already has it
     *                        — for commands it's a method parameter; for pages it's
     *                        {@code store.getExternalData().getWorld()}.
     * @param completion      invoked on the world thread when the call resolves.
     */
    public void send(@Nonnull String systemPrompt,
                     @Nonnull String userPrompt,
                     @Nullable Ref<EntityStore> playerEntity,
                     @Nonnull Store<EntityStore> store,
                     @Nonnull World world,
                     @Nonnull Completion completion) {
        long callId = CALL_COUNTER.incrementAndGet();

        ChatRequest request = buildRequest(systemPrompt, userPrompt, playerEntity, store);

        boolean hasPlayer = playerEntity != null && playerEntity.isValid();
        LOG.info("[pipeline #" + callId + "] submit"
                + " (prompt-len=" + userPrompt.length()
                + ", ctx-providers=" + plugin.contextRegistry().providers().size()
                + ", player=" + hasPlayer + ")");

        plugin.executor().submit(() -> {
            long t0 = System.currentTimeMillis();
            try {
                ChatResponse response = runWithToolLoop(callId, request, playerEntity, store, world);
                long elapsed = System.currentTimeMillis() - t0;
                LOG.info("[pipeline #" + callId + "] resolved in " + elapsed + "ms"
                        + " (stub=" + response.stub() + ", content-len=" + response.content().length() + ")");
                world.execute(() -> dispatchSafely(callId, completion, response, null));
            } catch (Throwable e) {
                long elapsed = System.currentTimeMillis() - t0;
                LOG.log(Level.WARNING, "[pipeline #" + callId + "] failed after " + elapsed + "ms", e);
                world.execute(() -> dispatchSafely(callId, completion, null, e));
            }
        });
    }

    /**
     * Run the request through the LLM. If the response carries {@code tool_calls}, dispatch
     * each via {@link ToolRegistry}, append the assistant message + tool results to the
     * conversation, and re-send. Loop until the model returns a tool-call-free response or we
     * hit {@link #MAX_TOOL_ROUNDS}.
     *
     * <p>Runs entirely on the executor thread. Tool implementations that need world-thread
     * access hop themselves via {@code ToolCallContext.world().execute(...)}.
     */
    @Nonnull
    private ChatResponse runWithToolLoop(long callId,
                                         @Nonnull ChatRequest initial,
                                         @Nullable Ref<EntityStore> playerEntity,
                                         @Nonnull Store<EntityStore> store,
                                         @Nonnull World world) {
        ToolRegistry tools = plugin.toolRegistry();
        OverseerConfig config = plugin.config();
        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);

        ChatRequest request = initial;
        List<ChatMessage> conversation = new ArrayList<>(request.messages());

        for (int round = 0; round < MAX_TOOL_ROUNDS; round++) {
            ChatResponse response = plugin.llmClient().chat(request);

            if (!response.hasToolCalls()) {
                if (round > 0) {
                    LOG.info("[pipeline #" + callId + "] tool-loop done after " + round + " round(s)");
                }
                return response;
            }

            // Model wants tools. Run them and feed results back.
            LOG.info("[pipeline #" + callId + "] round " + (round + 1) + ": "
                    + response.toolCalls().size() + " tool call(s) requested");
            conversation.add(ChatMessage.assistantToolCalls(response.content(), response.toolCalls()));
            for (ToolCall call : response.toolCalls()) {
                String result = tools.execute(config, call.name(), call.argumentsJson(), toolCtx);
                conversation.add(ChatMessage.toolResult(call.id(), result));
            }
            request = request.withMessages(List.copyOf(conversation));
        }

        // Hit the round cap — return the last response (still has tool_calls, no final text).
        // Caller's onComplete handler will render whatever content it carries (typically empty)
        // and the user sees a stub message. Better than an exception which loses progress.
        LOG.warning("[pipeline #" + callId + "] hit MAX_TOOL_ROUNDS=" + MAX_TOOL_ROUNDS
                + " without a final answer — returning last (tool-call-bearing) response.");
        return plugin.llmClient().chat(request);  // one more shot for a clean exit
    }

    @Nonnull
    private ChatRequest buildRequest(@Nonnull String systemPrompt,
                                     @Nonnull String userPrompt,
                                     @Nullable Ref<EntityStore> playerEntity,
                                     @Nonnull Store<EntityStore> store) {
        OverseerConfig config = plugin.config();
        String model = config.model() != null ? config.model() : "stub";

        ChatRequest base;
        if (playerEntity != null && playerEntity.isValid()) {
            base = plugin.promptBuilder().build(model, systemPrompt, userPrompt, config, playerEntity, store);
        } else {
            base = ChatRequest.singleTurn(model, systemPrompt, userPrompt);
        }

        // Advertise enabled tools to the model. Empty array → field omitted entirely by
        // ChatRequest encoder, which keeps requests cheap on providers that don't support tools.
        ToolRegistry tools = plugin.toolRegistry();
        if (tools.hasEnabledTools(config)) {
            String toolsJson = tools.toolsJsonForRequest(config);
            base = new ChatRequest(base.model(), base.messages(),
                    base.temperature(), base.maxTokens(), toolsJson);
        }
        return base;
    }

    /** Guard the callback so a buggy completion can't kill the world's task queue silently. */
    private static void dispatchSafely(long callId,
                                       @Nonnull Completion completion,
                                       @Nullable ChatResponse response,
                                       @Nullable Throwable error) {
        try {
            completion.onComplete(response, error);
        } catch (Throwable t) {
            LOG.log(Level.SEVERE, "[pipeline #" + callId + "] completion callback threw", t);
        }
    }
}
