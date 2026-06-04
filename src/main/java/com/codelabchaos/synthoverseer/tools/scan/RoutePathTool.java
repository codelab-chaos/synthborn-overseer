package com.codelabchaos.synthoverseer.tools.scan;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.creator.BlockPlacement;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * LLM-facing standalone path router (Story 4.15). Routes a single-block-wide path between
 * two world coords via A* over the buildable surface, then stamps the path block into the
 * world. Same {@link PathRouter} engine the village compiler uses for auto-routed paths in
 * {@code materialize_village} — different consumer, same algorithm.
 *
 * <h2>What the LLM uses this for</h2>
 *
 * <ul>
 *   <li>"Build a marble path from my base to that temple"</li>
 *   <li>"Lay a rubble trail from cottage to the river"</li>
 *   <li>"Path the smithy to the well" (after a village has been materialised but the player
 *       wants additional connections)</li>
 * </ul>
 *
 * <h2>How it works</h2>
 *
 * <ol>
 *   <li>Validate distance + block id up front (no work if obviously bad).</li>
 *   <li>Hop to world thread. Scan a square bbox sized to contain both endpoints + small
 *       padding via {@link TerrainScanner#scan}.</li>
 *   <li>Build a {@link PathRouter.CellLookup} that returns top-Y for SOIL/ROCK cells and
 *       {@code null} for anything else (water, foliage, structures, snow — same buildability
 *       rule as the village pre-scanner).</li>
 *   <li>Call {@link PathRouter#route} to compute the cell sequence.</li>
 *   <li>Resolve the path block id to its int representation and stamp each path cell via
 *       {@code chunk.setBlock} (same write path as {@code place_blocks}).</li>
 *   <li>Return a summary with cells placed, elapsed time, and any failure mode.</li>
 * </ol>
 *
 * <h2>Caps</h2>
 *
 * <ul>
 *   <li>{@link #MAX_MANHATTAN_DISTANCE} = 96 so the bbox scan stays under
 *       {@link TerrainScanner}'s radius limit.</li>
 *   <li>{@link #PADDING} cells around the bbox so A* has room to detour around obstacles.</li>
 *   <li>Path itself capped at {@link PathRouter.Options#maxPathCells()} (256 default) to
 *       bound write cost.</li>
 * </ul>
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Routed 42 blocks of Rock_Marble from (12,64,-20) to (50,64,10). 1320 cells considered.",
 *   "from": [12, 64, -20],
 *   "to":   [50, 64, 10],
 *   "block": "Rock_Marble",
 *   "cells_placed": 42,
 *   "cells_considered": 1320,
 *   "elapsed_ms": 73 }
 * }</pre>
 *
 * Errors return {@code {"ok": false, "error": "<message>"}}.
 */
public final class RoutePathTool implements Tool {

    private static final Logger LOG = Logger.getLogger(RoutePathTool.class.getName());

    public static final String NAME = "route_path";

    /** Hard cap on path Manhattan distance so the bbox scan fits within TerrainScanner.MAX_RADIUS. */
    public static final int MAX_MANHATTAN_DISTANCE = 96;

    /** Padding cells around the from/to bbox so A* can detour around obstacles. */
    private static final int PADDING = 6;

    private static final long WORLD_HOP_TIMEOUT_MS = 15_000L;

    private static final String DESCRIPTION =
            "Route a single-block-wide path between two world coordinates over the buildable "
                    + "surface (soil + rock cells), placing the supplied block at each step. "
                    + "Use for 'build a marble path from A to B', 'lay a stone trail through "
                    + "the forest', 'connect the village to the temple', or ad-hoc connections "
                    + "after materialize_village places buildings. Path follows terrain top Y "
                    + "(slope tolerance ±1 per step); routes around water, structures, foliage, "
                    + "snow. Max Manhattan distance " + MAX_MANHATTAN_DISTANCE + " blocks "
                    + "(scan budget). Coords are absolute world coords, not offsets from "
                    + "player. Returns the number of cells placed plus elapsed/considered "
                    + "stats. Errors when there's no path between endpoints within slope "
                    + "tolerance — try a different end point or accept the obstacle.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"from_x\":{\"type\":\"integer\",\"description\":\"World X of path start.\"},"
                    + "\"from_y\":{\"type\":\"integer\",\"description\":\"World Y of path start (informational; routing follows terrain top).\"},"
                    + "\"from_z\":{\"type\":\"integer\",\"description\":\"World Z of path start.\"},"
                    + "\"to_x\":{\"type\":\"integer\",\"description\":\"World X of path end.\"},"
                    + "\"to_y\":{\"type\":\"integer\",\"description\":\"World Y of path end (informational).\"},"
                    + "\"to_z\":{\"type\":\"integer\",\"description\":\"World Z of path end.\"},"
                    + "\"block\":{\"type\":\"string\",\"description\":\"Hytale block id to "
                    + "place at each path cell (e.g. Rock_Marble, Rubble_Stone, Soil_Pebbles).\"},"
                    + "\"max_y_step\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":4,"
                    + "\"description\":\"Maximum Y step per cell (1 = stair, 0 = flat only). Default 1.\"}"
                    + "},"
                    + "\"required\":[\"from_x\",\"from_z\",\"to_x\",\"to_z\",\"block\"]}";

    private final BlockNameRegistry nameRegistry = new BlockNameRegistry();

    /** Records each routed path so it lists in list_placements and LIFO-undoes via /undo. */
    private final PlacementJournal journal;

    public RoutePathTool(@Nonnull PlacementJournal journal) {
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Integer fromX = requireInt(args, "from_x");
        Integer fromZ = requireInt(args, "from_z");
        Integer toX = requireInt(args, "to_x");
        Integer toZ = requireInt(args, "to_z");
        if (fromX == null || fromZ == null || toX == null || toZ == null) {
            return error("missing one of required args from_x, from_z, to_x, to_z");
        }
        // y values are optional / informational
        int fromY = optionalInt(args, "from_y", 64);
        int toY = optionalInt(args, "to_y", 64);

        Object rawBlock = args.get("block");
        if (!(rawBlock instanceof String blockId) || blockId.isBlank()) {
            return error("missing or empty 'block' argument");
        }
        int maxYStep = optionalInt(args, "max_y_step", 1);

        int distance = Math.abs(fromX - toX) + Math.abs(fromZ - toZ);
        if (distance == 0) {
            return error("from and to are the same cell; nothing to route");
        }
        if (distance > MAX_MANHATTAN_DISTANCE) {
            return error("path distance " + distance + " exceeds cap "
                    + MAX_MANHATTAN_DISTANCE + " — break it into shorter segments");
        }

        // Resolve block id off the world thread — fail-fast on bogus names.
        int blockIntId;
        try {
            blockIntId = BlockType.getBlockIdOrUnknown(blockId, "route_path tool", new Object[0]);
        } catch (Throwable t) {
            return error("BlockType.getBlockIdOrUnknown failed for '" + blockId
                    + "': " + String.valueOf(t.getMessage()));
        }
        if (blockIntId == BlockType.UNKNOWN_ID) {
            return error("unknown block id '" + blockId + "'");
        }
        BlockType blockType;
        try {
            blockType = BlockType.fromString(blockId);
        } catch (Throwable t) {
            return error("BlockType.fromString failed for '" + blockId + "'");
        }
        if (blockType == null || blockType.isUnknown()) {
            return error("block id '" + blockId + "' resolves to UNKNOWN");
        }

        final int finalFromX = fromX, finalFromZ = fromZ;
        final int finalToX = toX, finalToZ = toZ;
        final int finalMaxYStep = maxYStep;
        final int finalBlockId = blockIntId;
        final BlockType finalBlockType = blockType;
        final String finalBlockName = blockId;

        World world = context.world();
        final Ref<EntityStore> playerEntity = context.playerEntity();
        final Store<EntityStore> store = context.store();

        CompletableFuture<String> future = new CompletableFuture<>();
        world.execute(() -> {
            try {
                future.complete(routeOnWorldThread(world, playerEntity, store,
                        finalFromX, fromY, finalFromZ,
                        finalToX, toY, finalToZ,
                        finalBlockName, finalBlockId, finalBlockType, finalMaxYStep));
            } catch (Throwable t) {
                future.completeExceptionally(t);
            }
        });

        try {
            return future.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[route_path] world-hop failed", t);
            return error("world-thread hop failed: " + String.valueOf(t.getMessage()));
        }
    }

    @Nonnull
    private String routeOnWorldThread(@Nonnull World world,
                                      @Nullable Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      int fromX, int fromY, int fromZ,
                                      int toX, int toY, int toZ,
                                      @Nonnull String blockName,
                                      int blockIntId,
                                      @Nonnull BlockType blockType,
                                      int maxYStep) {
        long t0 = System.nanoTime();

        // 1. Build a TerrainScanner.RawScan over the bbox containing both endpoints + padding.
        int midX = (fromX + toX) / 2;
        int midZ = (fromZ + toZ) / 2;
        int halfWidth = Math.max(Math.abs(fromX - toX), Math.abs(fromZ - toZ)) / 2 + PADDING;
        int radius = Math.min(halfWidth, TerrainScanner.WORLD_Y_MAX);
        TerrainScanner.RawScan raw = TerrainScanner.scan(world, midX, fromY, midZ, radius);

        // 2. Build a per-cell lookup: top-Y for SOIL/ROCK cells, null for everything else.
        //    Reuses TerrainFeatures.classify so the same buildability rule used by the
        //    village pre-scanner applies here too.
        PathRouter.CellLookup lookup = (x, z) -> {
            int dx = x - (midX - radius);
            int dz = z - (midZ - radius);
            if (dx < 0 || dz < 0 || dx >= raw.gridSize() || dz >= raw.gridSize()) return null;
            int idx = dx * raw.gridSize() + dz;
            int topY = raw.topY()[idx];
            if (topY == TerrainScanner.UNLOADED) return null;
            int id = raw.topBlockId()[idx];
            String name = nameRegistry.name(id);
            TerrainFeatures.Material m = TerrainFeatures.classify(id, name);
            if (m == TerrainFeatures.Material.SOIL || m == TerrainFeatures.Material.ROCK) {
                return topY;
            }
            return null;
        };

        // 3. Route.
        PathRouter.Options options = new PathRouter.Options(maxYStep,
                PathRouter.Options.DEFAULT.maxCellsSearched(),
                PathRouter.Options.DEFAULT.maxPathCells());
        PathRouter.RouteResult result = PathRouter.route(fromX, fromZ, toX, toZ,
                lookup, blockName, options);
        if (!result.ok()) {
            return error(result.error() + " (cells_considered=" + result.cellsConsidered() + ")");
        }

        // 4. Stamp each path cell. chunk.setBlock matches place_blocks's write path.
        int snapMinX = Integer.MAX_VALUE, snapMinY = Integer.MAX_VALUE, snapMinZ = Integer.MAX_VALUE;
        int snapMaxX = Integer.MIN_VALUE, snapMaxY = Integer.MIN_VALUE, snapMaxZ = Integer.MIN_VALUE;
        for (BlockPlacement p : result.placements()) {
            if (p.x() < snapMinX) snapMinX = p.x();
            if (p.x() > snapMaxX) snapMaxX = p.x();
            if (p.y() < snapMinY) snapMinY = p.y();
            if (p.y() > snapMaxY) snapMaxY = p.y();
            if (p.z() < snapMinZ) snapMinZ = p.z();
            if (p.z() > snapMaxZ) snapMaxZ = p.z();
        }
        int snapDimX = 0, snapDimY = 0, snapDimZ = 0;
        int[] snapshot = null;
        if (snapMinX <= snapMaxX) {
            snapDimX = snapMaxX - snapMinX + 1;
            snapDimY = snapMaxY - snapMinY + 1;
            snapDimZ = snapMaxZ - snapMinZ + 1;
            int volume = snapDimX * snapDimY * snapDimZ;
            if (volume > 0 && volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                snapshot = BlockSnapshots.capture(world, snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ);
            }
        }

        int placed = 0;
        int failed = 0;
        for (BlockPlacement p : result.placements()) {
            long chunkKey = ChunkUtil.indexChunkFromBlock(p.x(), p.z());
            WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
            if (chunk == null) { failed++; continue; }
            int lx = p.x() & 31;
            int lz = p.z() & 31;
            try {
                chunk.setBlock(lx, p.y(), lz, blockIntId, blockType, 0, 0, 0);
                chunk.markNeedsSaving();
                placed++;
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[route_path] setBlock failed at "
                        + p.x() + "," + p.y() + "," + p.z(), t);
                failed++;
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        LOG.info("[route_path] block=" + blockName
                + " from=(" + fromX + "," + fromY + "," + fromZ + ")"
                + " to=(" + toX + "," + toY + "," + toZ + ")"
                + " placed=" + placed + " failed=" + failed
                + " considered=" + result.cellsConsidered()
                + " elapsed=" + elapsedMs + "ms");

        // Journal the path so it lists in list_placements and LIFO-undoes via /undo. Paths are
        // sparse across a large bbox, so a dense block snapshot is impractical — recorded as
        // non-restorable (snapshot null); selective remove_placement isn't offered for paths.
        long journalId = 0L;
        if (placed > 0 && playerEntity != null) {
            try {
                PlayerRef pr = store.getComponent(playerEntity, PlayerRef.getComponentType());
                UUID uuid = (pr != null) ? pr.getUuid() : null;
                if (uuid != null) {
                    int[] size = { snapDimX, snapDimY, snapDimZ };
                    journalId = journal.append(uuid, "path", blockName + " path",
                            snapMinX, snapMinY, snapMinZ, size,
                            snapMinX, snapMinY, snapMinZ,
                            snapDimX, snapDimY, snapDimZ,
                            snapshot);
                }
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[route_path] journal append failed (non-fatal)", t);
            }
        }

        String summary = "Routed " + placed + " blocks of " + blockName
                + " from (" + fromX + "," + fromY + "," + fromZ + ")"
                + " to (" + toX + "," + toY + "," + toZ + ")."
                + (failed > 0 ? " " + failed + " cells failed (unloaded chunks)." : "")
                + " " + result.cellsConsidered() + " cells considered.";

        StringBuilder b = new StringBuilder(256);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"from\":[").append(fromX).append(',').append(fromY).append(',').append(fromZ).append("],");
        b.append("\"to\":[").append(toX).append(',').append(toY).append(',').append(toZ).append("],");
        b.append("\"block\":\"").append(esc(blockName)).append("\",");
        b.append("\"cells_placed\":").append(placed).append(',');
        if (failed > 0) b.append("\"cells_failed\":").append(failed).append(',');
        b.append("\"cells_considered\":").append(result.cellsConsidered()).append(',');
        b.append("\"elapsed_ms\":").append(elapsedMs);
        if (journalId > 0) b.append(",\"journal_id\":").append(journalId);
        b.append(",\"restorable\":").append(journalId > 0 && snapshot != null);
        b.append('}');
        return b.toString();
    }

    private static Integer requireInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static int optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + esc(message) + "\"}";
    }

    @Nonnull
    private static String esc(@Nonnull String s) {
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
