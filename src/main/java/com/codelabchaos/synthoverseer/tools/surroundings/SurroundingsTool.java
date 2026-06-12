package com.codelabchaos.synthoverseer.tools.surroundings;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.input.PlayerLookTracker;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.overseer.OverseerAvatarState;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.EntityChunk;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3f;

import javax.annotation.Nonnull;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Read-only structural scan ("crawler" flood-fill) of the air space around the player.
 * Replaces the prior sphere-histogram scan — see Story 2.7 in
 * {@code overseer-sprint-board.md} for the design discussion.
 *
 * <h2>What the LLM gets</h2>
 *
 * A JSON {@link SonarResults}: bounding box of the open space the player can move through,
 * the list of solid boundary voxels (absolute coords plus offsets), and per-id annotations for any
 * notable blocks on that boundary (ore, wood-trunk, chests, benches, doors, plants, fluids).
 *
 * <h2>Algorithm</h2>
 *
 * BFS crawlers start at the player's voxel and only step through air. When a crawler tries
 * to step into a solid voxel, that solid is recorded as a boundary and the crawler stops in
 * that direction (we never describe blocks the player couldn't see/reach without mining).
 *
 * <p>Compared to a dense sphere scan: a 25³ cube would be ~15,625 voxels (4.5 MB at naive
 * size); the boundary list for an open field with a flat floor is just the disk underfoot
 * (~few hundred entries), and for a cave it's the cave surface (~hundreds-low-thousands).
 *
 * <h2>Bounds & safety</h2>
 *
 * <ul>
 *   <li>{@code scan_radius} is the Manhattan-distance cap from the player ({@link #DEFAULT_RADIUS}
 *       default, capped at {@link #HARD_MAX_RADIUS}). Larger radius = larger possible boundary.</li>
 *   <li>{@link #MAX_OPEN_VOXELS} bounds how many air cells the crawlers can traverse before we
 *       stop early. Open-field scans hit this fast; cave scans rarely do.</li>
 *   <li>Unloaded chunks count toward {@code unloaded_chunks} and are treated as solid (the
 *       crawler stops there). We never force-load.</li>
 *   <li>All chunk reads happen on the world thread, via one {@code world.execute(...)} hop.
 *       Per-voxel reads are O(1) hashmap lookups; whole scan typically &lt; 20 ms.</li>
 * </ul>
 */
public final class SurroundingsTool implements Tool {

    private static final Logger LOG = Logger.getLogger(SurroundingsTool.class.getName());

    public static final String NAME = "query_surroundings";

    // BFS work is bounded by MAX_OPEN_VOXELS — increasing HARD_MAX_RADIUS only extends the
    // crawler's REACH, not its work. Empirical benchmark (SonarScalingBenchmark) confirms
    // r=128 in open scenes costs the same as r=25 (cap pins visited cells in <1ms). We raise
    // the radius cap to match scan_terrain so village-scale awareness is reachable. The voxel
    // budget is doubled (5k→10k) — enough to USE the larger reach in tight scenes without
    // ballooning the open-scene JSON payload. Truly wide-area awareness goes through
    // multiple stitched queries, not a single mega-scan (see sprint backlog: sonar stitching).
    /**
     * Manhattan-distance cap for the BFS. Bumped 96 → 128 (2026-05-30) — in confined scenes
     * the BFS hits walls long before the cap matters, so a higher ceiling costs nothing
     * there but unlocks 128-block awareness in caves / closed structures. Open-terrain
     * scans still bottleneck on {@link #MAX_OPEN_VOXELS} below.
     */
    private static final int HARD_MAX_RADIUS = 128;
    /** Default — players see ~64 blocks in any direction. */
    private static final int DEFAULT_RADIUS = 64;
    /**
     * Crawler budget — stops the BFS if open space is huge (e.g. open plain). Each visited
     * cell costs one {@code chunk.getBlock()} call (~2.3μs even with chunk caching), and
     * the world thread budget is ~16ms per tick — so this is the perf ceiling, not a data
     * limit. Bumps: 10k → 30k → 60k (2026-05-30). To go higher we need an async BFS
     * refactor (load chunks on world thread, BFS off-thread) so we don't hitch the server.
     */
    private static final int MAX_OPEN_VOXELS = 60000;
    private static final int STITCH_RADIUS_THRESHOLD = 32;
    private static final int STITCH_TILE_RADIUS = 20;
    private static final int STITCH_TILE_STEP = 24;
    private static final int STITCH_TILE_BUDGET = 12000;
    private static final long WORLD_HOP_TIMEOUT_MS = 5_000L;

    /**
     * Camera-view grid. Bumped 9×5 → 15×9 (2026-05-30) — same reasoning as the BFS bump.
     * The camera lidar was the LLM's load-bearing signal for "what am I looking at?" and 45
     * rays under-sampled busy scenes. 15×9 = 135 rays, still well under one tick at the
     * default 16m range with chunk caching.
     */
    private static final int CAMERA_COLS = 15;
    private static final int CAMERA_ROWS = 9;
    private static final int CAMERA_FOV_DEG = 90;
    private static final int DEFAULT_CAMERA_DISTANCE = 16;
    private static final int HARD_MAX_CAMERA_DISTANCE = 32;
    private static final double RAY_STEP = 0.5;
    private static final int RIPPLE_MAX_RADIUS = 24;
    private static final int RIPPLE_POINTS_PER_RING = 16;
    private static final long RIPPLE_STEP_MS = 180L;
    private static final String RIPPLE_PARTICLE_ID = "Blue_Beam";
    private static final Color RIPPLE_COLOR = new Color((byte) 0, (byte) 96, (byte) 127);
    private final PlayerLookTracker lookTracker;
    private final OverseerAvatarState overseerAvatarState;

    public SurroundingsTool(@Nonnull PlayerLookTracker lookTracker,
                            @Nonnull OverseerAvatarState overseerAvatarState) {
        this.lookTracker = lookTracker;
        this.overseerAvatarState = overseerAvatarState;
    }

    private static final String DESCRIPTION =
            "Use this for structural reads — building footprints, what's immediately around "
                    + "me, the shape of a room/cave, or a stitched larger surroundings scan. "
                    + "Sonar-style structural scan around a 3D point. Bounces off the first hard "
                    + "object in every direction and returns a 3D \"image\" of the visible "
                    + "blocks — crawlers expand through AIR only and report SOLID boundary "
                    + "blocks where they stop. Larger radii are internally tiled and stitched "
                    + "into one result to avoid open-field scan caps. Returns: stitched/tile "
                    + "diagnostics, open-space bounding box, boundary block positions as "
                    + "absolute world coords plus scan-relative offsets, top boundary block "
                    + "id counts/categories (use these to detect buildings/materials), annotated ids for notable "
                    + "boundary blocks (Ore_*, Wood_Trunk_*, Furniture_Chest_*, Bench_*, "
                    + "Door_*, Plant_*, Fluid_*), and a forward-facing lidar-style camera-view "
                    + "depth grid (camera grid only included when scanning at the player's "
                    + "position — there's no \"facing\" at a remote centre). Defaults the "
                    + "centre to the calling player; pass center_x/y/z (all three) to scan "
                    + "elsewhere. Boundary and entity entries use at=[x,y,z] absolute world coords; "
                    + "offset=[dx,dy,dz] is relative to the scan centre (+x east, +y up, +z south). "
                    + "For finding blocks BURIED behind walls (ore deposits, "
                    + "hidden chests), use prospect_blocks instead. For wide-area surface "
                    + "terrain (where can I build?, what's to the north?), use scan_terrain. "
                    + "For directional distance-to-the-horizon at long range (how far to the "
                    + "nearest wall/drop each way), use lidar_sphere.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_RADIUS
                    + ",\"description\":\"Manhattan-distance cap from scan centre (default "
                    + DEFAULT_RADIUS + ", max " + HARD_MAX_RADIUS + "). The BFS visited-cell "
                    + "budget bounds work; large radii are automatically split into stitched "
                    + "sub-scans. Use the default for typical 'what's around me' questions; "
                    + "bump higher (80-128) for village-scale awareness or wide outdoor scans; only drop below default "
                    + "if you specifically want a tight indoor scan.\"},"
                    + "\"camera_distance\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":"
                    + HARD_MAX_CAMERA_DISTANCE + ",\"description\":\"How far each camera-view "
                    + "ray marches in blocks (default " + DEFAULT_CAMERA_DISTANCE + ", max "
                    + HARD_MAX_CAMERA_DISTANCE + "). The camera-view grid is a coarse "
                    + CAMERA_COLS + "x" + CAMERA_ROWS + " depth map of what the player sees "
                    + "ahead. Only emitted when scanning at the player position.\"},"
                    + "\"center_x\":{\"type\":\"integer\",\"description\":\"Optional World X "
                    + "for scan centre. If all three of center_x/y/z are supplied, scan from "
                    + "that point instead of the player; camera-view is omitted because there "
                    + "is no facing at a remote point.\"},"
                    + "\"center_y\":{\"type\":\"integer\",\"description\":\"Optional World Y "
                    + "for scan centre.\"},"
                    + "\"center_z\":{\"type\":\"integer\",\"description\":\"Optional World Z "
                    + "for scan centre.\"}"
                    + "},"
                    + "\"required\":[]}";

    private final BlockNameRegistry names = new BlockNameRegistry();

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();

        // Optional remote-scan: all three of center_x/y/z must be supplied. When set, we
        // skip the player-context check (RCON/console can drive a remote sonar) and don't
        // build the camera-view (there's no "facing" at a remote point).
        Integer cxArg = parseOptionalInt(args.get("center_x"));
        Integer cyArg = parseOptionalInt(args.get("center_y"));
        Integer czArg = parseOptionalInt(args.get("center_z"));
        boolean remoteScan = cxArg != null && cyArg != null && czArg != null;

        if (!remoteScan && playerEntity == null) {
            return "{\"error\":\"no player context AND no center_x/y/z supplied — "
                    + "query_surroundings needs a centre\"}";
        }

        int requestedRadius = parseRadius(args.get("radius"));
        int radius = Math.max(1, Math.min(requestedRadius, HARD_MAX_RADIUS));

        int requestedCameraDist = parseIntArg(args.get("camera_distance"), DEFAULT_CAMERA_DISTANCE);
        int cameraDistance = Math.max(1, Math.min(requestedCameraDist, HARD_MAX_CAMERA_DISTANCE));

        World world = context.world();
        Store<EntityStore> store = context.store();

        // Capture override coords as primitives + a flag so the world-thread closure doesn't
        // need JDT flow analysis to prove non-nullness across the lambda boundary.
        final int overrideX = remoteScan ? cxArg.intValue() : 0;
        final int overrideY = remoteScan ? cyArg.intValue() : 0;
        final int overrideZ = remoteScan ? czArg.intValue() : 0;
        final boolean useOverride = remoteScan;
        final Ref<EntityStore> playerRef = playerEntity;

        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(scanOnWorldThread(context, playerRef, store, world, radius, cameraDistance,
                        useOverride, overrideX, overrideY, overrideZ));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[query_surroundings] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: " + escapeForJson(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    /** Parse an optional int arg; return null when missing, non-numeric, or unparseable. */
    @javax.annotation.Nullable
    private static Integer parseOptionalInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    /** Runs on the world thread. Resolves centre (player or override), BFS-crawls open space, builds summary. */
    @Nonnull
    private String scanOnWorldThread(@Nonnull ToolCallContext context,
                                     @javax.annotation.Nullable Ref<EntityStore> playerEntity,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull World world,
                                     int radius,
                                     int cameraDistance,
                                     boolean useOverride,
                                     int overrideX, int overrideY, int overrideZ) {
        // BFS centre — where the air-flood explores from. For remote scans, this is the
        // LLM-supplied override; for default scans, the player's voxel position.
        int cx, cy, cz;
        // Camera lidar origin + rotation — when a player exists, we ALWAYS read these from
        // their transform so the camera grid stays useful even on remote-coord scans.
        // (Before 2026-05-30 the lidar was 'skipped (remote scan)' whenever the LLM passed
        // explicit center coords, which lost the most valuable signal — the LLM's good
        // answers consistently came from the camera grid hits.)
        Rotation3f rotation = null;
        PlayerLookTracker.Snapshot rotationSnapshot = null;
        double cameraEyeX = 0, cameraEyeY = 0, cameraEyeZ = 0;
        if (useOverride) {
            cx = overrideX;
            cy = overrideY;
            cz = overrideZ;
            // Try to read the player's transform anyway for the camera lidar — only the BFS
            // pivots on the override.
            if (playerEntity != null) {
                TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
                if (transform != null) {
                    Vector3d pos = transform.getPosition();
                    rotationSnapshot = playerRotation(playerEntity, store, transform);
                    rotation = rotationSnapshot.rotation();
                    cameraEyeX = pos.x;
                    cameraEyeY = pos.y + 1.6;
                    cameraEyeZ = pos.z;
                }
            }
        } else {
            if (playerEntity == null) {
                return "{\"error\":\"no player ref for default-centre scan\"}";
            }
            TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
            if (transform == null) {
                return "{\"error\":\"player has no TransformComponent — cannot determine position\"}";
            }
            Vector3d pos = transform.getPosition();
            cx = (int) Math.floor(pos.x);
            cy = (int) Math.floor(pos.y);
            cz = (int) Math.floor(pos.z);
            rotationSnapshot = playerRotation(playerEntity, store, transform);
            rotation = rotationSnapshot.rotation();
            cameraEyeX = pos.x;
            cameraEyeY = pos.y + 1.6;
            cameraEyeZ = pos.z;
        }

        UUID playerUuid = OverseerAvatarState.playerUuid(context);
        if (playerUuid != null) {
            overseerAvatarState.updateOnWorldThread(context, playerUuid,
                    new Vector3d(cx, cy, cz), useOverride ? "query_surroundings_remote" : "query_surroundings");
        }

        scheduleQueryRipple(context, world, playerEntity, cx, cy, cz, radius);

        SonarResults summary = new SonarResults(cx, cy, cz, radius);

        // Chunk cache + unloaded tracking — same pattern as the prior sphere scan.
        Map<Long, WorldChunk> chunkCache = new HashMap<>(32);
        Set<Long> unloadedSeen = new HashSet<>(8);

        long t0 = System.nanoTime();
        Set<Long> globalOpen = new HashSet<>(Math.min(MAX_OPEN_VOXELS, 65536));
        Set<Long> globalBoundary = new HashSet<>(4096);

        StitchStats stitch = (radius > STITCH_RADIUS_THRESHOLD)
                ? runStitchedCrawlers(world, names, chunkCache, unloadedSeen, summary,
                        cx, cy, cz, radius, globalOpen, globalBoundary)
                : runCrawler(world, names, chunkCache, unloadedSeen, summary,
                        cx, cy, cz, cx, cy, cz, radius, MAX_OPEN_VOXELS, globalOpen, globalBoundary);
        summary.markStitched(stitch.tilesScanned(), stitch.tilesCapped());

        // Entity scan — entities (candles, torches, dropped items, NPCs, animals) live in
        // each chunk's EntityChunk subsystem, NOT the voxel grid. We iterate every chunk we
        // already loaded for the BFS scan and record entities whose positions are within
        // the scan radius of the player. The caller doesn't need to be a player — we just
        // need positions for comparison.
        scanEntitiesInTouchedChunks(store, chunkCache, summary, cx, cy, cz, radius);

        // Camera-view raycast — only when scanning from the player's perspective. Remote
        // scans have no "facing", so the camera grid would be meaningless; omit it.
        String centerDesc = "skipped (remote scan)";
        String yawStr = "n/a";
        String pitchStr = "n/a";
        if (rotation != null) {
            // Runs after BFS so we share the chunk cache (most rays hit the same chunks).
            SonarResults.CameraView cam = buildCameraView(world, names, chunkCache, unloadedSeen,
                    cameraEyeX, cameraEyeY, cameraEyeZ, rotationSnapshot, cameraDistance);
            summary.setCameraView(cam);
            SonarResults.RayHit centerHit = cam.grid()[CAMERA_ROWS / 2][CAMERA_COLS / 2];
            centerDesc = (centerHit == null)
                    ? "no-hit-within-" + cameraDistance + "m"
                    : ("d=" + String.format(java.util.Locale.ROOT, "%.1f", centerHit.d()) + " id=" + centerHit.id());
            yawStr = String.format(java.util.Locale.ROOT, "%.1f", rotation.yaw());
            pitchStr = String.format(java.util.Locale.ROOT, "%.1f", rotation.pitch());
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        summary.setElapsedMs(elapsedMs);
        LOG.info("[query_surroundings] r=" + radius + " cx,cy,cz=" + cx + "," + cy + "," + cz
                + " open=" + summary.openVoxelsScannedRaw()
                + " boundary=" + globalBoundary.size()
                + " stitched=" + (stitch.tilesScanned() > 1)
                + " tiles=" + stitch.tilesScanned()
                + " tiles-capped=" + stitch.tilesCapped()
                + " entities=" + summary.entityCount()
                + " camera=" + (rotation != null
                        ? CAMERA_COLS + "x" + CAMERA_ROWS + "@" + cameraDistance + "m"
                        : "skipped")
                + " center-ray=[" + centerDesc + "]"
                + " yaw=" + yawStr
                + " pitch=" + pitchStr
                + " chunks-touched=" + (chunkCache.size() + unloadedSeen.size())
                + " unloaded=" + unloadedSeen.size()
                + " elapsed=" + elapsedMs + "ms"
                + " names-cached=" + names.cachedSize());

        return summary.toJson();
    }

    @Nonnull
    private static StitchStats runStitchedCrawlers(@Nonnull World world,
                                                  @Nonnull BlockNameRegistry names,
                                                  @Nonnull Map<Long, WorldChunk> chunkCache,
                                                  @Nonnull Set<Long> unloadedSeen,
                                                  @Nonnull SonarResults summary,
                                                  int originX, int originY, int originZ,
                                                  int requestedRadius,
                                                  @Nonnull Set<Long> globalOpen,
                                                  @Nonnull Set<Long> globalBoundary) {
        int tilesScanned = 0;
        int tilesCapped = 0;

        // Always scan the true origin first so camera-adjacent geometry and entities are
        // represented even if the generated grid later skips a far diagonal.
        StitchStats center = runCrawler(world, names, chunkCache, unloadedSeen, summary,
                originX, originY, originZ, originX, originY, originZ,
                STITCH_TILE_RADIUS, STITCH_TILE_BUDGET, globalOpen, globalBoundary);
        tilesScanned += center.tilesScanned();
        tilesCapped += center.tilesCapped();

        List<Integer> offsets = stitchOffsets(requestedRadius);
        for (int ox : offsets) {
            for (int oz : offsets) {
                if (ox == 0 && oz == 0) continue;
                // Use the requested radius as the public area of interest. Tiles are arranged
                // across the X/Z footprint because vertical coverage comes from each flood fill.
                if (Math.abs(ox) + Math.abs(oz) > requestedRadius) continue;
                StitchStats tile = runCrawler(world, names, chunkCache, unloadedSeen, summary,
                        originX, originY, originZ,
                        originX + ox, originY, originZ + oz,
                        STITCH_TILE_RADIUS, STITCH_TILE_BUDGET, globalOpen, globalBoundary);
                tilesScanned += tile.tilesScanned();
                tilesCapped += tile.tilesCapped();
            }
        }

        return new StitchStats(tilesScanned, tilesCapped);
    }

    @Nonnull
    private static List<Integer> stitchOffsets(int requestedRadius) {
        List<Integer> offsets = new ArrayList<>();
        offsets.add(0);
        for (int d = STITCH_TILE_STEP; d <= requestedRadius; d += STITCH_TILE_STEP) {
            offsets.add(-d);
            offsets.add(d);
        }
        offsets.sort(Integer::compareTo);
        return offsets;
    }

    @Nonnull
    private static StitchStats runCrawler(@Nonnull World world,
                                          @Nonnull BlockNameRegistry names,
                                          @Nonnull Map<Long, WorldChunk> chunkCache,
                                          @Nonnull Set<Long> unloadedSeen,
                                          @Nonnull SonarResults summary,
                                          int originX, int originY, int originZ,
                                          int centerX, int centerY, int centerZ,
                                          int radius,
                                          int openBudget,
                                          @Nonnull Set<Long> globalOpen,
                                          @Nonnull Set<Long> globalBoundary) {
        Set<Long> visited = new HashSet<>(1024);
        Deque<long[]> queue = new ArrayDeque<>();

        BlockProbe seed = readBlock(world, names, chunkCache, unloadedSeen, summary, centerX, centerY, centerZ);
        if (seed == null) {
            return new StitchStats(1, 0);
        }
        if (!seed.isAir) {
            long boundaryKey = coordKey(centerX, centerY, centerZ);
            if (globalBoundary.add(boundaryKey)) {
                summary.recordBoundary(centerX - originX, centerY - originY, centerZ - originZ, seed.name);
            }
            return new StitchStats(1, 0);
        }

        visited.add(coordKey(0, 0, 0));
        queue.add(new long[]{0, 0, 0});
        recordOpenIfNew(summary, globalOpen, originX, originY, originZ, centerX, centerY, centerZ);

        int localOpen = 1;
        boolean capped = false;
        int[][] dirs = {
                {+1, 0, 0}, {-1, 0, 0},
                {0, +1, 0}, {0, -1, 0},
                {0, 0, +1}, {0, 0, -1}
        };

        while (!queue.isEmpty()) {
            if (localOpen >= openBudget) {
                capped = true;
                break;
            }
            long[] cell = queue.poll();
            int dx = (int) cell[0], dy = (int) cell[1], dz = (int) cell[2];

            for (int[] d : dirs) {
                int ndx = dx + d[0];
                int ndy = dy + d[1];
                int ndz = dz + d[2];
                if (Math.abs(ndx) + Math.abs(ndy) + Math.abs(ndz) > radius) continue;

                long localKey = coordKey(ndx, ndy, ndz);
                if (!visited.add(localKey)) continue;

                int wx = centerX + ndx;
                int wy = centerY + ndy;
                int wz = centerZ + ndz;
                BlockProbe p = readBlock(world, names, chunkCache, unloadedSeen, summary, wx, wy, wz);
                if (p == null) continue;

                if (p.isAir) {
                    localOpen++;
                    recordOpenIfNew(summary, globalOpen, originX, originY, originZ, wx, wy, wz);
                    queue.add(new long[]{ndx, ndy, ndz});
                } else {
                    long boundaryKey = coordKey(wx, wy, wz);
                    if (globalBoundary.add(boundaryKey)) {
                        summary.recordBoundary(wx - originX, wy - originY, wz - originZ, p.name);
                    }
                }
            }
        }

        if (capped) summary.noteHitRadiusCap();
        return new StitchStats(1, capped ? 1 : 0);
    }

    private static void recordOpenIfNew(@Nonnull SonarResults summary,
                                        @Nonnull Set<Long> globalOpen,
                                        int originX, int originY, int originZ,
                                        int wx, int wy, int wz) {
        if (globalOpen.add(coordKey(wx, wy, wz))) {
            summary.recordOpen(wx - originX, wy - originY, wz - originZ);
        }
    }

    private record StitchStats(int tilesScanned, int tilesCapped) {}

    /**
     * Player-only visual feedback for sonar reads. We do not emit one particle per probed
     * voxel: large scans can touch tens of thousands of cells. Instead, emit a short
     * expanding ring sequence around the scan center so the player can see that the
     * Overseer just "pinged" the area.
     */
    private static void scheduleQueryRipple(@Nonnull ToolCallContext context,
                                            @Nonnull World world,
                                            @javax.annotation.Nullable Ref<EntityStore> audienceRef,
                                            int cx, int cy, int cz,
                                            int scanRadius) {
        if (audienceRef == null) return;
        int visualRadius = Math.max(2, Math.min(scanRadius, RIPPLE_MAX_RADIUS));
        int[] rings = new int[] {
                0,
                Math.max(2, visualRadius / 4),
                Math.max(3, visualRadius / 2),
                Math.max(4, (visualRadius * 3) / 4),
                visualRadius
        };
        for (int i = 0; i < rings.length; i++) {
            final int ring = rings[i];
            try {
                context.plugin().executor().schedule(
                        () -> world.execute(() -> emitRippleRing(context, audienceRef, cx, cy, cz, ring)),
                        i * RIPPLE_STEP_MS,
                        TimeUnit.MILLISECONDS);
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[query_surroundings] ripple schedule failed", t);
                return;
            }
        }
    }

    private static void emitRippleRing(@Nonnull ToolCallContext context,
                                       @Nonnull Ref<EntityStore> audienceRef,
                                       int cx, int cy, int cz,
                                       int radius) {
        try {
            if (radius <= 0) {
                spawnRippleParticle(context, audienceRef, cx + 0.5, cy + 1.2, cz + 0.5);
                return;
            }
            for (int i = 0; i < RIPPLE_POINTS_PER_RING; i++) {
                double a = (Math.PI * 2.0 * i) / RIPPLE_POINTS_PER_RING;
                double x = cx + 0.5 + Math.cos(a) * radius;
                double z = cz + 0.5 + Math.sin(a) * radius;
                spawnRippleParticle(context, audienceRef, x, cy + 1.2, z);
            }
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[query_surroundings] ripple emit failed", t);
        }
    }

    private static void spawnRippleParticle(@Nonnull ToolCallContext context,
                                            @Nonnull Ref<EntityStore> audienceRef,
                                            double x, double y, double z) {
        WorldParticle particle = new WorldParticle(
                RIPPLE_PARTICLE_ID,
                RIPPLE_COLOR,
                0.35f,
                new Vector3f(0, 0, 0),
                new com.hypixel.hytale.protocol.Direction(0f, 0f, 0f));
        ParticleUtil.spawnParticleEffect(particle,
                new Vector3d(x, y, z),
                java.util.List.of(audienceRef),
                context.store());
    }

    @Nonnull
    private PlayerLookTracker.Snapshot playerRotation(@Nonnull Ref<EntityStore> playerEntity,
                                                      @Nonnull Store<EntityStore> store,
                                                      @Nonnull TransformComponent transform) {
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (playerRef != null) {
            PlayerLookTracker.Snapshot snapshot = lookTracker.snapshot(playerRef, transform.getRotation());
            if (snapshot != null) return snapshot;
        }
        return new PlayerLookTracker.Snapshot(transform.getRotation(), "transform_component", -1, false);
    }

    /**
     * Walk every chunk we already loaded for the BFS scan, pull its {@link EntityChunk}, and
     * record any entity whose position is within {@code radius} of the player. Skips the
     * caller's own entity (the player asking) so the snapshot is "things around me," not
     * "me plus stuff around me." Records a coarse {@code kind} string — full id resolution
     * (NPC role, item type, candle/torch/sign type) requires per-component lookups and is
     * tracked as a follow-up.
     */
    private static void scanEntitiesInTouchedChunks(@Nonnull Store<EntityStore> store,
                                                    @Nonnull Map<Long, WorldChunk> chunkCache,
                                                    @Nonnull SonarResults summary,
                                                    int cx, int cy, int cz,
                                                    int radius) {
        for (WorldChunk chunk : chunkCache.values()) {
            EntityChunk ec;
            try {
                ec = chunk.getEntityChunk();
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[query_surroundings] getEntityChunk failed", t);
                continue;
            }
            if (ec == null) continue;
            for (Ref<EntityStore> entityRef : ec.getEntityReferences()) {
                if (entityRef == null || !entityRef.isValid()) continue;
                TransformComponent t;
                try {
                    t = store.getComponent(entityRef, TransformComponent.getComponentType());
                } catch (Throwable ex) {
                    continue;
                }
                if (t == null) continue;
                Vector3d ep = t.getPosition();
                int edx = (int) Math.floor(ep.x) - cx;
                int edy = (int) Math.floor(ep.y) - cy;
                int edz = (int) Math.floor(ep.z) - cz;
                if (Math.abs(edx) + Math.abs(edy) + Math.abs(edz) > radius) continue;

                // Best-effort kind classification. PlayerRef present → player; otherwise a
                // generic "Entity" with relative position. Specific id resolution (candle,
                // torch, item drop, NPC role) is a follow-up — see overseer-sprint-board.
                String kind;
                PlayerRef pr = null;
                try {
                    pr = store.getComponent(entityRef, PlayerRef.getComponentType());
                } catch (Throwable ignored) {
                    // No PlayerRef component is fine — many entities don't have one.
                }
                if (pr != null) {
                    String name = safeUsername(pr);
                    kind = "Player:" + (name == null ? "?" : name);
                } else {
                    kind = "Entity";
                }
                summary.recordEntity(edx, edy, edz, kind);
            }
        }
    }

    @javax.annotation.Nullable
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try {
            return pr.getUsername();
        } catch (Throwable t) {
            return null;
        }
    }

    /**
     * Cast a {@code CAMERA_COLS × CAMERA_ROWS} grid of rays from the player's eye, marching
     * each in {@link #RAY_STEP}-block increments until first solid hit or {@code maxDistance}.
     * Result is a depth+id grid the LLM can read as a coarse "camera view."
     */
    @Nonnull
    private static SonarResults.CameraView buildCameraView(@Nonnull World world,
                                                           @Nonnull BlockNameRegistry names,
                                                           @Nonnull Map<Long, WorldChunk> chunkCache,
                                                           @Nonnull Set<Long> unloadedSeen,
                                                           double eyeX, double eyeY, double eyeZ,
                                                            @Nonnull PlayerLookTracker.Snapshot snapshot,
                                                            int maxDistance) {
        Rotation3f rotation = snapshot.rotation();
        double yawRad = Math.toRadians(rotation.yaw());
        double pitchRad = Math.toRadians(rotation.pitch());

        // Standard FPS basis: forward derived from yaw + pitch (yaw rotates around +y,
        // pitch around the right-axis). Hytale uses +x east, +y up, +z south; yaw=0
        // looks along -z in most engines but the exact sign is checkable from the log.
        double cosP = Math.cos(pitchRad);
        double sinP = Math.sin(pitchRad);
        double cosY = Math.cos(yawRad);
        double sinY = Math.sin(yawRad);

        double fX = -sinY * cosP;
        double fY = sinP;
        double fZ = -cosY * cosP;

        // Right vector (perpendicular to forward, in the xz plane).
        double rX = cosY;
        double rZ = -sinY;
        // Up vector via cross(right, forward), normalized.
        double uX = rZ * fY - 0.0 * fZ;
        double uY = 0.0 * fX - rX * fZ;
        double uZ = rX * 0.0 - rZ * fX;
        double uLen = Math.sqrt(uX * uX + uY * uY + uZ * uZ);
        if (uLen > 0) { uX /= uLen; uY /= uLen; uZ /= uLen; }

        double fovHRad = Math.toRadians(CAMERA_FOV_DEG);
        double aspect = (double) CAMERA_COLS / CAMERA_ROWS;
        double fovVRad = 2.0 * Math.atan(Math.tan(fovHRad / 2.0) / aspect);

        SonarResults.RayHit[][] grid = new SonarResults.RayHit[CAMERA_ROWS][CAMERA_COLS];

        for (int row = 0; row < CAMERA_ROWS; row++) {
            // row 0 = top of screen (positive vertical angle relative to forward), so we
            // bias the angle by +fovV/2 at row 0 and -fovV/2 at the bottom.
            double vFrac = (CAMERA_ROWS == 1) ? 0.0
                    : (((CAMERA_ROWS - 1 - row) / (double) (CAMERA_ROWS - 1)) * 2.0 - 1.0);
            double vAngle = vFrac * (fovVRad / 2.0);

            for (int col = 0; col < CAMERA_COLS; col++) {
                double hFrac = (CAMERA_COLS == 1) ? 0.0
                        : ((col / (double) (CAMERA_COLS - 1)) * 2.0 - 1.0);
                double hAngle = hFrac * (fovHRad / 2.0);

                // Build the ray direction by rotating forward by (hAngle, vAngle) in the
                // (right, up) plane.
                double cH = Math.cos(hAngle), sH = Math.sin(hAngle);
                double cV = Math.cos(vAngle), sV = Math.sin(vAngle);

                double dirX = fX * cH * cV + rX * sH * cV + uX * sV;
                double dirY = fY * cH * cV +                 uY * sV;
                double dirZ = fZ * cH * cV + rZ * sH * cV + uZ * sV;
                double dLen = Math.sqrt(dirX * dirX + dirY * dirY + dirZ * dirZ);
                if (dLen > 0) { dirX /= dLen; dirY /= dLen; dirZ /= dLen; }

                grid[row][col] = marchRay(world, names, chunkCache, unloadedSeen,
                        eyeX, eyeY, eyeZ, dirX, dirY, dirZ, maxDistance);
            }
        }

        return new SonarResults.CameraView(rotation.yaw(), rotation.pitch(),
                snapshot.source(), snapshot.ageMillis(),
                CAMERA_FOV_DEG, CAMERA_COLS, CAMERA_ROWS, maxDistance, grid);
    }

    /** March a ray in {@link #RAY_STEP} increments until first non-air hit or max distance. */
    private static SonarResults.RayHit marchRay(@Nonnull World world,
                                                @Nonnull BlockNameRegistry names,
                                                @Nonnull Map<Long, WorldChunk> chunkCache,
                                                @Nonnull Set<Long> unloadedSeen,
                                                double ox, double oy, double oz,
                                                double dx, double dy, double dz,
                                                int maxDistance) {
        int steps = (int) Math.ceil(maxDistance / RAY_STEP);
        int lastBx = Integer.MIN_VALUE, lastBy = Integer.MIN_VALUE, lastBz = Integer.MIN_VALUE;
        for (int i = 1; i <= steps; i++) {
            double d = i * RAY_STEP;
            double x = ox + dx * d;
            double y = oy + dy * d;
            double z = oz + dz * d;
            int bx = (int) Math.floor(x);
            int by = (int) Math.floor(y);
            int bz = (int) Math.floor(z);
            // Skip if we haven't entered a new voxel since the last step.
            if (bx == lastBx && by == lastBy && bz == lastBz) continue;
            lastBx = bx; lastBy = by; lastBz = bz;

            if (by < 0 || by > 255) {
                // Treat world floor/ceiling as a hit.
                return new SonarResults.RayHit(d, "world_edge");
            }
            long chunkKey = ChunkUtil.indexChunkFromBlock(bx, bz);
            WorldChunk chunk = chunkCache.get(chunkKey);
            if (chunk == null) {
                if (unloadedSeen.contains(chunkKey)) return null;  // can't probe further
                chunk = world.getChunkIfLoaded(chunkKey);
                if (chunk == null) {
                    unloadedSeen.add(chunkKey);
                    return null;
                }
                chunkCache.put(chunkKey, chunk);
            }
            int lx = bx & 31;
            int lz = bz & 31;
            int blockId;
            try {
                blockId = chunk.getBlock(lx, by, lz);
            } catch (Throwable t) {
                return null;
            }
            String name = names.name(blockId);
            if (!"Air".equals(name)) {
                return new SonarResults.RayHit(d, name);
            }
            // Air in the base grid — but maybe a sub-voxel block-entity overlay (candle,
            // torch, sign, etc.). Same heuristic as readBlock above.
            try {
                if (chunk.getBlockComponentEntity(lx, by, lz) != null) {
                    return new SonarResults.RayHit(d, "BlockEntity");
                }
            } catch (Throwable ignored) {
                // Fall through; continue the ray.
            }
        }
        return null;
    }

    /** Pack three signed coordinates into one key. Valid for normal Hytale world ranges. */
    private static long coordKey(int x, int y, int z) {
        long ox = (long) x + 1_048_576L;
        long oy = (long) y + 1_048_576L;
        long oz = (long) z + 1_048_576L;
        return (ox << 42) ^ (oy << 21) ^ oz;
    }

    /**
     * Read one block, populating chunk cache + unloaded tracking. Returns null on unloaded.
     *
     * <p>When the base voxel comes back as Air but a block-entity overlay sits at the same
     * coordinates ({@code chunk.getBlockComponentEntity(lx, wy, lz) != null}), we treat the
     * voxel as solid with the placeholder name {@code "BlockEntity"}. That covers candles,
     * torches, signs, growing plants, and other sub-voxel decorations that don't register
     * in the base block grid. The placeholder is enough for the LLM to know "something is
     * there"; resolving the specific id requires a deeper component-store query and is
     * tracked as a follow-up.
     */
    private static BlockProbe readBlock(@Nonnull World world,
                                        @Nonnull BlockNameRegistry names,
                                        @Nonnull Map<Long, WorldChunk> chunkCache,
                                        @Nonnull Set<Long> unloadedSeen,
                                        @Nonnull SonarResults summary,
                                        int wx, int wy, int wz) {
        if (wy < 0 || wy > 255) {
            // Treat out-of-y as solid (world floor / ceiling).
            return new BlockProbe(false, "world_edge");
        }
        long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
        WorldChunk chunk = chunkCache.get(chunkKey);
        if (chunk == null) {
            if (unloadedSeen.contains(chunkKey)) return null;
            chunk = world.getChunkIfLoaded(chunkKey);
            if (chunk == null) {
                unloadedSeen.add(chunkKey);
                summary.noteUnloadedChunk();
                return null;
            }
            chunkCache.put(chunkKey, chunk);
        }
        int lx = wx & 31;
        int lz = wz & 31;
        int blockId;
        try {
            blockId = chunk.getBlock(lx, wy, lz);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[query_surroundings] getBlock failed at " + wx + "," + wy + "," + wz, t);
            return new BlockProbe(false, "read_error");
        }
        String name = names.name(blockId);
        if ("Air".equals(name)) {
            // Air at the base voxel — but maybe a block-entity overlay (candle/torch/sign)?
            try {
                if (chunk.getBlockComponentEntity(lx, wy, lz) != null) {
                    return new BlockProbe(false, "BlockEntity");
                }
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[query_surroundings] getBlockComponentEntity failed at "
                        + wx + "," + wy + "," + wz, t);
                // Fall through to treating as air.
            }
            return new BlockProbe(true, "Air");
        }
        return new BlockProbe(false, name);
    }

    private record BlockProbe(boolean isAir, @Nonnull String name) {}

    private static int parseRadius(Object raw) {
        return parseIntArg(raw, DEFAULT_RADIUS);
    }

    private static int parseIntArg(Object raw, int fallback) {
        if (raw == null) return fallback;
        if (raw instanceof Number n) return n.intValue();
        if (raw instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Nonnull
    private static String escapeForJson(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
