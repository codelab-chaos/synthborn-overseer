package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.creator.BlockPlacement;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.scan.PathRouter;
import com.codelabchaos.synthoverseer.tools.scan.TerrainScanner;
import com.codelabchaos.synthoverseer.tools.scan.VillageTerrainPreScanner;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Materialise the calling player's active {@link VillagePlan} into the world (Story 4.16).
 * The Epic D analogue of {@code materialize_building}, closing the LLM-facing village loop:
 * scan terrain → compile plan → resolve prefabs → place each via
 * {@code BlockSelection.place} → optionally route paths via {@link PathRouter}.
 *
 * <h2>Compile-first, place-second</h2>
 *
 * All checks that can fail without touching the world happen up front: terrain scan,
 * buildable-area extraction, plan compile (resolves {@code near} semantics to plots),
 * prefab resolution. If any of those fail, the village isn't placed and the player gets
 * a structured error they can revise from. Only after every prefab is resolved and the
 * compiler is happy do we start writing blocks.
 *
 * <h2>Atomic-ish placement</h2>
 *
 * Per-placement {@code BlockSelection.place} writes are not transactionally undoable — once
 * a building is on the ground it stays unless reverted. We do best-effort placement
 * sequentially and report what landed. Each placement is journalled through
 * {@link PlacementJournal} so {@code undo_last_placement} / {@code remove_placement} can
 * revert individual buildings (or the entire village by popping in reverse order).
 *
 * <h2>Path routing</h2>
 *
 * When {@code VillagePlan.paths.kind == "auto"}, the same {@link PathRouter} the LLM-
 * facing {@code route_path} tool uses is invoked per (building_plot → central_plot) pair.
 * No central feature → paths are skipped (auto-routing needs a target). Paths are stamped
 * via {@code chunk.setBlock} (same write path as {@code place_blocks} / {@code route_path}).
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Materialised 'eldermill': 1 central + 4 buildings + 18 path blocks.",
 *   "name": "eldermill",
 *   "buildings_placed": 4,
 *   "central_placed": true,
 *   "path_blocks_placed": 18,
 *   "journal_ids": [12, 13, 14, 15, 16],
 *   "elapsed_ms": 142 }
 * }</pre>
 *
 * Errors return {@code {"ok": false, "error": "<message>"}}.
 */
public final class MaterializeVillageTool implements Tool {

    private static final Logger LOG = Logger.getLogger(MaterializeVillageTool.class.getName());

    public static final String NAME = "materialize_village";

    private static final long WORLD_HOP_TIMEOUT_MS = 30_000L;

    private static final String DESCRIPTION =
            "Place the player's active VillagePlan into the world: central feature, all "
                    + "buildings, plus auto-routed paths when paths.kind=auto. Pre-flights "
                    + "terrain scan + plan compile + prefab resolution before placing any "
                    + "blocks — if any building doesn't fit or any prefab id is unknown, the "
                    + "village isn't materialised and you get a structured error to revise "
                    + "from. Each building is journalled so undo_last_placement / "
                    + "remove_placement work on individual buildings; pop in reverse for a "
                    + "full village revert. Requires an active village plan (call "
                    + "propose_village first; 30-min TTL).";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    private final CurrentVillageStore villageStore;
    private final PlacementJournal journal;
    private final BlockNameRegistry nameRegistry = new BlockNameRegistry();

    public MaterializeVillageTool(@Nonnull CurrentVillageStore villageStore,
                                  @Nonnull PlacementJournal journal) {
        this.villageStore = villageStore;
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
            return error("no player context — materialize_village requires an in-game caller");
        }

        World world = context.world();
        com.hypixel.hytale.component.Store<EntityStore> store = context.store();

        CompletableFuture<String> resultFuture = new CompletableFuture<>();
        world.execute(() -> {
            try {
                resultFuture.complete(materializeOnWorldThread(playerEntity, store, world));
            } catch (Throwable t) {
                resultFuture.completeExceptionally(t);
            }
        });

        try {
            return resultFuture.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[materialize_village] world-hop failed", t);
            return error("world-thread hop failed: " + String.valueOf(t.getMessage()));
        }
    }

    @Nonnull
    private String materializeOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                            @Nonnull com.hypixel.hytale.component.Store<EntityStore> store,
                                            @Nonnull World world) {
        long t0 = System.nanoTime();

        PlayerRef sender = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return error("caller has no PlayerRef component — cannot place as that sender");
        }
        UUID playerUuid = sender.getUuid();
        if (playerUuid == null) {
            return error("caller has no UUID — cannot look up active village plan");
        }

        VillagePlan plan = villageStore.get(playerUuid);
        if (plan == null) {
            return error("no active village plan for player — call propose_village first "
                    + "(or the 30-minute TTL expired)");
        }

        // 1. Scan terrain at the plan's anchor + radius.
        int ax = plan.anchorPosition()[0];
        int ay = plan.anchorPosition()[1];
        int az = plan.anchorPosition()[2];
        // Clamp to the scanner's horizontal cap, not WORLD_Y_MAX (vertical). The schema
        // already caps approximate_radius at 96 (same as scan_terrain), so this is a
        // defence-in-depth guard rather than a clip we expect to fire.
        int radius = Math.min(plan.approximateRadius(),
                com.codelabchaos.synthoverseer.tools.scan.ScanTerrainTool.MAX_RADIUS);
        TerrainScanner.RawScan raw = TerrainScanner.scan(world, ax, ay, az, radius);
        VillageTerrainPreScanner.BuildableArea area =
                VillageTerrainPreScanner.extract(raw, nameRegistry::name);

        // 2. Compile plan against area.
        VillagePlanCompiler.CompileResult compile = VillagePlanCompiler.compile(plan, area);
        if (!compile.ok()) {
            return error(String.join("; ", compile.errors()));
        }
        CompiledVillage village = compile.village();
        if (village == null) {
            return error("compile succeeded but emitted no village (internal error)");
        }

        // 3. Resolve every prefab BEFORE writing any blocks. Fail fast on any miss.
        PrefabStore prefabStore;
        try {
            prefabStore = PrefabStore.get();
        } catch (Throwable t) {
            return error("PrefabStore.get() failed: " + String.valueOf(t.getMessage()));
        }
        List<ResolvedPlacement> toPlace = new ArrayList<>();
        if (village.centralFeature() != null) {
            CompiledVillage.Placement p = village.centralFeature();
            BlockSelection sel = resolvePrefab(prefabStore, p.prefabRef());
            if (sel == null) {
                return error("central feature prefab '" + p.prefabRef()
                        + "' not found in asset-store or server-saved catalog");
            }
            toPlace.add(new ResolvedPlacement(p, sel));
        }
        for (CompiledVillage.Placement p : village.buildings()) {
            BlockSelection sel = resolvePrefab(prefabStore, p.prefabRef());
            if (sel == null) {
                return error("building '" + p.role() + "' prefab '" + p.prefabRef()
                        + "' not found in asset-store or server-saved catalog");
            }
            toPlace.add(new ResolvedPlacement(p, sel));
        }

        // 4. Place each prefab + journal it. Best-effort sequential — partial placements
        //    are recoverable via undo_last_placement / remove_placement.
        List<Long> journalIds = new ArrayList<>();
        int buildingsPlaced = 0;
        boolean centralPlaced = false;
        for (ResolvedPlacement rp : toPlace) {
            int[] placementOrigin = rp.placement.worldOrigin();
            Vector3i origin = new Vector3i(placementOrigin[0], placementOrigin[1], placementOrigin[2]);
            SnapshotPlan snapshotPlan = snapshotForSelection(world, rp.selection, origin);
            try {
                rp.selection.place(sender, world, origin, null);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[materialize_village] place threw for "
                        + rp.placement.role() + " prefab=" + rp.placement.prefabRef(), t);
                continue;
            }
            if (rp.placement.isCentralFeature()) centralPlaced = true;
            else buildingsPlaced++;

            // Log per-placement coords so we can verify spread without re-querying the
            // journal. Shows up as one line per building/central in the server log.
            int[] o = rp.placement.worldOrigin();
            int ox = plan.anchorPosition()[0];
            int oz = plan.anchorPosition()[2];
            int dx = o[0] - ox;
            int dz = o[2] - oz;
            int dist = Math.abs(dx) + Math.abs(dz);
            LOG.info("[materialize_village] placed role=" + rp.placement.role()
                    + " at=(" + o[0] + "," + o[1] + "," + o[2] + ")"
                    + " offset=(" + dx + "," + dz + ") manhattan=" + dist);

            // Journal entry — same shape as place_prefab / materialize_building. No
            // per-cell snapshot for villages (volumes get large); LIFO /undo is enough.
            try {
                long jid = journal.append(
                        playerUuid,
                        "village",
                        plan.name() + " · " + rp.placement.role(),
                        placementOrigin[0], placementOrigin[1], placementOrigin[2],
                        snapshotPlan.size(),
                        snapshotPlan.minX(), snapshotPlan.minY(), snapshotPlan.minZ(),
                        snapshotPlan.dimX(), snapshotPlan.dimY(), snapshotPlan.dimZ(),
                        snapshotPlan.snapshot());
                journalIds.add(jid);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[materialize_village] journal append failed (non-fatal)", t);
            }
        }

        // 5. Auto-routed paths between each building and the central feature.
        int pathBlocksPlaced = 0;
        VillagePlan.Paths pathsCfg = plan.paths();
        if (pathsCfg != null
                && pathsCfg.kind() == VillagePlan.PathKind.AUTO
                && village.centralFeature() != null) {
            String pathBlock = pathsCfg.block();
            if (pathBlock != null && !pathBlock.isBlank()) {
                PathRouteResult pathResult = routeVillagePaths(world, playerUuid, plan, village, area, pathBlock);
                pathBlocksPlaced = pathResult.placed();
                journalIds.addAll(pathResult.journalIds());
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        LOG.info("[materialize_village] by=" + safeUsername(sender)
                + " plan=" + plan.name()
                + " buildings=" + buildingsPlaced
                + " central=" + centralPlaced
                + " paths=" + pathBlocksPlaced
                + " elapsed=" + elapsedMs + "ms");

        return buildOkResponse(plan, buildingsPlaced, centralPlaced, pathBlocksPlaced,
                journalIds, elapsedMs);
    }

    /**
     * Route paths from every building plot's centre to the central feature plot. Reuses
     * {@link PathRouter} so it's the same A* the LLM-facing route_path tool uses. Skips
     * silently when there's no central feature.
     *
     * @return total number of path cells stamped (across all routes).
     */
    private PathRouteResult routeVillagePaths(@Nonnull World world,
                                              @Nonnull UUID playerUuid,
                                              @Nonnull VillagePlan plan,
                                              @Nonnull CompiledVillage village,
                                              @Nonnull VillageTerrainPreScanner.BuildableArea area,
                                              @Nonnull String pathBlockName) {
        // Resolve the path block id once.
        int pathBlockId;
        BlockType pathBlockType;
        try {
            pathBlockId = BlockType.getBlockIdOrUnknown(pathBlockName,
                    "materialize_village path", new Object[0]);
            pathBlockType = BlockType.fromString(pathBlockName);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[materialize_village] path block resolution failed for '"
                    + pathBlockName + "' — skipping paths", t);
            return new PathRouteResult(0, List.of());
        }
        if (pathBlockId == BlockType.UNKNOWN_ID || pathBlockType == null || pathBlockType.isUnknown()) {
            LOG.warning("[materialize_village] path block '" + pathBlockName
                    + "' resolves to UNKNOWN — skipping paths");
            return new PathRouteResult(0, List.of());
        }

        // Build a CellLookup once from the pre-scanned BuildableArea. Same shape as
        // RoutePathTool's lookup but backed by an in-memory index rather than a fresh scan.
        // Index world (x, z) → top Y for SOIL/ROCK cells.
        java.util.HashMap<Long, Integer> byPos = new java.util.HashMap<>(area.totalBuildableCells() * 2);
        for (VillageTerrainPreScanner.BuildableCell c : area.allCells()) {
            byPos.put(packPos(c.worldX(), c.worldZ()), c.topY());
        }
        PathRouter.CellLookup lookup = (x, z) -> byPos.get(packPos(x, z));

        int targetX = village.centralFeature().worldOrigin()[0];
        int targetZ = village.centralFeature().worldOrigin()[2];
        List<BlockPlacement> planned = new ArrayList<>();
        for (CompiledVillage.Placement b : village.buildings()) {
            int fromX = b.worldOrigin()[0];
            int fromZ = b.worldOrigin()[2];
            PathRouter.RouteResult route = PathRouter.route(fromX, fromZ, targetX, targetZ,
                    lookup, pathBlockName, PathRouter.Options.DEFAULT);
            if (!route.ok()) {
                LOG.fine("[materialize_village] no path for building " + b.role() + ": "
                        + route.error());
                continue;
            }
            planned.addAll(route.placements());
        }

        SnapshotPlan snapshotPlan = snapshotForPlacements(world, planned);
        int totalPlaced = 0;
        for (BlockPlacement p : planned) {
            long chunkKey = ChunkUtil.indexChunkFromBlock(p.x(), p.z());
            WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
            if (chunk == null) continue;
            int lx = p.x() & 31;
            int lz = p.z() & 31;
            try {
                chunk.setBlock(lx, p.y(), lz, pathBlockId, pathBlockType, 0, 0, 0);
                chunk.markNeedsSaving();
                totalPlaced++;
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[materialize_village] path setBlock failed at "
                        + p.x() + "," + p.y() + "," + p.z(), t);
            }
        }

        List<Long> journalIds = new ArrayList<>();
        if (totalPlaced > 0) {
            try {
                long jid = journal.append(
                        playerUuid,
                        "path",
                        plan.name() + " auto paths",
                        snapshotPlan.minX(), snapshotPlan.minY(), snapshotPlan.minZ(),
                        snapshotPlan.size(),
                        snapshotPlan.minX(), snapshotPlan.minY(), snapshotPlan.minZ(),
                        snapshotPlan.dimX(), snapshotPlan.dimY(), snapshotPlan.dimZ(),
                        snapshotPlan.snapshot());
                journalIds.add(jid);
            } catch (Throwable t) {
                LOG.log(Level.WARNING, "[materialize_village] path journal append failed (non-fatal)", t);
            }
        }
        return new PathRouteResult(totalPlaced, journalIds);
    }

    @Nonnull
    private static SnapshotPlan snapshotForSelection(@Nonnull World world,
                                                     @Nonnull BlockSelection selection,
                                                     @Nonnull Vector3i origin) {
        if (!selection.hasSelectionBounds()) {
            return SnapshotPlan.empty(origin.x, origin.y, origin.z);
        }
        Vector3i mn = selection.getSelectionMin();
        Vector3i mx = selection.getSelectionMax();
        int minX = origin.x + mn.x;
        int minY = origin.y + mn.y;
        int minZ = origin.z + mn.z;
        int dimX = mx.x - mn.x + 1;
        int dimY = mx.y - mn.y + 1;
        int dimZ = mx.z - mn.z + 1;
        int[] snapshot = captureIfUnderCap(world, minX, minY, minZ, dimX, dimY, dimZ);
        return new SnapshotPlan(minX, minY, minZ, dimX, dimY, dimZ, snapshot);
    }

    @Nonnull
    private static SnapshotPlan snapshotForPlacements(@Nonnull World world,
                                                      @Nonnull List<BlockPlacement> placements) {
        if (placements.isEmpty()) return SnapshotPlan.empty(0, 0, 0);
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (BlockPlacement p : placements) {
            if (p.x() < minX) minX = p.x(); if (p.x() > maxX) maxX = p.x();
            if (p.y() < minY) minY = p.y(); if (p.y() > maxY) maxY = p.y();
            if (p.z() < minZ) minZ = p.z(); if (p.z() > maxZ) maxZ = p.z();
        }
        int dimX = maxX - minX + 1;
        int dimY = maxY - minY + 1;
        int dimZ = maxZ - minZ + 1;
        int[] snapshot = captureIfUnderCap(world, minX, minY, minZ, dimX, dimY, dimZ);
        return new SnapshotPlan(minX, minY, minZ, dimX, dimY, dimZ, snapshot);
    }

    @Nullable
    private static int[] captureIfUnderCap(@Nonnull World world,
                                           int minX, int minY, int minZ,
                                           int dimX, int dimY, int dimZ) {
        int volume = dimX * dimY * dimZ;
        if (dimX <= 0 || dimY <= 0 || dimZ <= 0
                || volume <= 0 || volume > PlacementJournal.MAX_SNAPSHOT_VOLUME) {
            return null;
        }
        return BlockSnapshots.capture(world, minX, minY, minZ, dimX, dimY, dimZ);
    }

    @Nullable
    private static BlockSelection resolvePrefab(@Nonnull PrefabStore store, @Nonnull String idRaw) {
        // Normalise the same way PlacePrefabTool does.
        String id = idRaw.trim();
        if (id.startsWith("/")) id = id.substring(1).trim();
        if (!id.endsWith(".prefab.json")) id = id + ".prefab.json";

        BlockSelection sel = tryLookup(store::getAssetPrefab, id);
        if (sel != null) return sel;
        sel = tryLookup(store::getAssetPrefabFromAnyPack, id);
        if (sel != null) return sel;
        return tryLookup(store::getServerPrefab, id);
    }

    @Nullable
    private static BlockSelection tryLookup(
            @Nonnull java.util.function.Function<String, BlockSelection> lookup,
            @Nonnull String id) {
        try {
            return lookup.apply(id);
        } catch (Throwable t) {
            return null;
        }
    }

    @Nonnull
    private static String buildOkResponse(@Nonnull VillagePlan plan,
                                          int buildingsPlaced, boolean centralPlaced,
                                          int pathBlocksPlaced, @Nonnull List<Long> journalIds,
                                          long elapsedMs) {
        String summary = "Materialised '" + plan.name() + "': "
                + (centralPlaced ? "1 central + " : "")
                + buildingsPlaced + " building" + (buildingsPlaced == 1 ? "" : "s")
                + (pathBlocksPlaced > 0 ? " + " + pathBlocksPlaced + " path blocks" : "")
                + ". undo_last_placement reverts the last building.";

        StringBuilder b = new StringBuilder(512);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"name\":\"").append(esc(plan.name())).append("\",");
        b.append("\"buildings_placed\":").append(buildingsPlaced).append(',');
        b.append("\"central_placed\":").append(centralPlaced).append(',');
        b.append("\"path_blocks_placed\":").append(pathBlocksPlaced).append(',');
        b.append("\"journal_ids\":[");
        for (int i = 0; i < journalIds.size(); i++) {
            if (i > 0) b.append(',');
            b.append(journalIds.get(i));
        }
        b.append("],");
        b.append("\"elapsed_ms\":").append(elapsedMs);
        b.append('}');
        return b.toString();
    }

    private static long packPos(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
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

    /** Bundle a compiled placement with its resolved {@link BlockSelection}. */
    private record ResolvedPlacement(
            @Nonnull CompiledVillage.Placement placement,
            @Nonnull BlockSelection selection) {}

    private record SnapshotPlan(
            int minX, int minY, int minZ,
            int dimX, int dimY, int dimZ,
            @Nullable int[] snapshot) {

        @Nonnull
        int[] size() {
            return new int[]{ dimX, dimY, dimZ };
        }

        @Nonnull
        static SnapshotPlan empty(int x, int y, int z) {
            return new SnapshotPlan(x, y, z, 0, 0, 0, null);
        }
    }

    private record PathRouteResult(int placed, @Nonnull List<Long> journalIds) {}
}
