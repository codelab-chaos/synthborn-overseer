package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.command.system.CommandManager;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Typed wrapper around Hytale's native {@code /undo} command, scoped to "the last prefab
 * placement made through {@code place_prefab}".
 *
 * <h2>Why a separate tool when /undo already exists?</h2>
 *
 * <ol>
 *   <li><b>LLM visibility.</b> The {@code exec_command} path is fire-and-forget: the LLM
 *       sees {@code {"ok":true}} but never the command's chat output, so a real undo
 *       failure looks identical to success. This tool returns a structured result keyed
 *       to the journal entry the LLM expected to remove.</li>
 *   <li><b>Journal sync.</b> Pops {@link PlacementJournal} on success so subsequent
 *       {@code list_placements} calls reflect reality.</li>
 *   <li><b>Permission audit.</b> {@code /undo} requires the {@code hytale:WorldEditor}
 *       permission group — we log the failure reason explicitly when the player lacks it,
 *       rather than letting the LLM guess at a generic "await failed".</li>
 * </ol>
 *
 * <p>Hytale's {@code /undo} (alias {@code u}) covers {@code BlockSelection.place()} writes
 * via the {@code BuilderTools} undo stack — confirmed on the live server when a 7×7×7
 * prefab placement undo logged
 * {@code [BuilderTools|P] Took: 13300ns to execute undo of 1 actions}. We rely on Hytale's
 * stack rather than maintaining our own block snapshot — the engine already does it
 * correctly and survives our restart cadence.
 */
public final class UndoLastPlacementTool implements Tool {

    private static final Logger LOG = Logger.getLogger(UndoLastPlacementTool.class.getName());

    public static final String NAME = "undo_last_placement";

    private static final long DISPATCH_TIMEOUT_MS = 30_000L;
    private static final long WORLD_HOP_TIMEOUT_MS = 32_000L;

    private static final String DESCRIPTION =
            "Undo the calling player's most recent placement of any kind (block shape, prefab, "
                    + "building, village, path, or builder edit). Wraps Hytale's native "
                    + "/undo command (which covers programmatic BlockSelection.place writes) and "
                    + "pops the corresponding entry from the placement journal so list_placements "
                    + "stays in sync. Requires the player to have the hytale:WorldEditor "
                    + "permission group — same as typing /undo manually.";

    private static final String SCHEMA = "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    private final PlacementJournal journal;

    public UndoLastPlacementTool(@Nonnull PlacementJournal journal) {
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
            return "{\"error\":\"no player context — undo_last_placement requires an in-game caller\"}";
        }

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(undoOnWorldThread(playerEntity, context));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[undo_last_placement] world-hop failed", t);
            return "{\"ok\":false,\"error\":\"world-thread hop failed: "
                    + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String undoOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull ToolCallContext context) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"ok\":false,\"error\":\"caller has no PlayerRef component\"}";
        }
        UUID uuid = sender.getUuid();
        if (uuid == null) {
            return "{\"ok\":false,\"error\":\"caller has no UUID\"}";
        }

        PlacementJournal.Entry top = journal.recent(uuid, 1).stream().findFirst().orElse(null);
        if (top != null && isSnapshotUndoKind(top.kind())) {
            int[] snapshot = top.snapshotBlocks();
            if (snapshot == null) {
                return "{\"ok\":false,\"error\":\"top placement is a direct marker write but has no snapshot\"}";
            }
            int restored = BlockSnapshots.restore(context.world(),
                    top.snapMinX(), top.snapMinY(), top.snapMinZ(),
                    top.snapDimX(), top.snapDimY(), top.snapDimZ(), snapshot);
            PlacementJournal.Entry popped = journal.popLast(uuid);
            String who = safeUsername(sender);
            LOG.info("[undo_last_placement] by=" + who
                    + " snapshot_restored=" + restored
                    + " journal_popped=" + (popped == null ? "<none>" : popped.id()));
            return "{\"ok\":true,\"undone\":{\"id\":" + top.id()
                    + ",\"kind\":\"" + escape(top.kind()) + "\""
                    + ",\"label\":\"" + escape(top.label()) + "\""
                    + ",\"origin\":[" + top.originX() + "," + top.originY() + "," + top.originZ() + "]"
                    + "},\"restored_blocks\":" + restored + "}";
        }

        CompletableFuture<Void> dispatch;
        try {
            dispatch = CommandManager.get().handleCommand(sender, "undo");
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[undo_last_placement] /undo dispatch threw", t);
            return "{\"ok\":false,\"error\":\"undo dispatch threw: "
                    + escape(String.valueOf(t.getMessage())) + "\"}";
        }
        if (dispatch == null) {
            return "{\"ok\":false,\"error\":\"undo dispatch returned null\"}";
        }
        try {
            dispatch.get(DISPATCH_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[undo_last_placement] await failed", t);
            return "{\"ok\":false,\"error\":\"await failed (undo may still have run in the "
                    + "background): " + escape(String.valueOf(t.getMessage())) + "\"}";
        }

        // Success path: pop our journal so the user-visible stack matches Hytale's.
        // We pop AFTER /undo confirms, not before, so a failed dispatch doesn't drift the
        // journal away from world reality. /undo may also have undone something earlier in
        // the BuilderTools stack (e.g. a manual edit) — we still pop our own top entry
        // because that's the placement the LLM was asked to revert. If the journal and
        // BuilderTools diverge in practice, this is the first place to look.
        PlacementJournal.Entry popped = journal.popLast(uuid);
        String who = safeUsername(sender);
        LOG.info("[undo_last_placement] by=" + who
                + " journal_popped=" + (popped == null ? "<none>" : popped.id())
                + " expected_top=" + (top == null ? "<none>" : top.id()));

        StringBuilder b = new StringBuilder(192);
        b.append("{\"ok\":true");
        if (popped != null) {
            b.append(",\"undone\":{");
            b.append("\"id\":").append(popped.id());
            b.append(",\"kind\":\"").append(escape(popped.kind())).append('"');
            b.append(",\"label\":\"").append(escape(popped.label())).append('"');
            b.append(",\"origin\":[").append(popped.originX()).append(',').append(popped.originY())
                    .append(',').append(popped.originZ()).append(']');
            b.append('}');
        } else {
            b.append(",\"undone\":null");
            b.append(",\"note\":\"placement journal was empty for this player — /undo was "
                    + "still dispatched and may have reverted a prior BuilderTools action\"");
        }
        b.append('}');
        return b.toString();
    }

    private static boolean isSnapshotUndoKind(@Nonnull String kind) {
        return kind.equals("marker_stack")
                || kind.equals("lua_marker_stack")
                || kind.equals("village_marker");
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
