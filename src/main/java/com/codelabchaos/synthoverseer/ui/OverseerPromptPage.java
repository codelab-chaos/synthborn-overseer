package com.codelabchaos.synthoverseer.ui;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.llm.ChatRequest;
import com.codelabchaos.synthoverseer.llm.ChatResponse;
import com.codelabchaos.synthoverseer.llm.LlmClient;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.packets.interface_.CustomPageLifetime;
import com.hypixel.hytale.protocol.packets.interface_.CustomUIEventBindingType;
import com.hypixel.hytale.server.core.entity.entities.player.pages.InteractiveCustomUIPage;
import com.hypixel.hytale.server.core.ui.builder.EventData;
import com.hypixel.hytale.server.core.ui.builder.UICommandBuilder;
import com.hypixel.hytale.server.core.ui.builder.UIEventBuilder;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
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
 * <p><b>Threading.</b> {@link #handleDataEvent} runs on the world thread. The LLM call is HTTP
 * and must not block it. We:
 * <ol>
 *   <li>append the USER message + set status text + flip the {@code thinking} flag, then
 *       {@link #rebuild()} so the player sees the prompt land immediately,</li>
 *   <li>capture the {@link World} reference (via {@code store.getExternalData().getWorld()})
 *       while still on the world thread, then submit a task to
 *       {@link SynthOverseerPlugin#executor()} (the {@code Overseer-LLM} single-threaded
 *       daemon — same one {@code OsCommand} uses),</li>
 *   <li>on completion (success or failure), update state under the page monitor (safe from any
 *       thread since the state is plain Java fields under a lock), then
 *       {@code world.execute(this::rebuild)} to push the assistant reply on the world thread.
 *       Calling {@link #rebuild()} from the executor thread itself throws
 *       {@code Store.assertThread} — the framework requires the world thread for UI updates.
 *       Pattern matches {@code OsCommand} which hops back via {@code world.execute(...)}.</li>
 * </ol>
 *
 * <p><b>State.</b> {@link #history} and {@link #thinking}/{@link #statusText} are mutated from
 * both the event thread and the executor thread, so all access goes through {@code synchronized
 * (lock)}. The list is copied into a snapshot before rendering to avoid holding the lock
 * across UI command building.
 */
public final class OverseerPromptPage extends InteractiveCustomUIPage<OverseerPromptData> {

    private static final Logger LOG = Logger.getLogger(OverseerPromptPage.class.getName());
    private static final int MAX_HISTORY = 50;

    /** Mirrors {@code OsCommand.SYSTEM_PROMPT}; kept distinct so the UI surface can evolve its tone. */
    private static final String SYSTEM_PROMPT =
            "You are the Overseer, an in-game assistant for a Hytale player. "
                    + "Be helpful and concise. Replies appear in a small chat panel, so keep them "
                    + "short (a sentence or two unless the user explicitly asks for more). Do not "
                    + "claim abilities you do not have — you currently cannot read world state, "
                    + "look at inventories, or run server commands.";

    private enum Role { USER, ASSISTANT, SYSTEM }

    private record ChatMsg(Role role, String text) {}

    private final SynthOverseerPlugin plugin;
    private final Object lock = new Object();
    private final List<ChatMsg> history = new ArrayList<>();
    private boolean thinking = false;
    private String statusText = "";

    public OverseerPromptPage(@Nonnull PlayerRef playerRef, @Nonnull SynthOverseerPlugin plugin) {
        super(playerRef, CustomPageLifetime.CanDismiss, OverseerPromptData.CODEC);
        this.plugin = plugin;
        synchronized (lock) {
            String mode = plugin.config().isStubMode() ? " (stub mode — set OVERSEER_LLM_BASE_URL/MODEL for real replies)" : "";
            history.add(new ChatMsg(Role.SYSTEM, "Connected to Overseer" + mode + ". Type a prompt below. Enter or click Send."));
        }
    }

    @Override
    public void build(@Nonnull Ref<EntityStore> ref, @Nonnull UICommandBuilder cmd,
                      @Nonnull UIEventBuilder events, @Nonnull Store<EntityStore> store) {
        cmd.append("OverseerPromptPage.ui");

        List<ChatMsg> snapshot;
        boolean currentlyThinking;
        String currentStatus;
        synchronized (lock) {
            snapshot = new ArrayList<>(history);
            currentlyThinking = thinking;
            currentStatus = statusText;
        }

        cmd.clear("#MessageList");
        for (ChatMsg msg : snapshot) {
            cmd.appendInline("#MessageList", buildRow(msg));
        }

        cmd.set("#Status.Text", currentStatus);
        cmd.set("#SendButton.Disabled", currentlyThinking);

        EventData sendPayload = EventData.of("Action", "send").append("@Prompt", "#PromptField.Value");
        events.addEventBinding(CustomUIEventBindingType.Activating, "#SendButton", sendPayload, false);
        events.addEventBinding(CustomUIEventBindingType.Validating, "#PromptField", sendPayload, false);
    }

    @Override
    public void handleDataEvent(@Nonnull Ref<EntityStore> ref, @Nonnull Store<EntityStore> store,
                                @Nonnull OverseerPromptData data) {
        if (!"send".equals(data.action)) return;

        String prompt = data.prompt == null ? "" : data.prompt.trim();
        if (prompt.isEmpty()) {
            synchronized (lock) {
                statusText = "Type a prompt first.";
            }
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
            statusText = "Thinking…";
        }
        rebuild();

        LlmClient client = plugin.llmClient();
        String model = plugin.config().model() != null ? plugin.config().model() : "stub";
        World world = store.getExternalData().getWorld();

        // Build the request on the world thread so context providers can safely read live
        // components (player position, etc.). The HTTP call itself stays on the executor.
        ChatRequest request = plugin.promptBuilder().build(
                model, SYSTEM_PROMPT, prompt, plugin.config(), ref, store);

        LOG.info("[overseer-ui] submitting LLM call (model=" + model + ", prompt-len=" + prompt.length()
                + ", context-providers=" + plugin.contextRegistry().providers().size() + ")");
        plugin.executor().submit(() -> {
            long t0 = System.currentTimeMillis();
            LOG.info("[overseer-ui] executor task started");
            ChatMsg reply;
            try {
                ChatResponse response = client.chat(request);
                LOG.info("[overseer-ui] LLM responded in " + (System.currentTimeMillis() - t0)
                        + "ms (stub=" + response.stub() + ", content-len=" + response.content().length() + ")");
                String content = response.content().isBlank() ? "(empty reply)" : response.content();
                String prefix = response.stub() ? "[stub] " : "";
                reply = new ChatMsg(Role.ASSISTANT, prefix + content);
            } catch (Throwable e) {
                LOG.log(Level.WARNING, "[overseer-ui] LLM call failed after "
                        + (System.currentTimeMillis() - t0) + "ms", e);
                reply = new ChatMsg(Role.SYSTEM, "Error: " + e.getClass().getSimpleName()
                        + (e.getMessage() == null ? "" : ": " + e.getMessage()));
            }

            synchronized (lock) {
                appendLocked(reply);
                thinking = false;
                statusText = "";
            }
            world.execute(() -> {
                try {
                    rebuild();
                    LOG.info("[overseer-ui] rebuild() on world thread completed");
                } catch (Throwable t) {
                    LOG.log(Level.WARNING, "[overseer-ui] rebuild() on world thread threw", t);
                }
            });
        });
    }

    private void appendLocked(ChatMsg msg) {
        history.add(msg);
        while (history.size() > MAX_HISTORY) {
            history.removeFirst();
        }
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
    private static String buildRow(ChatMsg msg) {
        boolean isUser = msg.role() == Role.USER;
        boolean isSystem = msg.role() == Role.SYSTEM;

        String author = switch (msg.role()) {
            case USER -> "You";
            case ASSISTANT -> "Overseer";
            case SYSTEM -> "System";
        };
        String authorColor = switch (msg.role()) {
            case USER -> "#80deea";
            case ASSISTANT -> "#4dd0e1";
            case SYSTEM -> "#888888";
        };
        String bubbleBg = switch (msg.role()) {
            case USER -> "#1e3a5a";       // warm blue — the player's voice
            case ASSISTANT -> "#152a3a";  // cool slate — the Overseer's voice
            case SYSTEM -> "#0a0a14";     // panel-matching, low-key
        };
        // LabelAlignment enum values are Start | Center | End (NOT Left | Right | Center).
        // See _references/.../enums/labelalignment.md.
        String textAlign = isUser ? "End" : (isSystem ? "Center" : "Start");

        // Bubble anchor inside the full-width row container.
        // - USER: anchored to the right edge with fixed width
        // - ASSISTANT: anchored to the left edge with fixed width
        // - SYSTEM: stretched edge-to-edge for a banner feel
        String bubbleAnchor = isSystem
                ? "(Left: 0, Right: 0, Top: 0, Bottom: 0)"
                : (isUser
                    ? "(Right: 0, Width: 400, Top: 0, Bottom: 0)"
                    : "(Left: 0, Width: 400, Top: 0, Bottom: 0)");

        // Row sizing: tall enough to fit ~4 wrapped lines of body text without clipping.
        // Hytale layout doesn't auto-grow Groups from child content — heights are explicit, so
        // we generously over-provision and let the bubble's vertical-center alignment handle
        // shorter messages cleanly. Longer messages get clipped (TODO: dynamic height by
        // measuring text or by switching to a vertically-stacked MultilineTextField-as-display).
        // 16px gap below each row keeps the conversation breathing.
        // Outer row uses LayoutMode: Full so the inner bubble's absolute anchor takes effect.
        // Body Label uses `Wrap: true` so long text wraps to multiple lines inside the bubble.
        return "Group { Anchor: (Height: 100, Bottom: 16); LayoutMode: Full;"
                + "Group { Anchor: " + bubbleAnchor + "; Padding: (Horizontal: 12, Vertical: 8); LayoutMode: Top;"
                + "Background: (Color: " + bubbleBg + ");"
                + "Label { Anchor: (Height: 14); Style: (FontSize: 11, TextColor: " + authorColor
                + ", FontName: \"Secondary\", HorizontalAlignment: " + textAlign + "); Text: \"" + escape(author) + "\"; }"
                + "Label { Anchor: (Top: 4, Bottom: 0); Style: (FontSize: 13, TextColor: #e8e8ec, HorizontalAlignment: " + textAlign + ", Wrap: true);"
                + " Text: \"" + escape(msg.text()) + "\"; }"
                + "}"
                + "}";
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
