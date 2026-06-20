package com.codelabchaos.synthoverseer.commands;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.format.MarkdownRenderer;
import com.codelabchaos.synthoverseer.llm.ChatMessage;
import com.codelabchaos.synthoverseer.llm.ChatRequest;
import com.codelabchaos.synthoverseer.llm.ChatResponse;
import com.codelabchaos.synthoverseer.llm.LlmClient;
import com.codelabchaos.synthoverseer.llm.LlmClientException;
import com.codelabchaos.synthoverseer.ui.OverseerPromptPage;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.command.system.CommandContext;
import com.hypixel.hytale.server.core.command.system.basecommands.AbstractWorldCommand;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.List;

/**
 * {@code /os <prompt>} — sends the player's prompt to the configured LLM and replies in
 * chat. Also supports {@code /os status} to inspect current configuration without making
 * any LLM call.
 *
 * <p>Threading is owned by {@code plugin.pipeline()} (see
 * {@link com.codelabchaos.synthoverseer.llm.PromptPipeline}): {@link #execute} runs on the
 * world thread, builds nothing of its own, and hands the call off. The completion callback
 * lands back on the world thread so {@link CommandContext#sendMessage} is safe to call.
 *
 * <p>Same {@link CommandContext} reference is captured by the completion closure and used to
 * reply — mirrors {@code SynthCommand}'s pattern for async spawn results.
 */
public class OsCommand extends AbstractWorldCommand {

    /**
     * Static surface-specific system prompt. The pipeline appends context segments from
     * {@code plugin.contextRegistry()} after this header.
     */
    public static final String SYSTEM_PROMPT =
            "You are the Overseer, an in-game assistant for a Hytale player. "
                    + "Be helpful and terse. Replies appear in the player's chat, so keep them "
                    + "short (a sentence or two unless the player explicitly asks for more). "
                    + "Answer the question and stop — no filler greetings, no signing off with "
                    + "the player's name, no echoing back their coordinates / world / inventory / "
                    + "stats unless they directly asked. The context you receive each turn is "
                    + "grounding for YOU, not material for the reply.\n\n"
                    + "Tool use: prefer answering directly from what you know. Use tools only "
                    + "when the question genuinely requires lookup, and prefer one tool call to "
                    + "many. Never call the same tool twice with the same arguments. If you've "
                    + "already gathered enough to answer (even partially), summarise — don't "
                    + "keep enumerating variants. One or two scans is enough to act or ask a "
                    + "clarifying question; don't loop scans hunting for certainty. You CANNOT "
                    + "move, lift, or flatten existing terrain or structures in bulk — there is "
                    + "no such tool — so if asked, say so plainly instead of scanning repeatedly. "
                    + "When the [recent-placements] context lists something you placed, trust it: "
                    + "undo_last_placement, remove_placement <id>, or describe it — never deny "
                    + "having placed it.";

    /**
     * Soft slate-blue used for tool-call progress lines ({@code [overseer] looked up: …}).
     * {@code Color.GRAY} (128,128,128) was too dim against the chat background to read
     * mid-conversation; this sits between gray and full {@link Color#CYAN}, distinct enough
     * to draw the eye without competing with the final {@code CYAN} answer line.
     */
    private static final Color TOOL_CALL_COLOR = new Color(0x9AB8D6);

    private final SynthOverseerPlugin plugin;

    public OsCommand(@Nonnull SynthOverseerPlugin plugin) {
        super("os", "Ask the Overseer a question");
        this.setAllowsExtraArguments(true);
        this.plugin = plugin;
    }

    @Override
    protected void execute(@Nonnull CommandContext context, @Nonnull World world, @Nonnull Store<EntityStore> store) {
        String fullInput = context.getInputString() == null ? "" : context.getInputString().trim();
        if (fullInput.startsWith("/")) fullInput = fullInput.substring(1).trim();
        String normalizedInput = fullInput.toLowerCase(java.util.Locale.ROOT).replaceAll("[^a-z]+", " ").trim();
        String userPrompt;
        if (fullInput.equalsIgnoreCase("os")) {
            userPrompt = "";
        } else if (fullInput.toLowerCase(java.util.Locale.ROOT).startsWith("os ")) {
            userPrompt = fullInput.substring(3).trim();
        } else {
            // Some command paths (notably SynthRCON) pass only the arguments to the command.
            userPrompt = fullInput;
        }

        if (normalizedInput.equals("commands") || normalizedInput.equals("os commands")) {
            dumpCommandSheet(context, store);
            return;
        }

        if (userPrompt.isEmpty()) {
            context.sendMessage(Message.raw("Usage: /os <prompt>  |  /os status  |  /os health  |  /os ui  |  /os commands").color(Color.YELLOW));
            return;
        }

        if (userPrompt.equalsIgnoreCase("status")) {
            sendStatus(context);
            return;
        }

        if (userPrompt.equalsIgnoreCase("health")) {
            sendHealth(context);
            return;
        }

        if (userPrompt.equalsIgnoreCase("ui")) {
            openPromptUi(context, world, store);
            return;
        }

        // Resolve sender's entity ref so context providers can attach player info.
        // null = non-player sender (RCON, console): pipeline skips context cleanly.
        Ref<EntityStore> senderRef = null;
        if (context.isPlayer()) {
            Ref<EntityStore> ref = context.senderAsPlayerRef();
            if (ref != null && ref.isValid()) senderRef = ref;
        }

        // Echo the player's prompt back to chat so it lands in scrollback. Slash commands
        // don't auto-print to chat, and without this the player's earlier asks are gone the
        // moment the response renders — making it impossible to scroll up and see what they
        // (or the Overseer) said three turns ago. Distinct color so it doesn't look like an
        // Overseer line.
        context.sendMessage(Message.raw("[you] " + userPrompt).color(Color.WHITE));
        context.sendMessage(Message.raw("[overseer] thinking…").color(Color.GRAY));

        // Progress messages double as QUIC keepalives: tool-loop calls take 10-40s, during
        // which the player is idle (no movement packets). A 30+s silence has been observed
        // to trigger loopback packet-loss disconnects; a short server→client message every
        // round keeps the link warm AND tells the player something is still happening.
        plugin.pipeline().send(SYSTEM_PROMPT, userPrompt, senderRef, store, world,
                msg -> {
                    // Tool-call progress ("looked up: …") gets the readable slate-blue;
                    // generic status pings (thinking…, tool budget reached…) stay gray so
                    // the eye doesn't get pulled to them on every keepalive.
                    Color color = msg.startsWith("looked up:") || msg.startsWith("using tools:")
                            ? TOOL_CALL_COLOR
                            : Color.GRAY;
                    context.sendMessage(Message.raw("[overseer] " + msg).color(color));
                },
                (response, error) -> {
            if (error != null) {
                // Full diagnostic (incl. truncated upstream JSON for decode failures) is
                // already in the server log via PromptPipeline. Player only sees a clean
                // one-liner — see LlmClientException.userMessage().
                context.sendMessage(Message.raw("[overseer error] " + LlmClientException.userMessage(error)).color(Color.RED));
            } else {
                deliverResponse(context, response);
            }
        });
    }

    private void deliverResponse(@Nonnull CommandContext context, @Nonnull ChatResponse response) {
        String prefix = response.stub() ? "[overseer stub] " : "[overseer] ";
        Color color = response.stub() ? Color.GRAY : Color.CYAN;
        String raw = response.content().isBlank() ? "(empty reply)" : response.content();
        // Hytale chat (Message.raw) is plain text — strip markdown markers so the player
        // doesn't see literal ** and `. The UI path (/os ui) does real bold/italic via
        // Label.TextSpans (see OverseerPromptPage.buildRow).
        String content = MarkdownRenderer.strip(raw);
        context.sendMessage(Message.raw(prefix + content).color(color));
    }

    private void openPromptUi(@Nonnull CommandContext context, @Nonnull World world, @Nonnull Store<EntityStore> store) {
        if (!context.isPlayer()) {
            context.sendMessage(Message.raw("/os ui requires a player context (run it from in-game chat).").color(Color.YELLOW));
            return;
        }
        Ref<EntityStore> senderRef = context.senderAsPlayerRef();
        if (senderRef == null || !senderRef.isValid()) {
            context.sendMessage(Message.raw("Could not resolve player reference.").color(Color.RED));
            return;
        }
        Player player = store.getComponent(senderRef, Player.getComponentType());
        if (player == null) {
            context.sendMessage(Message.raw("Player component missing on sender.").color(Color.RED));
            return;
        }
        PageManager pages = player.getPageManager();
        if (pages == null) {
            context.sendMessage(Message.raw("PageManager unavailable on this player.").color(Color.RED));
            return;
        }

        PlayerRef playerRefComponent = store.getComponent(senderRef, PlayerRef.getComponentType());
        if (playerRefComponent == null) {
            context.sendMessage(Message.raw("PlayerRef component missing on sender.").color(Color.RED));
            return;
        }
        OverseerPromptPage page = new OverseerPromptPage(playerRefComponent, plugin);
        pages.openCustomPage(senderRef, store, page);
        context.sendMessage(Message.raw("[overseer] opening UI…").color(Color.GRAY));
    }

    /**
     * Dump markdown, JSON, and text command catalogs to
     * {@code <save>/mods/synthoverseer/console-commands.*}. Sender-keyed usage strings use
     * the caller's sender so the rendered output matches what they'd see if they typed each
     * command themselves. The sheet is comprehensive — it lists every command in the
     * registry regardless of caller permissions; the "Permission groups" line carries the
     * gate so a reader can see what they need to actually run any given entry.
     */
    private void dumpCommandSheet(@Nonnull CommandContext context, @Nonnull Store<EntityStore> store) {
        com.hypixel.hytale.server.core.command.system.CommandSender sender;
        Ref<EntityStore> senderRef = context.isPlayer() ? context.senderAsPlayerRef() : null;
        if (senderRef != null && senderRef.isValid()) {
            sender = store.getComponent(senderRef, PlayerRef.getComponentType());
        } else {
            // RCON / console fallback: use the CommandContext's own sender adapter so usage
            // rendering still works headlessly.
            sender = context.sender();
        }
        if (sender == null) {
            context.sendMessage(Message.raw("Could not resolve command sender for cheat-sheet generation.").color(Color.RED));
            return;
        }

        java.nio.file.Path out;
        try {
            out = plugin.synthoverseerDir();
        } catch (Throwable t) {
            context.sendMessage(Message.raw("Could not resolve output path: " + t.getMessage()).color(Color.RED));
            return;
        }

        String result;
        try {
            result = com.codelabchaos.synthoverseer.tools.exec.CommandSheetGenerator.generateAll(out, sender);
        } catch (java.io.IOException e) {
            context.sendMessage(Message.raw("[overseer] cheat-sheet generation failed: " + e.getMessage()).color(Color.RED));
            return;
        }
        context.sendMessage(Message.raw("[overseer] " + result).color(Color.CYAN));
    }

    private void sendStatus(@Nonnull CommandContext context) {
        OverseerConfig config = plugin.config();
        String mode = config.isStubMode() ? "stub" : "live";
        String baseUrl = config.baseUrl() == null ? "<unset>" : config.baseUrl();
        String model = config.model() == null ? "<unset>" : config.model();
        String apiKey = config.apiKey() == null || config.apiKey().isBlank() ? "<unset>" : "(set)";
        long timeout = config.timeoutMs();
        String profile = config.activeProfile().isBlank() ? "<none>" : config.activeProfile();

        context.sendMessage(Message.raw("=== SynthOverseer status ===").color(Color.CYAN));
        context.sendMessage(Message.raw("  mode      : " + mode).color(Color.WHITE));
        context.sendMessage(Message.raw("  profile   : " + profile).color(Color.WHITE));
        context.sendMessage(Message.raw("  base-url  : " + baseUrl).color(Color.WHITE));
        context.sendMessage(Message.raw("  model     : " + model).color(Color.WHITE));
        context.sendMessage(Message.raw("  api-key   : " + apiKey).color(Color.WHITE));
        context.sendMessage(Message.raw("  timeout   : " + timeout + "ms").color(Color.WHITE));
        if (!config.contextOverrides().isEmpty()) {
            context.sendMessage(Message.raw("  context overrides:").color(Color.WHITE));
            config.contextOverrides().forEach((name, enabled) -> context.sendMessage(
                    Message.raw("    " + name + " = " + enabled).color(Color.WHITE)));
        }
    }

    private void sendHealth(@Nonnull CommandContext context) {
        OverseerConfig config = plugin.config();
        String mode = config.isStubMode() ? "stub" : "live";
        String model = config.model() == null ? "<unset>" : config.model();
        String baseUrl = config.baseUrl() == null ? "<unset>" : config.baseUrl();

        context.sendMessage(Message.raw("=== SynthOverseer LLM health ===").color(Color.CYAN));
        context.sendMessage(Message.raw("  mode     : " + mode).color(Color.WHITE));
        context.sendMessage(Message.raw("  base-url : " + baseUrl).color(Color.WHITE));
        context.sendMessage(Message.raw("  model    : " + model).color(Color.WHITE));

        if (config.isStubMode()) {
            context.sendMessage(Message.raw("  health   : stub (no live LLM configured)").color(Color.YELLOW));
            return;
        }

        long t0 = System.currentTimeMillis();
        try {
            ChatResponse response = plugin.llmClient().chat(new ChatRequest(
                    model,
                    List.of(ChatMessage.system("This is a machine health check. Reply with exactly the two letters OK and nothing else."),
                            ChatMessage.user("health")),
                    0.0,
                    32));
            long elapsed = System.currentTimeMillis() - t0;
            String content = response.content().replace('\n', ' ').trim();
            if (content.length() > 80) content = content.substring(0, 77) + "...";
            boolean contractOk = response.content().trim().equalsIgnoreCase("OK");
            context.sendMessage(Message.raw("  health   : " + (contractOk ? "ok" : "degraded"))
                    .color(contractOk ? Color.GREEN : Color.YELLOW));
            context.sendMessage(Message.raw("  latency  : " + elapsed + "ms").color(Color.WHITE));
            context.sendMessage(Message.raw("  finish   : " + nullToUnset(response.finishReason())).color(Color.WHITE));
            context.sendMessage(Message.raw("  contract : " + (contractOk ? "ok" : "warning (expected exactly OK)"))
                    .color(contractOk ? Color.GREEN : Color.YELLOW));
            context.sendMessage(Message.raw("  reply    : " + (content.isBlank() ? "<empty>" : content)).color(Color.WHITE));
        } catch (Throwable t) {
            long elapsed = System.currentTimeMillis() - t0;
            context.sendMessage(Message.raw("  health   : failed").color(Color.RED));
            context.sendMessage(Message.raw("  latency  : " + elapsed + "ms").color(Color.WHITE));
            context.sendMessage(Message.raw("  error    : " + LlmClientException.userMessage(t)).color(Color.RED));
        }
    }

    @Nonnull
    private static String nullToUnset(String value) {
        return value == null || value.isBlank() ? "<unset>" : value;
    }
}
