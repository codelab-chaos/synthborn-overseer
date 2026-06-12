package com.codelabchaos.synthoverseer.ui;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.format.MarkdownRenderer;
import com.codelabchaos.synthoverseer.llm.LlmClient;
import com.codelabchaos.synthoverseer.llm.LlmClientException;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Chat-style interaction surface for the Overseer LLM. Keeps a bounded message history,
 * renders it via a scrolling list, and dispatches user prompts to the same {@link LlmClient}
 * the {@code /os <prompt>} chat command uses.
 *
 * <p><b>Event flow.</b> Build() time we bind {@code #SendButton.Activating} and
 * {@code #PromptField.Validating} (Enter key) to the same {@code Action=send} payload, with a
 * reference key {@code @Prompt} pointing at {@code #PromptField.Value} so the framework
 * resolves the live input on event fire.
 *
 * <p><b>Threading.</b> {@link #handleDataEvent} runs on the world thread. We:
 * <ol>
 *   <li>append the USER message + set status text + flip the {@code thinking} flag, then
 *       {@link #rebuild()} so the player sees the prompt land immediately,</li>
 *   <li>hand the call to {@link com.codelabchaos.synthoverseer.llm.PromptPipeline#send}, which
 *       owns the off-thread HTTP dispatch and the world-thread hop on completion,</li>
 *   <li>in the completion callback (already on the world thread): update history under the
 *       page monitor and {@link #rebuild()} — no manual {@code world.execute} needed.</li>
 * </ol>
 *
 * <p><b>State.</b> {@link #history} and {@link #thinking}/{@link #statusText} are mutated from
 * the world thread on entry (when we set "Thinking…") and again on completion (when the LLM
 * resolves). Both touch the same fields, so all access goes through {@code synchronized (lock)}.
 * The list is copied into a snapshot before rendering to avoid holding the lock across UI
 * command building.
 */
public final class OverseerPromptPage extends InteractiveCustomUIPage<OverseerPromptData> {

    private static final Logger LOG = Logger.getLogger(OverseerPromptPage.class.getName());
    private static final int MAX_HISTORY = 50;
    private static final int DEFAULT_UI_FONT_SIZE = 13;
    private static final int MIN_UI_FONT_SIZE = 11;
    private static final int MAX_UI_FONT_SIZE = 18;
    private static final int BUBBLE_WIDTH = 640;
    private static final Map<UUID, CopyOnWriteArrayList<OverseerPromptPage>> ACTIVE = new ConcurrentHashMap<>();

    /** Mirrors {@code OsCommand.SYSTEM_PROMPT}; kept distinct so the UI surface can evolve its tone. */
    private static final String SYSTEM_PROMPT =
            "You are the Overseer, an in-game assistant for a Hytale player. "
                    + "Be helpful and terse. Replies appear in a small chat panel, so keep them "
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

    private enum Role { USER, YOLO, ASSISTANT, SYSTEM, STATUS }

    private record ChatMsg(Role role, String text, List<String> tools) {
        ChatMsg {
            tools = List.copyOf(tools);
        }

        ChatMsg(Role role, String text) {
            this(role, text, List.of());
        }
    }

    private final SynthOverseerPlugin plugin;
    private final PlayerRef playerRef;
    private UUID playerUuid;
    private boolean loadedPersistedHistory = false;
    private final Object lock = new Object();
    private final List<ChatMsg> history = new ArrayList<>();
    private boolean thinking = false;
    private String progressText = "";
    private int uiFontSize = DEFAULT_UI_FONT_SIZE;
    /**
     * Set true in {@link #onDismiss}. Pipeline callbacks (progress + completion) capture
     * {@code this} via lambda, so the page stays referenced until the in-flight LLM call
     * finishes. Without this flag, the post-dismiss callback would try to {@code rebuild()}
     * a closed page (silent no-op at best, exception at worst). When set, callbacks
     * short-circuit cleanly and the page is GC'd as soon as the executor releases its task.
     */
    private volatile boolean disposed = false;

    public OverseerPromptPage(@Nonnull PlayerRef playerRef, @Nonnull SynthOverseerPlugin plugin) {
        // CanDismissOrCloseThroughInteraction: ESC dismisses AND a click outside the panel
        // (i.e. on the visible game world to the left of the docked drawer) closes the page.
        // Closest thing Hytale exposes to "drawer closed when not in focus" — the binary
        // modal/HUD split means we can't get true non-modal-interactive (see customui-learnings).
        super(playerRef, CustomPageLifetime.CanDismissOrCloseThroughInteraction, OverseerPromptData.CODEC);
        this.plugin = plugin;
        this.playerRef = playerRef;
        registerActive(playerRef.getUuid());
        synchronized (lock) {
            String mode = plugin.config().isStubMode() ? " (stub mode — set OVERSEER_LLM_BASE_URL/MODEL for real replies)" : "";
        }
    }

    @Override
    public void build(@Nonnull Ref<EntityStore> ref, @Nonnull UICommandBuilder cmd,
                      @Nonnull UIEventBuilder events, @Nonnull Store<EntityStore> store) {
        cmd.append("OverseerPromptPage.ui");

        List<ChatMsg> snapshot;
        boolean currentlyThinking;
        String currentProgress;
        int currentFontSize;
        synchronized (lock) {
            loadPersistedHistoryLocked(ref, store);
            snapshot = new ArrayList<>(history);
            currentlyThinking = thinking;
            currentProgress = progressText;
            currentFontSize = uiFontSize;
        }

        cmd.clear("#MessageList");
        for (ChatMsg msg : snapshot) {
            cmd.appendInline("#MessageList", buildRow(msg, currentFontSize));
        }
        if (currentlyThinking) {
            String text = currentProgress == null || currentProgress.isBlank() ? "Thinking..." : currentProgress;
            cmd.appendInline("#MessageList", buildRow(new ChatMsg(Role.STATUS, text), currentFontSize));
        }

        cmd.clear("#FontSizer");
        cmd.appendInline("#FontSizer", buildFontSizer(currentFontSize));
        cmd.set("#SendButton.Disabled", currentlyThinking);
        cmd.set("#FontDownButton.Disabled", currentFontSize <= MIN_UI_FONT_SIZE);
        cmd.set("#FontUpButton.Disabled", currentFontSize >= MAX_UI_FONT_SIZE);
        cmd.set("#PromptField.Style.FontSize", currentFontSize + 1);
        cmd.set("#PromptField.PlaceholderStyle.FontSize", currentFontSize + 1);
        cmd.set("#SendButton.Style.Default.LabelStyle.FontSize", currentFontSize + 1);
        cmd.set("#SendButton.Style.Hovered.LabelStyle.FontSize", currentFontSize + 1);
        cmd.set("#SendButton.Style.Disabled.LabelStyle.FontSize", currentFontSize + 1);

        EventData sendPayload = EventData.of("Action", "send").append("@Prompt", "#PromptField.Value");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#SendButton", sendPayload, false);
        events.addEventBinding(CustomUIEventBindingType.Validating, "#PromptField", sendPayload, false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#CloseButton",
                EventData.of("Action", "close"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#FontDownButton",
                EventData.of("Action", "font_down"), false);
        events.addEventBinding(CustomUIEventBindingType.Activating, "#FontUpButton",
                EventData.of("Action", "font_up"), false);
    }

    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                @Nonnull OverseerPromptData data) {
        if ("close".equals(data.action)) {
            close();
            return;
        }
        if ("font_down".equals(data.action) || "font_up".equals(data.action)) {
            synchronized (lock) {
                int delta = "font_up".equals(data.action) ? 1 : -1;
                uiFontSize = clamp(uiFontSize + delta, MIN_UI_FONT_SIZE, MAX_UI_FONT_SIZE);
            }
            rebuild();
            return;
        }
        if (!"send".equals(data.action)) return;

        String prompt = data.prompt == null ? "" : data.prompt.trim();
        if (prompt.isEmpty()) {
            rebuild();
            return;
        }

        synchronized (lock) {
            if (thinking) {
                // Guard against the user spamming Enter while a request is in flight.
                return;
            }
            appendLocked(new ChatMsg(Role.USER, prompt));
            thinking = true;
            progressText = "Thinking...";
        }
        rebuild();

        World world = store.getExternalData().getWorld();
        // Progress listener updates #Status.Text in place (cheaper than full rebuild) on each
        // pipeline round. Doubles as a server→client packet that keeps QUIC warm during long
        // tool-call loops — see customui-learnings / discoveries on the loopback-stall pattern.
        plugin.pipeline().send(SYSTEM_PROMPT, prompt, ref, store, world,
                msg -> {
                    if (disposed) {
                        deliverDismissedProgress(msg);
                        return;
                    }
                    synchronized (lock) {
                        progressText = msg == null || msg.isBlank() ? "Thinking..." : msg;
                    }
                    try {
                        rebuild();
                    } catch (Throwable t) {
                        LOG.log(Level.WARNING, "[overseer-ui] progress rebuild threw", t);
                    }
                },
                (response, error) -> {
            if (disposed) {
                // Page closed before the LLM call resolved. Drop the reply silently — the
                // server log still has the full response. No UI work, no exception path,
                // and the page is now free to be GC'd as soon as this lambda returns.
                LOG.fine("[overseer-ui] completion dropped — page dismissed before LLM resolved.");
                deliverDismissedReply(response, error);
                return;
            }
            ChatMsg reply;
            if (error != null) {
                // Full diagnostic is in the server log (PromptPipeline + OpenAiClient
                // both log the stack/body). Bubble shows a clean one-liner — see
                // LlmClientException.userMessage().
                reply = new ChatMsg(Role.ASSISTANT, "Error: " + LlmClientException.userMessage(error));
            } else {
                String content = response.content().isBlank() ? "(empty reply)" : response.content();
                String prefix = response.stub() ? "[stub] " : "";
                reply = new ChatMsg(Role.ASSISTANT, prefix + content, toolNames(response));
            }

            synchronized (lock) {
                appendLocked(reply);
                thinking = false;
                progressText = "";
            }
            try {
                rebuild();
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[overseer-ui] rebuild() on completion threw", t);
            }
        });
    }

    private void deliverDismissedProgress(String message) {
        try {
            if (message == null || message.isBlank()) return;
            Color color = message.startsWith("looked up:") || message.startsWith("using tools:")
                    ? new Color(0x9AB8D6)
                    : Color.GRAY;
            playerRef.sendMessage(Message.raw("[overseer] " + message).color(color));
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer-ui] dismissed progress delivery failed", t);
        }
    }

    private void deliverDismissedReply(com.codelabchaos.synthoverseer.llm.ChatResponse response, Throwable error) {
        try {
            if (error != null) {
                playerRef.sendMessage(Message.raw("[overseer error] " + LlmClientException.userMessage(error))
                        .color(Color.RED));
                return;
            }
            if (response == null) return;
            String prefix = response.stub() ? "[overseer stub] " : "[overseer] ";
            Color color = response.stub() ? Color.GRAY : Color.CYAN;
            String raw = response.content().isBlank() ? "(empty reply)" : response.content();
            playerRef.sendMessage(Message.raw(prefix + MarkdownRenderer.strip(raw)).color(color));
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer-ui] dismissed chat delivery failed", t);
        }
    }

    /** Public bridge for non-UI callers such as the Ability2 packet listener. */
    public void closeFromKeybind() {
        close();
    }

    public static void appendYoloPrompt(@Nonnull UUID playerUuid, @Nonnull String text) {
        appendExternal(playerUuid, new ChatMsg(Role.YOLO, text));
    }

    public static void appendYoloProgress(@Nonnull UUID playerUuid, @Nonnull String text) {
        appendExternal(playerUuid, new ChatMsg(Role.STATUS, "[YOLO] " + text));
    }

    public static void appendYoloAssistant(@Nonnull UUID playerUuid,
                                           @Nonnull String text,
                                           @Nonnull List<String> tools) {
        appendExternal(playerUuid, new ChatMsg(Role.ASSISTANT, text, tools));
    }

    private static void appendExternal(@Nonnull UUID playerUuid, @Nonnull ChatMsg msg) {
        List<OverseerPromptPage> pages = ACTIVE.get(playerUuid);
        if (pages == null || pages.isEmpty()) return;
        for (OverseerPromptPage page : pages) {
            page.appendExternal(msg);
        }
    }

    private void appendExternal(@Nonnull ChatMsg msg) {
        if (disposed) return;
        synchronized (lock) {
            appendLocked(msg);
        }
        try {
            rebuild();
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer-ui] external append rebuild failed", t);
        }
    }

    private void appendLocked(ChatMsg msg) {
        history.add(msg);
        while (history.size() > MAX_HISTORY) {
            history.removeFirst();
        }
    }

    /**
     * Documented cleanup hook (see {@code _references/.../gui/pages.md:85-86}). Called by
     * the framework after the page is closed (ESC, click-outside, or {@link #close()}).
     *
     * <p>We set {@link #disposed} so the still-pending pipeline progress/completion
     * callbacks short-circuit when they fire — those lambdas capture {@code this} via
     * closure, so they hold the page alive in the executor's task queue until the
     * in-flight LLM call resolves. Without the flag they'd race {@link #rebuild} against
     * a closed page; with it they return cleanly and the page becomes GC-eligible the
     * moment the executor releases the task.
     *
     * <p>We also clear the per-page state (history, status, thinking flag) so the page
     * shell itself releases its in-memory cargo immediately rather than waiting for GC.
     * Strictly tidy — Java would reclaim it anyway when the last reference drops — but
     * if the framework caches the dismissed page reference somewhere we haven't audited,
     * this minimises the held footprint.
     */
    @Override
    public void onDismiss(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        disposed = true;
        unregisterActive();
        synchronized (lock) {
            history.clear();
            thinking = false;
            progressText = "";
        }
        LOG.fine("[overseer-ui] page dismissed; cleanup complete.");
    }

    /**
     * Chat-bubble row. Each row is a full-width container; the bubble inside it is anchored
     * left (Overseer), right (You), or stretched with centered text (System), giving the
     * familiar messenger layout with asymmetric alignment per author. Bottom margin separates
     * adjacent rows.
     *
     * <p>Bubble width: ~58% of the inner MessageList width (panel 760 minus padding ~688 ⇒
     * 400px bubbles). System rows fill the full width since they're informational.
     *
     * <p>Author label alignment matches the bubble side so the name reads visually attached.
     * Body text on the user side right-aligns for the same reason.
     */
    private static String buildRow(ChatMsg msg, int fontSize) {
        boolean isUser = msg.role() == Role.USER;

        String author = switch (msg.role()) {
            case USER -> "You";
            case YOLO -> "YOLO";
            case ASSISTANT -> "Overseer";
            case SYSTEM -> "System";
            case STATUS -> "Overseer";
        };
        String authorColor = switch (msg.role()) {
            case USER -> "#80deea";
            case YOLO -> "#ffb347";
            case ASSISTANT -> "#4dd0e1";
            case SYSTEM -> "#888888";
            case STATUS -> "#4dd0e1";
        };
        String bubbleBg = switch (msg.role()) {
            case USER -> "#1e3a5a";       // warm blue — the player's voice
            case YOLO -> "#3a2714";       // warm amber — autonomous prompt
            case ASSISTANT -> "#152a3a";  // cool slate — the Overseer's voice
            case SYSTEM -> "#0a0a14";     // panel-matching, low-key
            case STATUS -> "#101f2c";     // transient progress while the model/tool loop runs
        };
        // LabelAlignment enum values are Start | Center | End (NOT Left | Right | Center).
        // See _references/.../enums/labelalignment.md.
        String textAlign = isUser ? "End" : "Start";

        // Bubble anchor inside the full-width row container.
        // - USER: anchored to the right edge with fixed width
        // - ASSISTANT: anchored to the left edge with fixed width
        // - SYSTEM: stretched edge-to-edge for a banner feel
        // Width fits inside the docked drawer's inner MessageList area while leaving
        // a visible asymmetric margin on the opposite side.
        String bubbleAnchor = isUser
                ? "(Right: 0, Width: " + BUBBLE_WIDTH + ", Top: 0, Bottom: 0)"
                : "(Left: 0, Width: " + BUBBLE_WIDTH + ", Top: 0, Bottom: 0)";

        // Body uses Label + Wrap: true (NOT MultilineTextField). The MTF experiment
        // (customui-learnings.md, 2026-05-28) confirmed that MTF.AutoGrow does not push the
        // parent Group's height — it just adds a scrollbar inside the allocated bubble space
        // and clips worse than a Label. Real fix is server-side per-message height estimation
        // (sprint story 2.X), tracked separately.
        // Markdown handling: strip-only. Earlier attempt to render via Label.TextSpans
        // produced a "Failed to parse or resolve document" crash on first append — the exact
        // TextSpans markup syntax that Hytale accepts is unclear and adding it dynamically
        // proved fragile (see customui-learnings.md 2026-05-28). Revert to plain Label.Text;
        // strip markers via MarkdownRenderer so the player at least doesn't see literal ** and
        // backticks. Real bold/italic rendering is queued as a follow-up — needs a static .ui
        // test bed to nail down the markup syntax before going back to dynamic.
        String body = MarkdownRenderer.strip(msg.text());
        boolean hasTools = msg.role() == Role.ASSISTANT && !msg.tools().isEmpty();
        String toolText = hasTools ? "tools: " + String.join(", ", msg.tools()) : "";
        int charsPerLine = charsPerLine(BUBBLE_WIDTH - 24, fontSize);
        int bodyLines = wrappedLines(body, charsPerLine);
        int toolFontSize = Math.max(9, fontSize - 3);
        int toolLines = hasTools ? wrappedLines(toolText, charsPerLine(BUBBLE_WIDTH - 24, toolFontSize)) : 0;
        int lineHeight = fontSize + 5;
        int toolLineHeight = toolFontSize + 3;
        int bodyHeight = Math.min(260, Math.max(lineHeight * 2, bodyLines * lineHeight));
        int toolsHeight = hasTools ? Math.min(64, Math.max(toolLineHeight, toolLines * toolLineHeight)) : 0;
        int bubbleHeight = 16 + 14 + 4 + bodyHeight + (hasTools ? 6 + toolsHeight : 0);
        int rowHeight = bubbleHeight + 14;
        String toolsLine = hasTools
                ? "Label { Anchor: (Height: " + toolsHeight + ", Top: 6); Style: (FontSize: " + toolFontSize + ", TextColor: #90a4ae, HorizontalAlignment: "
                    + textAlign + ", Wrap: true); Text: \"" + escape(toolText) + "\"; }"
                : "";
        String bodyMarkup = bodyLabels(body, fontSize, textAlign, charsPerLine, bodyHeight, lineHeight);
        return "Group { Anchor: (Height: " + rowHeight + ", Bottom: 16); LayoutMode: Full;"
                + "Group { Anchor: " + bubbleAnchor + "; Padding: (Horizontal: 12, Vertical: 8); LayoutMode: Top;"
                + "Background: (Color: " + bubbleBg + ");"
                + "Label { Anchor: (Height: 14); Style: (FontSize: 11, TextColor: " + authorColor
                + ", FontName: \"Secondary\", HorizontalAlignment: " + textAlign + "); Text: \"" + escape(author) + "\"; }"
                + bodyMarkup
                + toolsLine
                + "}"
                + "}";
    }

    private static String bodyLabels(String body, int fontSize, String textAlign, int charsPerLine,
                                     int bodyHeight, int lineHeight) {
        StringBuilder out = new StringBuilder();
        out.append("Group { Anchor: (Top: 4, Height: ").append(bodyHeight)
                .append("); LayoutMode: Top;");
        int used = 0;
        String[] paragraphs = body.split("\\R", -1);
        for (String paragraph : paragraphs) {
            int lines = Math.max(1, wrappedLines(paragraph, charsPerLine));
            int height = Math.max(lineHeight, lines * lineHeight);
            if (used + height > bodyHeight) {
                height = Math.max(lineHeight, bodyHeight - used);
            }
            if (height <= 0) break;
            used += height;
            out.append("Label { Anchor: (Height: ").append(height)
                    .append("); Style: (FontSize: ").append(fontSize)
                    .append(", TextColor: #e8e8ec, HorizontalAlignment: ").append(textAlign)
                    .append(", Wrap: true); Text: \"")
                    .append(escape(paragraph.isBlank() ? " " : paragraph))
                    .append("\"; }");
        }
        out.append("}");
        return out.toString();
    }

    private static String buildFontSizer(int fontSize) {
        int controlFont = Math.max(12, fontSize);
        return ""
                + fontButton("FontDownButton", "A-", controlFont, "(Right: 4, Width: 32, Height: 28)")
                + "Label #FontSizeLabel { Anchor: (Right: 4, Width: 28, Height: 28); Style: (FontSize: 12, TextColor: #90a4ae, HorizontalAlignment: Center, VerticalAlignment: Center); Text: \"" + fontSize + "\"; }"
                + fontButton("FontUpButton", "A+", controlFont, "(Width: 32, Height: 28)");
    }

    private static String fontButton(String id, String text, int fontSize, String anchor) {
        return "TextButton #" + id + " { Anchor: " + anchor + "; Style: ("
                + "Default: (Background: (Color: #1a2a3a), LabelStyle: (FontSize: " + fontSize + ", TextColor: #cfd8dc, HorizontalAlignment: Center, VerticalAlignment: Center)),"
                + "Hovered: (Background: (Color: #23445f), LabelStyle: (FontSize: " + fontSize + ", TextColor: #ffffff, HorizontalAlignment: Center, VerticalAlignment: Center)),"
                + "Disabled: (Background: (Color: #101923), LabelStyle: (FontSize: " + fontSize + ", TextColor: #536d78, HorizontalAlignment: Center, VerticalAlignment: Center))"
                + "); Text: \"" + text + "\"; }";
    }

    private void loadPersistedHistoryLocked(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store) {
        if (loadedPersistedHistory) return;
        loadedPersistedHistory = true;
        PlayerRef playerRef = store.getComponent(ref, PlayerRef.getComponentType());
        if (playerRef == null || playerRef.getUuid() == null) return;
        playerUuid = playerRef.getUuid();
        List<ConversationStore.Entry> persisted = plugin.conversationStore().recent(playerUuid, MAX_HISTORY);
        if (persisted.isEmpty()) return;

        List<ChatMsg> loaded = new ArrayList<>(persisted.size() + history.size());
        for (ConversationStore.Entry e : persisted) {
            if (e.role() == ConversationStore.Role.SYSTEM) continue;
            Role role = switch (e.role()) {
                case USER -> Role.USER;
                case YOLO -> Role.YOLO;
                case ASSISTANT -> Role.ASSISTANT;
                case STATUS -> Role.STATUS;
                case SYSTEM -> Role.SYSTEM;
            };
            loaded.add(new ChatMsg(role, e.text(), e.tools()));
        }
        loaded.addAll(history);
        history.clear();
        history.addAll(loaded);
        while (history.size() > MAX_HISTORY) {
            history.removeFirst();
        }
    }

    @Nonnull
    private static List<String> toolNames(@Nonnull com.codelabchaos.synthoverseer.llm.ChatResponse response) {
        List<String> names = new ArrayList<>();
        for (com.codelabchaos.synthoverseer.tools.ToolCall call : response.toolCalls()) {
            if (!names.contains(call.name())) names.add(call.name());
        }
        return names;
    }

    private static int wrappedLines(@Nonnull String text, int charsPerLine) {
        if (text.isBlank()) return 1;
        int lines = 0;
        for (String paragraph : text.split("\\R", -1)) {
            int len = paragraph.trim().length();
            lines += Math.max(1, (len + charsPerLine - 1) / charsPerLine);
        }
        return lines;
    }

    private static int charsPerLine(int pixelWidth, int fontSize) {
        return Math.max(12, (int) Math.floor(pixelWidth / Math.max(6.0, fontSize * 0.55)));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private void registerActive(UUID uuid) {
        if (uuid == null) return;
        playerUuid = uuid;
        ACTIVE.computeIfAbsent(uuid, ignored -> new CopyOnWriteArrayList<>()).addIfAbsent(this);
    }

    private void unregisterActive() {
        UUID uuid = playerUuid;
        if (uuid == null) return;
        CopyOnWriteArrayList<OverseerPromptPage> pages = ACTIVE.get(uuid);
        if (pages == null) return;
        pages.remove(this);
        if (pages.isEmpty()) ACTIVE.remove(uuid, pages);
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n', '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
