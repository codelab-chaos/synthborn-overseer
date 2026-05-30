package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Batch LIFO undo — dispatch Hytale's native {@code /undo} {@code n} times in sequence and
 * pop the same number of entries from the {@link PlacementJournal}. Lets the LLM revert
 * "the last 3 placements" in one tool call instead of three round-trips.
 *
 * <h2>Why a separate tool instead of overloading {@code undo_last_placement}</h2>
 *
 * The single-shot {@code undo_last_placement} returns a structured "here's exactly what I
 * reverted" envelope keyed to one journal entry. Conflating that with a batch path muddies
 * its response shape — single ops want one entry, batch ops want a list. Two tools, two
 * envelopes; the LLM picks the right verb.
 *
 * <h2>Cap</h2>
 *
 * Hard-capped at {@link #MAX_BATCH} to keep the world-thread time bounded — each {@code /undo}
 * synchronously reverts a {@link com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk}
 * slice, and chaining ten is already pushing what the player will tolerate without timeout.
 *
 * <h2>Stop-on-first-failure</h2>
 *
 * If a {@code /undo} dispatch fails (typically because Hytale's BuilderTools stack is exhausted),
 * the loop stops there. The result reports the count actually reverted plus the failure
 * reason — the LLM can tell the player "I undid 2 of the 3 you asked for; the older one is
 * past Hytale's undo horizon."
 */
public final class UndoLastNPlacementsTool implements Tool {

    private static final Logger LOG = Logger.getLogger(UndoLastNPlacementsTool.class.getName());

    public static final String NAME = "undo_last_n_placements";

    /** Upper bound on batch size. Keep tight so world-thread time stays sane. */
    public static final int MAX_BATCH = 10;

    private static final long DISPATCH_TIMEOUT_MS = 30_000L;
    /** Generous overall world-hop budget: MAX_BATCH * single-dispatch budget + slack. */
    private static final long WORLD_HOP_TIMEOUT_MS = 60_000L;

    private static final String DESCRIPTION =
            "Undo the calling player's last N placements (any kind) in LIFO order (newest first). "
                    + "Wraps Hytale's native /undo dispatched N times and pops N entries from "
                    + "the placement journal so list_placements stays in sync. Cap of "
                    + MAX_BATCH + " per call. Stops at the first /undo failure (typically when "
                    + "the BuilderTools undo stack is exhausted) and reports the partial count. "
                    + "Use this for 'undo the last 3 placements'; use remove_placement for "
                    + "selectively removing a specific older entry by id.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"n\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + MAX_BATCH
                    + ",\"description\":\"Number of placements to revert (1-" + MAX_BATCH + ")\"}"
                    + "},\"required\":[\"n\"]}";

    private final PlacementJournal journal;

    public UndoLastNPlacementsTool(@Nonnull PlacementJournal journal) {
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"ok\":false,\"error\":\"no player context — undo_last_n_placements requires an in-game caller\"}";
        }
        Object nObj = args.get("n");
        if (!(nObj instanceof Number num)) {
            return "{\"ok\":false,\"error\":\"missing or non-numeric 'n'\"}";
        }
        int n = num.intValue();
        if (n < 1) {
            return "{\"ok\":false,\"error\":\"'n' must be >= 1\"}";
        }
        if (n > MAX_BATCH) {
            return "{\"ok\":false,\"error\":\"'n' exceeds cap of " + MAX_BATCH + "\"}";
        }

        final int requested = n;
        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(undoOnWorldThread(playerEntity, context, requested));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[undo_last_n_placements] world-hop failed", t);
            return "{\"ok\":false,\"error\":\"world-thread hop failed: "
                    + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String undoOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull ToolCallContext context,
                                     int requested) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"ok\":false,\"error\":\"caller has no PlayerRef component\"}";
        }
        UUID uuid = sender.getUuid();
        if (uuid == null) {
            return "{\"ok\":false,\"error\":\"caller has no UUID\"}";
        }

        List<PlacementJournal.Entry> reverted = new ArrayList<>(requested);
        String stopReason = null;
        for (int i = 0; i < requested; i++) {
            CompletableFuture<Void> dispatch;
            try {
                dispatch = CommandManager.get().handleCommand(sender, "undo");
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[undo_last_n_placements] dispatch threw on iter " + i, t);
                stopReason = "dispatch threw: " + String.valueOf(t.getMessage());
                break;
            }
            if (dispatch == null) {
                stopReason = "dispatch returned null";
                break;
            }
            try {
                dispatch.get(DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[undo_last_n_placements] await failed on iter " + i, t);
                stopReason = "await failed (Hytale's undo stack may be exhausted): "
                        + String.valueOf(t.getMessage());
                break;
            }
            // Pop journal AFTER successful dispatch so a mid-loop failure doesn't drift the
            // journal away from Hytale's BuilderTools stack.
            PlacementJournal.Entry popped = journal.popLast(uuid);
            if (popped != null) reverted.add(popped);
        }

        String who = safeUsername(sender);
        LOG.info("[undo_last_n_placements] by=" + who + " requested=" + requested
                + " undone=" + reverted.size()
                + (stopReason == null ? "" : " stop_reason=" + stopReason));

        StringBuilder b = new StringBuilder(256 + reverted.size() * 96);
        b.append("{\"ok\":true");
        b.append(",\"requested\":").append(requested);
        b.append(",\"undone\":").append(reverted.size());
        if (stopReason != null) {
            b.append(",\"stopped_early\":true");
            b.append(",\"stop_reason\":\"").append(escape(stopReason)).append('"');
        }
        b.append(",\"reverted\":[");
        for (int i = 0; i < reverted.size(); i++) {
            if (i > 0) b.append(',');
            PlacementJournal.Entry e = reverted.get(i);
            b.append("{\"id\":").append(e.id());
            b.append(",\"kind\":\"").append(escape(e.kind())).append('"');
            b.append(",\"label\":\"").append(escape(e.label())).append('"');
            b.append(",\"origin\":[").append(e.originX()).append(',').append(e.originY())
                    .append(',').append(e.originZ()).append(']');
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
    }

    @Nonnull
    private static String escape(String s) {
        if (s == null) return "";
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
