package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.ui.ConversationStore;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCall;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.ToolRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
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
    /**
     * Bound on tool-call rounds per send to prevent a runaway model from looping forever.
     * Intent profiles choose the exact cap. General build/village turns are intentionally low;
     * script turns can use more rounds because script calls carry lower budget cost.
     */
    private static final int MAX_CASUAL_TOOL_ROUNDS = 0;
    private static final int MAX_WORLD_TOOL_ROUNDS = 3;
    private static final int MAX_BUILD_TOOL_ROUNDS = 5;
    private static final int MAX_SCRIPT_TOOL_ROUNDS = 20;
    private static final int MAX_ADMIN_TOOL_ROUNDS = 4;
    private static final double MAX_TOTAL_TOOL_COST = 35.0D;
    private static final int FINAL_TOOL_RESULTS_TO_SUMMARIZE = 8;
    private static final int FINAL_TOOL_RESULT_CHARS = 700;
    /** Watchdog log cadence — emits "[pipeline #N] alive: phase=…, elapsed=…ms" while active. */
    private static final long WATCHDOG_INTERVAL_MS = 5_000L;

    private static final Set<String> BASE_CONTEXT = set(
            "world-info",
            "player-info",
            "memory-index",
            "recent-placements",
            "overseer-avatar");

    private static final Set<String> BUILD_CONTEXT = set(
            "world-info",
            "player-info",
            "memory-index",
            "recent-placements",
            "overseer-avatar",
            "creator-primer",
            "construction-blocks-primer",
            "saved-prefabs",
            "lidar");

    private static final Set<String> VILLAGE_CONTEXT = set(
            "world-info",
            "player-info",
            "memory-index",
            "recent-placements",
            "overseer-avatar",
            "creator-primer",
            "saved-prefabs",
            "lidar");

    private static final Set<String> SCRIPT_CONTEXT = set(
            "world-info",
            "player-info",
            "memory-index",
            "recent-placements",
            "overseer-avatar",
            "runtime-context",
            "creator-primer");

    private static final Set<String> ADMIN_CONTEXT = set(
            "world-info",
            "player-info",
            "memory-index",
            "recent-placements",
            "overseer-avatar",
            "admin-primer",
            "console-commands-primer",
            "runtime-context");

    private static final Set<String> WORLD_TOOLS = set(
            "query_surroundings",
            "prospect_blocks",
            "scan_terrain",
            "route_path",
            "search_npc",
            "npc_details",
            "lookup_loot",
            "list_mobs",
            "inspect_mob",
            "lookup_recipe",
            "bench_recipes",
            "craftable_from_inventory",
            "get_spawn_point",
            "get_time",
            "get_weather",
            "search_catalog",
            "recall",
            "list_memories");

    private static final Set<String> BUILD_TOOLS = set(
            "query_surroundings",
            "scan_terrain",
            "prospect_blocks",
            "place_blocks",
            "place_marker_stack",
            "prefab_placement_sonar",
            "preview_prefab",
            "nudge_prefab_preview",
            "confirm_prefab_preview",
            "cancel_prefab_preview",
            "place_prefab",
            "search_prefabs",
            "prefab_details",
            "list_placements",
            "undo_last_placement",
            "undo_last_n_placements",
            "remove_placement",
            "highlight_volume",
            "list_highlights",
            "clear_highlight",
            "set_voxel_tag",
            "list_voxel_tags",
            "remove_voxel_tag",
            "list_block_roles",
            "propose_building",
            "revise_spec",
            "materialize_building",
            "plan_village",
            "undo_village_plan",
            "save_prefab",
            "list_saved_prefabs",
            "rate_prefab",
            "run_builder_command",
            "list_builder_commands",
            "search_catalog");

    private static final Set<String> VILLAGE_TOOLS = set(
            "query_surroundings",
            "scan_terrain",
            "prospect_blocks",
            "place_blocks",
            "place_marker_stack",
            "prefab_placement_sonar",
            "place_prefab",
            "search_prefabs",
            "prefab_details",
            "list_placements",
            "undo_last_placement",
            "undo_last_n_placements",
            "remove_placement",
            "highlight_volume",
            "list_block_roles",
            "plan_village",
            "undo_village_plan",
            "propose_building",
            "materialize_building",
            "search_catalog");

    private static final Set<String> SCRIPT_TOOLS = set(
            "lua_api",
            "list_scripts",
            "read_script",
            "save_script",
            "check_script",
            "run_script",
            "start_tick_script",
            "list_tick_scripts",
            "stop_tick_script",
            "delete_script",
            "query_surroundings",
            "scan_terrain",
            "place_blocks",
            "list_placements",
            "undo_last_placement",
            "get_time",
            "get_weather");

    private static final Set<String> ADMIN_TOOLS = set(
            "overseer_status",
            "set_overseer_visibility",
            "move_overseer",
            "set_yolo_next_prompt",
            "list_commands",
            "exec_command",
            "read_server_log",
            "get_time",
            "get_weather");

    private static final IntentProfile CASUAL_PROFILE =
            new IntentProfile("casual", BASE_CONTEXT, Set.of(), MAX_CASUAL_TOOL_ROUNDS);
    private static final IntentProfile WORLD_PROFILE =
            new IntentProfile("world", BASE_CONTEXT, WORLD_TOOLS, MAX_WORLD_TOOL_ROUNDS);
    private static final IntentProfile BUILD_PROFILE =
            new IntentProfile("build", BUILD_CONTEXT, BUILD_TOOLS, MAX_BUILD_TOOL_ROUNDS);
    private static final IntentProfile VILLAGE_PROFILE =
            new IntentProfile("village", VILLAGE_CONTEXT, VILLAGE_TOOLS, MAX_BUILD_TOOL_ROUNDS);
    private static final IntentProfile SCRIPT_PROFILE =
            new IntentProfile("script", SCRIPT_CONTEXT, SCRIPT_TOOLS, MAX_SCRIPT_TOOL_ROUNDS);
    private static final IntentProfile ADMIN_PROFILE =
            new IntentProfile("admin", ADMIN_CONTEXT, ADMIN_TOOLS, MAX_ADMIN_TOOL_ROUNDS);

    private record IntentProfile(String name,
                                 Set<String> contextProviders,
                                 Set<String> toolNames,
                                 int maxToolRounds) {}

    private record PreparedRequest(ChatRequest request, IntentProfile profile) {}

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

    /**
     * Optional callback for visible progress during a long pipeline call. Fired on the world
     * thread at meaningful boundaries — start of each LLM round, after tool execution, and
     * on retries. Used by call sites to keep the player informed AND to generate a steady
     * server→client packet stream (we've seen 30+s of LLM silence correlate with QUIC
     * loopback-stall disconnects — periodic packets keep the link warm).
     *
     * <p>Implementations should be fast (typically a single chat / UI update). They are not
     * dispatched if the call resolves on the first round with no tool use.
     */
    @FunctionalInterface
    public interface ProgressListener {
        void onProgress(@Nonnull String message);

        /** No-op default. */
        ProgressListener NOOP = msg -> {};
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
        send(systemPrompt, userPrompt, playerEntity, store, world, ProgressListener.NOOP, completion);
    }

    /** Overload with a progress listener; see {@link ProgressListener} for the contract. */
    public void send(@Nonnull String systemPrompt,
                     @Nonnull String userPrompt,
                     @Nullable Ref<EntityStore> playerEntity,
                     @Nonnull Store<EntityStore> store,
                     @Nonnull World world,
                     @Nonnull ProgressListener progress,
                     @Nonnull Completion completion) {
        send(systemPrompt, userPrompt, null, ConversationStore.Role.USER,
                playerEntity, store, world, progress, completion);
    }

    /** Same pipeline call, but with a cleaner persisted conversation line than the raw LLM prompt. */
    public void sendWithConversationText(@Nonnull String systemPrompt,
                                         @Nonnull String userPrompt,
                                         @Nonnull String conversationUserText,
                                         @Nonnull ConversationStore.Role conversationRole,
                                         @Nullable Ref<EntityStore> playerEntity,
                                         @Nonnull Store<EntityStore> store,
                                         @Nonnull World world,
                                         @Nonnull ProgressListener progress,
                                         @Nonnull Completion completion) {
        send(systemPrompt, userPrompt, conversationUserText, conversationRole,
                playerEntity, store, world, progress, completion);
    }

    private void send(@Nonnull String systemPrompt,
                      @Nonnull String userPrompt,
                      @Nullable String conversationUserText,
                      @Nonnull ConversationStore.Role conversationRole,
                      @Nullable Ref<EntityStore> playerEntity,
                      @Nonnull Store<EntityStore> store,
                      @Nonnull World world,
                      @Nonnull ProgressListener progress,
                      @Nonnull Completion completion) {
        long callId = CALL_COUNTER.incrementAndGet();

        UUID playerUuid = resolvePlayerUuid(playerEntity, store);
        PreparedRequest prepared = buildRequest(systemPrompt, userPrompt, playerEntity, store, playerUuid);
        ChatRequest request = prepared.request();
        IntentProfile profile = prepared.profile();
        if (playerUuid != null) {
            String displayText = conversationUserText == null ? userPrompt : conversationUserText;
            if (conversationRole == ConversationStore.Role.YOLO) {
                plugin.conversationStore().appendYolo(playerUuid, displayText);
            } else {
                plugin.conversationStore().appendUser(playerUuid, displayText);
            }
        }

        boolean hasPlayer = playerEntity != null && playerEntity.isValid();
        LOG.info("[pipeline #" + callId + "] submit"
                + " (prompt-len=" + userPrompt.length()
                + ", intent=" + profile.name()
                + ", ctx-allowed=" + profile.contextProviders().size()
                + ", tools-allowed=" + profile.toolNames().size()
                + ", tool-round-cap=" + profile.maxToolRounds()
                + ", player=" + hasPlayer + ")");

        // Wrap the caller's listener so each fire hops back to the world thread. The
        // listener body is therefore safe to call CommandContext.sendMessage / page.rebuild
        // / page.sendUpdate directly without further synchronization.
        ProgressListener worldThreaded = msg -> world.execute(() -> {
            try {
                progress.onProgress(msg);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[pipeline #" + callId + "] progress listener threw", t);
            }
        });

        // Phase tracker shared with the watchdog daemon. Read on every watchdog tick;
        // written at each meaningful transition in the pipeline. Volatile-via-AtomicReference
        // for visibility — the watchdog runs on a separate daemon thread, not the executor.
        AtomicReference<String> phase = new AtomicReference<>("init");
        BusyParticleIndicator busyIndicator = BusyParticleIndicator.start(plugin, playerEntity, store, world, callId);

        plugin.executor().submit(() -> {
            long t0 = System.currentTimeMillis();
            Thread watchdog = startWatchdog(callId, t0, phase);
            try {
                phase.set("running-tool-loop");
                ChatResponse response = runWithToolLoop(callId, request, profile, playerEntity, store, world,
                        worldThreaded, phase);
                // Substitute Hytale ids → localized display names BEFORE the caller sees the
                // text. Raw response is still in the [llm #N] response body: log line, so we
                // retain full auditability of what the model actually emitted.
                phase.set("resolving-labels");
                response = withResolvedLabels(response);
                long elapsed = System.currentTimeMillis() - t0;
                LOG.info("[pipeline #" + callId + "] resolved in " + elapsed + "ms"
                        + " (stub=" + response.stub() + ", content-len=" + response.content().length() + ")");
                ChatResponse finalResponse = response;
                if (playerUuid != null) {
                    String text = finalResponse.content().isBlank() ? "(empty reply)" : finalResponse.content();
                    plugin.conversationStore().appendAssistant(playerUuid, text, toolNames(finalResponse.toolCalls()));
                }
                phase.set("dispatching-completion");
                long dispatchedAt = System.currentTimeMillis();
                world.execute(() -> {
                    long landedAfterMs = System.currentTimeMillis() - dispatchedAt;
                    if (landedAfterMs > 50) {
                        LOG.warning("[pipeline #" + callId + "] world.execute(completion) landed after "
                                + landedAfterMs + "ms — world thread may be congested.");
                    }
                    dispatchSafely(callId, completion, finalResponse, null);
                });
            } catch (Throwable e) {
                long elapsed = System.currentTimeMillis() - t0;
                LOG.log(Level.WARNING, "[pipeline #" + callId + "] failed after " + elapsed
                        + "ms (phase=" + phase.get() + ")", e);
                world.execute(() -> dispatchSafely(callId, completion, null, e));
            } finally {
                watchdog.interrupt();
                if (busyIndicator != null) {
                    busyIndicator.close();
                }
            }
        });
    }

    /**
     * Spawn a short-lived daemon thread that emits "[pipeline #N] alive: phase=…, elapsed=…ms"
     * every {@link #WATCHDOG_INTERVAL_MS} until interrupted. The pipeline executor is
     * single-threaded so it can't tick its own watchdog — a dedicated daemon thread is the
     * cheapest way to prove the call hasn't truly hung (vs just running a slow HTTP).
     */
    @Nonnull
    private static Thread startWatchdog(long callId, long startMs, @Nonnull AtomicReference<String> phase) {
        Thread t = new Thread(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                try {
                    Thread.sleep(WATCHDOG_INTERVAL_MS);
                } catch (InterruptedException ie) {
                    return;
                }
                long elapsed = System.currentTimeMillis() - startMs;
                LOG.info("[pipeline #" + callId + "] alive: phase=" + phase.get() + ", elapsed=" + elapsed + "ms");
            }
        }, "Overseer-Pipeline-Watchdog-" + callId);
        t.setDaemon(true);
        t.start();
        return t;
    }

    @Nonnull
    private ChatResponse withResolvedLabels(@Nonnull ChatResponse response) {
        String original = response.content();
        String resolved = plugin.labelResolver().resolve(original);
        if (resolved.equals(original)) return response;   // no substitutions; reuse instance
        return new ChatResponse(resolved, response.model(), response.finishReason(),
                response.stub(), response.toolCalls());
    }

    /**
     * Run the request through the LLM. If the response carries {@code tool_calls}, dispatch
     * each via {@link ToolRegistry}, append the assistant message + tool results to the
     * conversation, and re-send. Loop until the model returns a tool-call-free response or we
     * hit the intent profile's max tool rounds.
     *
     * <p>Runs entirely on the executor thread. Tool implementations that need world-thread
     * access hop themselves via {@code ToolCallContext.world().execute(...)}.
     */
    @Nonnull
    private ChatResponse runWithToolLoop(long callId,
                                         @Nonnull ChatRequest initial,
                                         @Nonnull IntentProfile profile,
                                         @Nullable Ref<EntityStore> playerEntity,
                                         @Nonnull Store<EntityStore> store,
                                         @Nonnull World world,
                                         @Nonnull ProgressListener progress,
                                         @Nonnull AtomicReference<String> phase) {
        ToolRegistry tools = plugin.toolRegistry();
        OverseerConfig config = plugin.config();
        ToolCallContext toolCtx = new ToolCallContext(plugin, playerEntity, store, world);

        ChatRequest request = initial;
        List<ChatMessage> conversation = new ArrayList<>(request.messages());
        // Dedup map: tool name + literal args JSON → prior result. Catches the common
        // thrash pattern (model calls search_npc twice with same query, or re-asks for an
        // id it already fetched). When a hit fires, we skip execution and feed back the
        // prior result wrapped in a brief instruction so the model stops repeating.
        Map<String, String> seenToolResults = new HashMap<>();
        List<ToolCall> usedToolCalls = new ArrayList<>();
        double totalToolCost = 0.0D;
        int maxToolRounds = Math.max(0, profile.maxToolRounds());

        for (int round = 0; round <= maxToolRounds; round++) {
            phase.set("round-" + (round + 1) + "-llm");
            // Note: deliberately do NOT emit a "thinking… (round X/N)" progress line per
            // round. Those lines doubled as QUIC keepalives but also flooded the in-game
            // chat — every /os turn pushed earlier prompts/answers off the visible buffer.
            // The "looked up: …" emit at the end of each tool round still acts as a
            // keepalive when tools are in play; pure no-tool rounds rely on the single
            // initial "[overseer] thinking…" line from OsCommand. If we see QUIC
            // disconnects on long no-tool responses, reinstate a sparser tick (e.g. one
            // line every ~20s of wall time, not once per round).
            ChatResponse response = plugin.llmClient().chat(request);

            if (!response.hasToolCalls()) {
                if (round > 0) {
                    LOG.info("[pipeline #" + callId + "] tool-loop done after " + round + " round(s)");
                }
                return usedToolCalls.isEmpty()
                        ? response
                        : new ChatResponse(response.content(), response.model(), response.finishReason(),
                                response.stub(), usedToolCalls);
            }

            if (round >= maxToolRounds) {
                LOG.warning("[pipeline #" + callId + "] intent tool round cap=" + maxToolRounds
                        + " reached before executing more tools (intent=" + profile.name()
                        + ") — forcing final text answer.");
                progress.onProgress("tool budget reached, finalising answer…");
                phase.set("final-shot-round-cap");
                return finalToolBudgetAnswer(callId, initial, conversation, usedToolCalls);
            }

            // Model wants tools. Run them (or replay dedup'd results) and feed results back.
            phase.set("round-" + (round + 1) + "-tools");
            LOG.info("[pipeline #" + callId + "] round " + (round + 1) + ": "
                    + response.toolCalls().size() + " tool call(s) requested");
            conversation.add(ChatMessage.assistantToolCalls(response.content(), response.toolCalls()));

            progress.onProgress("using tools: " + toolNames(response.toolCalls()));
            StringBuilder progressDesc = new StringBuilder("looked up: ");
            int progressIdx = 0;
            boolean forceFinal = false;
            for (ToolCall call : response.toolCalls()) {
                String dedupKey = call.name() + ":" + call.argumentsJson();
                String prior = seenToolResults.get(dedupKey);
                String result;
                if (prior != null) {
                    LOG.info("[pipeline #" + callId + "] dedup-hit: " + call.name()
                            + " args=" + call.argumentsJson() + " — replaying prior result ("
                            + prior.length() + " chars)");
                    result = "(NOTE: this tool was already called with identical arguments earlier "
                            + "in this conversation. Do not call it again with the same arguments. "
                            + "Reusing prior result:) " + prior;
                } else {
                    double callCost = toolCost(tools, call.name());
                    double nextTotalCost = totalToolCost + callCost;
                    String capReason = toolCapReason(nextTotalCost);
                    if (capReason != null) {
                        result = capReason;
                        forceFinal = true;
                        LOG.warning("[pipeline #" + callId + "] " + capReason);
                    } else {
                        totalToolCost = nextTotalCost;
                        result = tools.execute(config, call.name(), call.argumentsJson(), toolCtx);
                        seenToolResults.put(dedupKey, result);
                    }
                }
                usedToolCalls.add(call);
                conversation.add(ChatMessage.toolResult(call.id(), result));
                if (progressIdx++ > 0) progressDesc.append(", ");
                progressDesc.append(call.name());
            }
            progress.onProgress(progressDesc.toString());
            if (forceFinal) {
                LOG.warning("[pipeline #" + callId + "] tool cap reached — forcing final text answer.");
                progress.onProgress("tool budget reached, finalising answer…");
                phase.set("final-shot-tool-cap");
                return finalToolBudgetAnswer(callId, initial, conversation, usedToolCalls);
            }
            request = request.withMessages(List.copyOf(conversation));
        }

        // Hit the round cap — force a final text answer by stripping tools from the bonus
        // shot. The model can only emit content from there, so the player at least gets a
        // summary based on what we collected. (Prior behaviour: model would issue yet more
        // tool_calls and the player saw an empty reply.)
        LOG.warning("[pipeline #" + callId + "] hit intent tool round cap=" + maxToolRounds
                + " (intent=" + profile.name() + ") — forcing final text answer with tools disabled.");
        progress.onProgress("tool budget reached, finalising answer…");
        phase.set("final-shot-no-tools");
        return finalToolBudgetAnswer(callId, initial, conversation, usedToolCalls);
    }

    @Nullable
    private static String toolCapReason(double nextTotalCost) {
        if (nextTotalCost > MAX_TOTAL_TOOL_COST) {
            return "Tool budget reached: total tool cost is limited to " + formatToolCost(MAX_TOTAL_TOOL_COST)
                    + " per turn. Script-skill tools cost 0.5; standard tools cost 1.0. "
                    + "Stop calling tools and summarize what is known.";
        }
        return null;
    }

    private static double toolCost(@Nonnull ToolRegistry registry, @Nonnull String toolName) {
        Tool tool = registry.find(toolName);
        if (tool == null) return 1.0D;
        double cost = tool.budgetCost();
        return cost > 0.0D ? cost : 1.0D;
    }

    @Nonnull
    private static String formatToolCost(double cost) {
        if (Math.abs(cost - Math.rint(cost)) < 0.0001D) {
            return Long.toString(Math.round(cost));
        }
        String s = Double.toString(cost);
        return s.endsWith(".0") ? s.substring(0, s.length() - 2) : s;
    }

    @Nonnull
    private ChatResponse finalToolBudgetAnswer(long callId,
                                               @Nonnull ChatRequest initial,
                                               @Nonnull List<ChatMessage> conversation,
                                               @Nonnull List<ToolCall> usedToolCalls) {
        ChatRequest finalShot = compactFinalShot(initial, conversation).withoutTools();
        ChatResponse finalResponse;
        try {
            finalResponse = plugin.llmClient().chat(finalShot);
        } catch (EmptyResponseException empty) {
            LOG.warning("[pipeline #" + callId + "] compact final shot was empty: " + empty.getMessage());
            return new ChatResponse("I hit the tool budget while working on that. I need to stop here rather than keep probing; try asking for a narrower next step.",
                    null, "tool_budget_empty_fallback", false, usedToolCalls);
        }
        if (finalResponse.content().isBlank() && finalResponse.hasToolCalls()) {
            return new ChatResponse("I hit the tool budget while working on that. I need to stop here rather than keep probing; try asking for a narrower next step.",
                    finalResponse.model(), "tool_budget_fallback", finalResponse.stub(), usedToolCalls);
        }
        if (finalResponse.content().isBlank()) {
            return new ChatResponse("I hit the tool budget while working on that and did not get a useful final answer. Try a narrower next step.",
                    finalResponse.model(), "tool_budget_blank_fallback", finalResponse.stub(), usedToolCalls);
        }
        return usedToolCalls.isEmpty()
                ? finalResponse
                : new ChatResponse(finalResponse.content(), finalResponse.model(), finalResponse.finishReason(),
                        finalResponse.stub(), usedToolCalls);
    }

    @Nonnull
    private static ChatRequest compactFinalShot(@Nonnull ChatRequest initial,
                                                @Nonnull List<ChatMessage> conversation) {
        String originalUser = lastUserMessage(initial.messages());
        StringBuilder brief = new StringBuilder();
        brief.append("The tool budget was reached. Reply in plain text only; do not request tools. ");
        brief.append("Tell the player what was learned or changed, and say what is incomplete if needed.\n\n");
        brief.append("Original request:\n").append(originalUser).append("\n\nRecent tool results:\n");

        List<ChatMessage> toolResults = new ArrayList<>();
        for (ChatMessage m : conversation) {
            if ("tool".equals(m.role())) toolResults.add(m);
        }
        int start = Math.max(0, toolResults.size() - FINAL_TOOL_RESULTS_TO_SUMMARIZE);
        for (int i = start; i < toolResults.size(); i++) {
            ChatMessage m = toolResults.get(i);
            brief.append("- ").append(truncate(m.content(), FINAL_TOOL_RESULT_CHARS)).append("\n");
        }
        return new ChatRequest(initial.model(),
                List.of(ChatMessage.system("You are the Overseer. Tools are unavailable for this final response."),
                        ChatMessage.user(brief.toString())),
                initial.temperature(), Math.min(initial.maxTokens() == null ? 512 : initial.maxTokens(), 512), null);
    }

    @Nonnull
    private static String lastUserMessage(@Nonnull List<ChatMessage> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatMessage m = messages.get(i);
            if ("user".equals(m.role())) return m.content();
        }
        return "(unknown)";
    }

    @Nonnull
    private static String truncate(@Nonnull String text, int maxChars) {
        if (text.length() <= maxChars) return text;
        return text.substring(0, Math.max(0, maxChars - 24)) + "... [truncated]";
    }

    @Nonnull
    private PreparedRequest buildRequest(@Nonnull String systemPrompt,
                                         @Nonnull String userPrompt,
                                         @Nullable Ref<EntityStore> playerEntity,
                                         @Nonnull Store<EntityStore> store,
                                         @Nullable UUID playerUuid) {
        OverseerConfig config = plugin.config();
        String model = config.model() != null ? config.model() : "stub";
        String history = "";
        if (playerUuid != null) {
            history = plugin.conversationStore().renderForPrompt(playerUuid);
        }
        IntentProfile profile = inferIntent(userPrompt, history);

        // Always route through PromptBuilder, even when playerEntity is null. Static providers
        // (HytaleLoreProvider, future WorldStateProvider) fire regardless; player-specific
        // providers (PlayerInfoProvider) return null and are skipped. This is the right
        // contract — earlier code shortcut to singleTurn whenever there was no player, which
        // dropped lore/world-state segments from RCON-driven calls.
        Ref<EntityStore> safePlayer = (playerEntity != null && playerEntity.isValid()) ? playerEntity : null;
        ChatRequest base = plugin.promptBuilder().build(model, systemPrompt, userPrompt, config, safePlayer, store,
                profile.contextProviders());
        if (playerUuid != null) {
            if (!history.isBlank()) {
                List<ChatMessage> messages = new ArrayList<>(base.messages());
                ChatMessage first = messages.get(0);
                messages.set(0, ChatMessage.system(first.content() + "\n\n" + history));
                base = base.withMessages(messages);
            }
        }

        // Advertise enabled tools to the model. Empty array → field omitted entirely by
        // ChatRequest encoder, which keeps requests cheap on providers that don't support tools.
        ToolRegistry tools = plugin.toolRegistry();
        if (tools.hasEnabledTools(config, profile.toolNames())) {
            String toolsJson = tools.toolsJsonForRequest(config, profile.toolNames());
            base = new ChatRequest(base.model(), base.messages(),
                    base.temperature(), base.maxTokens(), toolsJson);
        }
        return new PreparedRequest(base, profile);
    }

    @Nonnull
    private static IntentProfile inferIntent(@Nonnull String userPrompt, @Nonnull String history) {
        String current = normalize(userPrompt);
        if (isCasualOnly(current)) return CASUAL_PROFILE;

        IntentProfile direct = inferFromText(current);
        if (direct != null) return direct;

        if (isAmbiguousFollowUp(current)) {
            IntentProfile inherited = inferFromText(current + "\n" + normalize(history));
            if (inherited != null) return inherited;
        }
        return CASUAL_PROFILE;
    }

    @Nullable
    private static IntentProfile inferFromText(@Nonnull String text) {
        if (hasAny(text, "lua", "script", "tick script", "run script", "save script", "check script",
                "butterfl", "spawn script", "on_update", "on activated", "on_activated")) {
            return SCRIPT_PROFILE;
        }
        if (hasAny(text, "server log", "logs", "rcon", "console", "command", "overseer status",
                "health", "yolo", "visibility", "move overseer")) {
            return ADMIN_PROFILE;
        }
        if (hasAny(text, "village", "settlement", "town", "hamlet", "district", "marker net",
                "plan village", "materialize village", "place them", "build them")) {
            return VILLAGE_PROFILE;
        }
        if (hasAny(text, "build", "place", "prefab", "block", "blocks", "house", "structure",
                "materialize", "undo", "highlight", "voxel tag", "builder", "wall", "roof")) {
            return BUILD_PROFILE;
        }
        if (hasAny(text, "where", "what is around", "nearby", "scan", "terrain", "path", "route",
                "recipe", "craft", "mob", "npc", "loot", "weather", "time", "spawn point",
                "catalog", "remember", "recall")) {
            return WORLD_PROFILE;
        }
        return null;
    }

    private static boolean isCasualOnly(@Nonnull String text) {
        String stripped = text.replaceAll("[\\p{Punct}\\s]+", " ").trim();
        return stripped.equals("hi")
                || stripped.equals("hello")
                || stripped.equals("hey")
                || stripped.equals("yo")
                || stripped.equals("thanks")
                || stripped.equals("thank you")
                || stripped.equals("ok")
                || stripped.equals("okay")
                || stripped.equals("cool");
    }

    private static boolean isAmbiguousFollowUp(@Nonnull String text) {
        return hasAny(text, "do it", "yes", "yep", "sure", "go ahead", "continue", "finish",
                "place them", "build them", "make them", "that", "those", "it", "now");
    }

    private static boolean hasAny(@Nonnull String text, @Nonnull String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) return true;
        }
        return false;
    }

    @Nonnull
    private static String normalize(@Nonnull String text) {
        return text.toLowerCase(Locale.ROOT);
    }

    @Nonnull
    private static Set<String> set(@Nonnull String... values) {
        LinkedHashSet<String> out = new LinkedHashSet<>(Arrays.asList(values));
        return Collections.unmodifiableSet(out);
    }

    @Nullable
    private static UUID resolvePlayerUuid(@Nullable Ref<EntityStore> playerEntity,
                                          @Nonnull Store<EntityStore> store) {
        if (playerEntity == null || !playerEntity.isValid()) return null;
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        return playerRef == null ? null : playerRef.getUuid();
    }

    @Nonnull
    private static List<String> toolNames(@Nonnull List<ToolCall> calls) {
        List<String> out = new ArrayList<>();
        for (ToolCall call : calls) {
            if (!out.contains(call.name())) out.add(call.name());
        }
        return out;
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
