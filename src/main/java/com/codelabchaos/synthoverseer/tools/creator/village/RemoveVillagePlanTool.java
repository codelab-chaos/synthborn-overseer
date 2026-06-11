package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.hypixel.hytale.component.Ref;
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
 * Batch undo for {@code plan_village}. Removes the latest contiguous village marker
 * batch by restoring each marker stack's captured block snapshot.
 */
public final class RemoveVillagePlanTool implements Tool {

    private static final Logger LOG = Logger.getLogger(RemoveVillagePlanTool.class.getName());

    public static final String NAME = "undo_village_plan";

    private static final long WORLD_HOP_TIMEOUT_MS = 20_000L;

    private static final String DESCRIPTION =
            "Undo the latest plan_village marker batch in one call. Use when the player "
                    + "asks to undo/clear a village plan. Restores marker snapshots and removes "
                    + "their journal entries. scope=latest skips newer non-village placements "
                    + "then removes the newest contiguous village marker batch; scope=all removes "
                    + "all visible village markers still in the journal.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"scope\":{\"type\":\"string\",\"enum\":[\"latest\",\"all\"],\"description\":\"Default latest.\"}"
                    + "},\"required\":[]}";

    private final PlacementJournal journal;

    public RemoveVillagePlanTool(@Nonnull PlacementJournal journal) {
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
            return "{\"ok\":false,\"error\":\"undo_village_plan requires an in-game player context\"}";
        }

        String scope = stringArg(args, "scope", "latest").toLowerCase();
        if (!scope.equals("latest") && !scope.equals("all")) {
            return "{\"ok\":false,\"error\":\"scope must be latest or all\"}";
        }

        CompletableFuture<String> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                f.complete(removeOnWorldThread(context, playerEntity, scope));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });

        try {
            return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[undo_village_plan] world-hop failed", t);
            return "{\"ok\":false,\"error\":\"world-thread hop failed: "
                    + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String removeOnWorldThread(@Nonnull ToolCallContext context,
                                       @Nonnull Ref<EntityStore> playerEntity,
                                       @Nonnull String scope) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = sender == null ? null : sender.getUuid();
        if (uuid == null) return "{\"ok\":false,\"error\":\"caller has no PlayerRef uuid\"}";

        List<PlacementJournal.Entry> targets = selectTargets(uuid, scope);
        if (targets.isEmpty()) {
            return "{\"ok\":false,\"error\":\"no village marker placements found in the current journal\"}";
        }

        int restored = 0;
        int skipped = 0;
        List<Long> removedIds = new ArrayList<>(targets.size());
        for (PlacementJournal.Entry e : targets) {
            int[] snapshot = e.snapshotBlocks();
            if (snapshot == null) {
                skipped++;
                continue;
            }
            restored += BlockSnapshots.restore(context.world(), e.snapMinX(), e.snapMinY(), e.snapMinZ(),
                    e.snapDimX(), e.snapDimY(), e.snapDimZ(), snapshot);
            if (journal.removeById(uuid, e.id())) removedIds.add(e.id());
        }

        LOG.info("[undo_village_plan] by=" + safeUsername(sender)
                + " scope=" + scope + " markers=" + targets.size()
                + " removed=" + removedIds.size() + " restored=" + restored
                + " skipped=" + skipped);

        StringBuilder b = new StringBuilder(160 + removedIds.size() * 8);
        b.append("{\"ok\":true,\"scope\":\"").append(scope).append("\",")
                .append("\"markers_found\":").append(targets.size()).append(',')
                .append("\"markers_removed\":").append(removedIds.size()).append(',')
                .append("\"restored_blocks\":").append(restored).append(',')
                .append("\"skipped\":").append(skipped).append(',')
                .append("\"removed_ids\":[");
        for (int i = 0; i < removedIds.size(); i++) {
            if (i > 0) b.append(',');
            b.append(removedIds.get(i));
        }
        b.append("]}");
        return b.toString();
    }

    @Nonnull
    private List<PlacementJournal.Entry> selectTargets(@Nonnull UUID uuid, @Nonnull String scope) {
        List<PlacementJournal.Entry> recent = journal.recent(uuid, PlacementJournal.MAX_ENTRIES_PER_PLAYER);
        List<PlacementJournal.Entry> out = new ArrayList<>();
        boolean foundBatch = false;
        for (PlacementJournal.Entry e : recent) {
            boolean isVillageMarker = "village_marker".equals(e.kind());
            if (scope.equals("all")) {
                if (isVillageMarker) out.add(e);
                continue;
            }
            if (!foundBatch && !isVillageMarker) continue;
            if (isVillageMarker) {
                foundBatch = true;
                out.add(e);
                continue;
            }
            if (foundBatch) break;
        }
        return out;
    }

    @Nonnull
    private static String stringArg(@Nonnull Map<String, Object> args,
                                    @Nonnull String key,
                                    @Nonnull String fallback) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : fallback;
    }

    @Nonnull
    private static String safeUsername(PlayerRef pr) {
        if (pr == null) return "<unknown>";
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
    }

    @Nonnull
    private static String escape(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ");
    }
}
