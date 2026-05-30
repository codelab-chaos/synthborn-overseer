package com.codelabchaos.synthoverseer.tools.lidar;

import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Full-sphere voxel lidar — cast rays from an eye position in every direction at a
 * configurable angular resolution, record the first solid hit per ray. Complements (does
 * not replace) the BFS sonar in {@code SurroundingsTool}: the BFS gives "dense surface
 * outline of reachable space," this gives "uniform directional sampling out to 128 blocks
 * regardless of reachability."
 *
 * <h2>Why both</h2>
 *
 * BFS surface-pings densely sample what the player could navigate to (and so over-sample
 * nearby walls + miss distant terrain). Sphere lidar uniformly samples every direction
 * (and so under-samples small alcoves but catches the cabin behind the trees at 100
 * blocks). Together: complete coverage.
 *
 * <h2>Cost</h2>
 *
 * Each ray walks up to {@code radius} voxels at {@link #RAY_STEP} per step, with chunk
 * caching so most reads are O(1) palette lookups. Measured ~13μs per ray at radius=128.
 * Sample sizes:
 *
 * <ul>
 *   <li>5° resolution: 73×37 = 2,701 rays, ~35ms world-thread (borderline — visible 2-tick stall)</li>
 *   <li>3° resolution: 120×60 = 7,200 rays, ~95ms (definitely hitches — async refactor needed)</li>
 *   <li>1° resolution: 360×180 = 64,800 rays, ~840ms (not viable on world thread)</li>
 * </ul>
 *
 * v1 runs synchronously on the world thread. Move to async (chunk preload on world thread,
 * raycast off-thread) when the LLM starts asking for &lt; 3° regularly.
 *
 * <h2>Coordinate convention</h2>
 *
 * Same as {@code SurroundingsTool}: yaw=0 looks along -z, +x is east, +y is up.
 * Azimuth in this lidar is absolute world-azimuth (0° = north / -z, increasing clockwise
 * looking down), elevation is the angle above the horizon (+90° = straight up,
 * -90° = straight down). No player rotation involved — the sphere is uniform regardless
 * of where the player is facing.
 */
public final class SphereLidar {

    private static final Logger LOG = Logger.getLogger(SphereLidar.class.getName());

    /** Step size in blocks. Matches SurroundingsTool's RAY_STEP. */
    private static final double RAY_STEP = 0.5;

    /** Hytale world Y bounds. */
    private static final int WORLD_Y_MIN = 0;
    private static final int WORLD_Y_MAX = 255;

    private SphereLidar() {}

    /**
     * One ray's first-hit, before dedupe. Internal — the scan post-processes these into
     * {@link Voxel} records keyed by (x, y, z) so the LLM-facing output is dedup'd.
     */
    private record RayHit(
            double azimuthDeg,
            double elevationDeg,
            double distance,
            int hitX, int hitY, int hitZ,
            int blockId,
            @Nonnull String blockName) {}

    /**
     * A unique voxel hit by one or more rays. {@code rayCount} carries the angular size
     * signal — a flat wall close to the player gets pinged by dozens of rays and shows up
     * as one Voxel with {@code rayCount=N}; a distant rock gets a single ray and N=1.
     * {@code distance} is the nearest ray's distance to that voxel (deepest into it).
     * {@code centerAzimuthDeg / centerElevationDeg} are the mean direction of all rays
     * hitting this voxel, so the LLM can say "to your NE" without re-derivation.
     */
    public record Voxel(
            int x, int y, int z,
            int blockId,
            @Nonnull String blockName,
            double distance,
            int rayCount,
            double centerAzimuthDeg,
            double centerElevationDeg) {}

    /**
     * Scan result. {@code voxels} is the dedup'd unique-voxel list (one entry per distinct
     * (x,y,z) hit by at least one ray). {@code raysFired} / {@code raysHit} report the raw
     * pre-dedupe counts so the LLM can see angular coverage. {@code histogram} is
     * block-name → count of UNIQUE voxels (not raw rays — same block hit by 10 rays counts
     * as one voxel in the histogram, so the histogram represents distinct visible blocks).
     */
    public record Scan(
            int radius,
            double angularResolutionDeg,
            int raysFired,
            int raysHit,
            int missCount,
            int unloadedSeenCount,
            int uniqueVoxels,
            long elapsedMs,
            @Nonnull java.util.List<Voxel> voxels,
            @Nonnull Map<String, Integer> histogram) {}

    /**
     * Run the full-sphere scan. Must be invoked on the world thread (uses
     * {@code World.getChunkIfLoaded} + {@code WorldChunk.getBlock}).
     */
    @Nonnull
    public static Scan scan(@Nonnull World world,
                            @Nonnull Vector3d eye,
                            int radius,
                            double angularResolutionDeg,
                            @Nonnull BlockNameRegistry names) {
        long t0 = System.nanoTime();

        // Local chunk cache so ray N+1 doesn't re-resolve the chunk ray N already touched.
        Map<Long, WorldChunk> chunkCache = new HashMap<>(128);
        Set<Long> unloadedSeen = new HashSet<>(8);

        // Direction grid: azimuth in [0, 360), elevation in [-90, +90]. We include +90
        // and -90 as single rays (pole singularity — at the poles all azimuths point the
        // same way, so we emit one pole ray instead of N redundant ones).
        int azSteps = Math.max(1, (int) Math.round(360.0 / angularResolutionDeg));
        // Elevation: -90..+90 split into steps of angularResolutionDeg, plus the two poles.
        int elInteriorSteps = Math.max(0, (int) Math.round(180.0 / angularResolutionDeg) - 1);

        java.util.List<RayHit> rawHits = new java.util.ArrayList<>(2048);
        int raysFired = 0;
        int missCount = 0;

        // North pole (+90).
        raysFired++;
        RayHit polePos = marchRay(world, names, chunkCache, unloadedSeen,
                eye.x, eye.y, eye.z, 0.0, 1.0, 0.0,
                radius, 90.0, 0.0);
        if (polePos != null) rawHits.add(polePos);
        else missCount++;

        // Interior elevation bands. Skip the poles (handled above + below).
        for (int eli = 1; eli <= elInteriorSteps; eli++) {
            double elevation = 90.0 - eli * (180.0 / (elInteriorSteps + 1));
            double elRad = Math.toRadians(elevation);
            double cosEl = Math.cos(elRad);
            double sinEl = Math.sin(elRad);
            for (int azi = 0; azi < azSteps; azi++) {
                double azimuth = azi * (360.0 / azSteps);
                double azRad = Math.toRadians(azimuth);
                // Azimuth=0 looks along -z (north). +x = east. Matches SurroundingsTool.
                double sinAz = Math.sin(azRad);
                double cosAz = Math.cos(azRad);
                double dx = -sinAz * cosEl;
                double dy = sinEl;
                double dz = -cosAz * cosEl;

                raysFired++;
                RayHit h = marchRay(world, names, chunkCache, unloadedSeen,
                        eye.x, eye.y, eye.z, dx, dy, dz,
                        radius, elevation, azimuth);
                if (h != null) rawHits.add(h);
                else missCount++;
            }
        }

        // South pole (-90).
        raysFired++;
        RayHit poleNeg = marchRay(world, names, chunkCache, unloadedSeen,
                eye.x, eye.y, eye.z, 0.0, -1.0, 0.0,
                radius, -90.0, 0.0);
        if (poleNeg != null) rawHits.add(poleNeg);
        else missCount++;

        // Dedupe pass — collapse all rays hitting the same (x,y,z) voxel into one Voxel
        // entry carrying rayCount (angular size signal), nearest distance, and the mean
        // direction of the rays that hit it. This is where the payload savings live: dense
        // scenes (a wall close to the player) might fire 50 rays into the same voxel and
        // collapse to one Voxel{rayCount=50}.
        Map<Long, VoxelAccumulator> byPos = new HashMap<>(Math.max(64, rawHits.size() / 2));
        for (RayHit h : rawHits) {
            long key = packVoxelKey(h.hitX, h.hitY, h.hitZ);
            VoxelAccumulator acc = byPos.get(key);
            if (acc == null) {
                acc = new VoxelAccumulator(h.hitX, h.hitY, h.hitZ, h.blockId, h.blockName);
                byPos.put(key, acc);
            }
            acc.add(h.azimuthDeg, h.elevationDeg, h.distance);
        }

        // Histogram = count of UNIQUE voxels per block name (not raw rays).
        Map<String, Integer> histogram = new HashMap<>(32);
        java.util.List<Voxel> voxels = new java.util.ArrayList<>(byPos.size());
        for (VoxelAccumulator acc : byPos.values()) {
            voxels.add(acc.toVoxel());
            histogram.merge(acc.blockName, 1, Integer::sum);
        }
        Map<String, Integer> sortedHistogram = new LinkedHashMap<>();
        histogram.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .forEach(e -> sortedHistogram.put(e.getKey(), e.getValue()));

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        return new Scan(radius, angularResolutionDeg, raysFired, rawHits.size(), missCount,
                unloadedSeen.size(), voxels.size(), elapsedMs, voxels, sortedHistogram);
    }

    /**
     * Pack a world-coord voxel into a single long key for the dedupe map. Hytale Y is
     * bounded [0, 255] so we use 8 bits there; X and Z get 28 bits each, signed, which
     * covers the +/-128M block range — more than enough for any practical lidar bbox.
     */
    private static long packVoxelKey(int x, int y, int z) {
        // Offset X/Z by half the 28-bit signed range so packed value fits in 0..2^28-1.
        long lx = (long) ((x + (1 << 27)) & ((1 << 28) - 1));
        long ly = (long) (y & 0xFF);
        long lz = (long) ((z + (1 << 27)) & ((1 << 28) - 1));
        return (lx << 36) | (lz << 8) | ly;
    }

    /** Mutable accumulator used during dedupe — converts to immutable {@link Voxel} at end. */
    private static final class VoxelAccumulator {
        final int x, y, z;
        final int blockId;
        @Nonnull final String blockName;
        double minDistance = Double.MAX_VALUE;
        int rayCount = 0;
        // Sum of unit vectors so we can mean-direction at the end without azimuth wrap bugs.
        double sumDx = 0, sumDy = 0, sumDz = 0;

        VoxelAccumulator(int x, int y, int z, int blockId, @Nonnull String blockName) {
            this.x = x; this.y = y; this.z = z;
            this.blockId = blockId; this.blockName = blockName;
        }

        void add(double azDeg, double elDeg, double distance) {
            rayCount++;
            if (distance < minDistance) minDistance = distance;
            double azRad = Math.toRadians(azDeg);
            double elRad = Math.toRadians(elDeg);
            double cosEl = Math.cos(elRad);
            sumDx += -Math.sin(azRad) * cosEl;
            sumDy += Math.sin(elRad);
            sumDz += -Math.cos(azRad) * cosEl;
        }

        @Nonnull
        Voxel toVoxel() {
            // Convert the summed direction vector back to azimuth/elevation.
            double el = Math.toDegrees(Math.asin(Math.max(-1.0, Math.min(1.0,
                    sumDy / Math.sqrt(sumDx * sumDx + sumDy * sumDy + sumDz * sumDz)))));
            // atan2(-dx, -dz) gives the azimuth back. Normalize to [0, 360).
            double az = Math.toDegrees(Math.atan2(-sumDx, -sumDz));
            if (az < 0) az += 360.0;
            return new Voxel(x, y, z, blockId, blockName, minDistance, rayCount, az, el);
        }
    }

    @Nullable
    private static RayHit marchRay(@Nonnull World world,
                                @Nonnull BlockNameRegistry names,
                                @Nonnull Map<Long, WorldChunk> chunkCache,
                                @Nonnull Set<Long> unloadedSeen,
                                double ox, double oy, double oz,
                                double dx, double dy, double dz,
                                int maxDistance,
                                double elevationDeg, double azimuthDeg) {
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
            if (bx == lastBx && by == lastBy && bz == lastBz) continue;
            lastBx = bx; lastBy = by; lastBz = bz;

            if (by < WORLD_Y_MIN || by > WORLD_Y_MAX) {
                return new RayHit(azimuthDeg, elevationDeg, d, bx, by, bz, BlockType.EMPTY_ID, "world_edge");
            }
            long chunkKey = ChunkUtil.indexChunkFromBlock(bx, bz);
            WorldChunk chunk = chunkCache.get(chunkKey);
            if (chunk == null) {
                if (unloadedSeen.contains(chunkKey)) return null;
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
                LOG.log(Level.FINE, "[sphere-lidar] getBlock threw at (" + bx + "," + by + "," + bz + ")", t);
                return null;
            }
            if (blockId != BlockType.EMPTY_ID) {
                return new RayHit(azimuthDeg, elevationDeg, d, bx, by, bz, blockId, names.name(blockId));
            }
            // Block-entity overlay (candle / torch / sign placed on top of air).
            try {
                if (chunk.getBlockComponentEntity(lx, by, lz) != null) {
                    return new RayHit(azimuthDeg, elevationDeg, d, bx, by, bz, BlockType.EMPTY_ID, "BlockEntity");
                }
            } catch (Throwable ignored) {
                // continue
            }
        }
        return null;
    }
}
