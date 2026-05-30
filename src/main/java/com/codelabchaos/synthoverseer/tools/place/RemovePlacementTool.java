package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.assetstore.map.BlockTypeAssetMap;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Selectively remove an Overseer-placed prefab by restoring the block snapshot recorded in
 * {@link PlacementJournal} at place time. Unlike {@code undo_last_placement} (which wraps
 * Hytale's LIFO {@code /undo}), this tool can target any entry in the journal by id — useful
 * for removing the 10th-most-recent placement without first reverting placements 1–9.
 *
 * <h2>Limitations</h2>
 *
 * <ul>
 *   <li>Only entries with {@code restorable: true} (snapshot captured) can be removed this
 *       way. Very large prefabs ({@code > PlacementJournal.MAX_SNAPSHOT_VOLUME}) and
 *       placements made before this tool shipped have no snapshot.</li>
 *   <li>Restores the original blocks even if the player edited inside the bounding box
 *       later — those edits are overwritten. This is the deliberate trade-off; warn the
 *       player explicitly if the placement is old.</li>
 *   <li>Requires the affected chunks to be loaded (same constraint as place_blocks). If a
 *       chunk has unloaded, restoration of that chunk's slice is skipped and the result
 *       reports the partial count.</li>
 * </ul>
 *
 * <p>Result shape:
 * <pre>{@code
 * { "ok": true,  "id": 7, "restored_blocks": 343, "failed": 0, "elapsed_ms": 12 }
 * { "ok": false, "id": 42, "error": "not found" }
 * { "ok": false, "id": 5,  "error": "placement is not restorable (no snapshot — try undo_last_placement)" }
 * }</pre>
 */
public final class RemovePlacementTool implements Tool {

    private static final Logger LOG = Logger.getLogger(RemovePlacementTool.class.getName());

    public static final String NAME = "remove_placement";

    private static final long WORLD_HOP_TIMEOUT_MS = 20_000L;

    private static final String DESCRIPTION =
            "Selectively remove a previously placed item by journal id, restoring the "
                    + "original blocks captured at place time. Works on restorable entries — "
                    + "block shapes (place_blocks) and prefabs, which snapshot their footprint; "
                    + "entries marked [lifo-only] (buildings, villages, paths, builder edits) "
                    + "have no snapshot and can only be reverted newest-first via "
                    + "undo_last_placement. Use this to remove something placed several turns "
                    + "ago — undo_last_placement only covers the most recent placement (LIFO). "
                    + "Call list_placements first to see ids and which are restorable. Note: "
                    + "this overwrites any blocks the player placed inside the bounding box "
                    + "after the original placement.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"id\":{\"type\":\"integer\",\"description\":\"Journal id from "
                    + "list_placements (e.g. 7). Required.\"}"
                    + "},"
                    + "\"required\":[\"id\"]}";

    private final PlacementJournal journal;

    public RemovePlacementTool(@Nonnull PlacementJournal journal) {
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
            return "{\"error\":\"no player context — remove_placement requires an in-game caller\"}";
        }
        long entryId = longArg(args, "id", -1L);
        if (entryId <= 0) {
            return "{\"ok\":false,\"error\":\"missing or invalid 'id' argument\"}";
        }

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(removeOnWorldThread(playerEntity, context, entryId));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[remove_placement] world-hop failed", t);
            return "{\"ok\":false,\"error\":\"world-thread hop failed: "
                    + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    @Nonnull
    private String removeOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                       @Nonnull ToolCallContext context,
                                       long entryId) {
        PlayerRef sender = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"ok\":false,\"error\":\"caller has no PlayerRef component\"}";
        }
        UUID uuid = sender.getUuid();
        if (uuid == null) {
            return "{\"ok\":false,\"error\":\"caller has no UUID\"}";
        }

        PlacementJournal.Entry entry = journal.get(uuid, entryId);
        if (entry == null) {
            return "{\"ok\":false,\"id\":" + entryId + ",\"error\":\"not found in journal\"}";
        }
        if (!entry.isRestorable()) {
            return "{\"ok\":false,\"id\":" + entryId
                    + ",\"error\":\"placement is not restorable (no snapshot — try undo_last_placement for the most recent placement, or use place_blocks to manually clear)\"}";
        }

        BlockTypeAssetMap<String, BlockType> blockMap;
        try {
            blockMap = BlockType.getAssetMap();
        } catch (Throwable t) {
            return "{\"ok\":false,\"id\":" + entryId
                    + ",\"error\":\"BlockType.getAssetMap() unavailable\"}";
        }
        if (blockMap == null) {
            return "{\"ok\":false,\"id\":" + entryId
                    + ",\"error\":\"BlockType asset map is null\"}";
        }

        long t0 = System.nanoTime();
        int[] snap = entry.snapshotBlocks();
        int dimX = entry.snapDimX();
        int dimY = entry.snapDimY();
        int dimZ = entry.snapDimZ();
        int minX = entry.snapMinX();
        int minY = entry.snapMinY();
        int minZ = entry.snapMinZ();
        int restored = 0;
        int failed = 0;

        for (int dx = 0; dx < dimX; dx++) {
            int wx = minX + dx;
            for (int dz = 0; dz < dimZ; dz++) {
                int wz = minZ + dz;
                long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                WorldChunk chunk = context.world().getChunkIfLoaded(chunkKey);
                if (chunk == null) {
                    failed += dimY;
                    continue;
                }
                int lx = wx & 31;
                int lz = wz & 31;
                for (int dy = 0; dy < dimY; dy++) {
                    int wy = minY + dy;
                    if (wy < 0 || wy > 255) {
                        failed++;
                        continue;
                    }
                    int blockId = snap[(dx * dimY + dy) * dimZ + dz];
                    BlockType bt;
                    try {
                        bt = blockMap.getAsset(blockId);
                    } catch (Throwable t) {
                        bt = null;
                    }
                    if (bt == null) {
                        // Air or unknown — still call setBlock with EMPTY/UNKNOWN id so the
                        // world state mirrors the snapshot. We use null BlockType only when
                        // the id is EMPTY (air), where setBlock tolerates it for the engine.
                        if (blockId != BlockType.EMPTY_ID) {
                            failed++;
                            continue;
                        }
                    }
                    try {
                        chunk.setBlock(lx, wy, lz, blockId, bt, 0, 0, 0);
                        restored++;
                    } catch (Throwable t) {
                        LOG.log(Level.FINE, "[remove_placement] setBlock failed at "
                                + wx + "," + wy + "," + wz, t);
                        failed++;
                    }
                }
                try {
                    chunk.markNeedsSaving();
                } catch (Throwable ignored) {
                    // Non-fatal — restoration still landed in memory.
                }
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        boolean removedFromJournal = journal.removeById(uuid, entryId);
        String who = safeUsername(sender);
        LOG.info("[remove_placement] by=" + who + " id=" + entryId
                + " " + entry.kind() + "=" + entry.label()
                + " restored=" + restored + " failed=" + failed
                + " journal_removed=" + removedFromJournal
                + " elapsed=" + elapsedMs + "ms");

        StringBuilder b = new StringBuilder(192);
        b.append("{\"ok\":true,\"id\":").append(entryId);
        b.append(",\"kind\":\"").append(escape(entry.kind())).append('"');
        b.append(",\"label\":\"").append(escape(entry.label())).append('"');
        b.append(",\"restored_blocks\":").append(restored);
        b.append(",\"failed\":").append(failed);
        b.append(",\"elapsed_ms\":").append(elapsedMs);
        b.append('}');
        return b.toString();
    }

    private static long longArg(@Nonnull Map<String, Object> args, @Nonnull String key, long fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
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
