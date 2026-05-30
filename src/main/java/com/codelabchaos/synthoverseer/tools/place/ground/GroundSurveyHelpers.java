package com.codelabchaos.synthoverseer.tools.place.ground;

import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;

import javax.annotation.Nonnull;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ground-finding survey over a prefab footprint. Walks every column inside the bbox
 * top-down from {@link #SCAN_START_Y}, records the topmost non-air block per column, and
 * produces a {@link TerrainProfile} so the placement layer can decide where (and whether)
 * to drop the prefab.
 *
 * <h2>What the profile answers</h2>
 *
 * <ul>
 *   <li>"Where's the ground at this footprint?" — {@code minY / maxY / medianY / modalY}.</li>
 *   <li>"Is this a flat spot or a slope?" — {@code span = max - min}, plus four explicit
 *       corner samples so the LLM can describe the slope direction in chat.</li>
 *   <li>"What's the surface like — grass, stone, water, trees?" — {@code topBlockHistogram}
 *       (Hytale ids → column count) covers obstructions (trees in the footprint) and
 *       biome/material context.</li>
 *   <li>"Did we miss any columns?" — {@code columnsUnloaded} counts chunks we couldn't read.
 *       The caller decides whether to force-load or proceed partial.</li>
 * </ul>
 *
 * <h2>Threading + cost</h2>
 *
 * Must run on the world thread (uses {@code World.getChunkIfLoaded} and
 * {@code WorldChunk.getBlock}). For a 7×7 footprint (Hytale building cap) that's 49 columns
 * × up to 181 reads each = ~9k reads, well under one tick. Larger village-scale footprints
 * (a 50×50 bbox = 2500 columns) finish in under 100ms in practice.
 */
public final class GroundSurveyHelpers {

    private static final Logger LOG = Logger.getLogger(GroundSurveyHelpers.class.getName());

    /** Hytale world Y bounds — same as {@code TerrainScanner}. */
    public static final int WORLD_Y_MIN = 0;
    public static final int WORLD_Y_MAX = 255;

    /** Top-down scan start. Above 180 is effectively skybox in vanilla terrain. */
    private static final int SCAN_START_Y = 180;

    /** Sentinel for columns inside an unloaded chunk. */
    public static final int UNLOADED = Integer.MIN_VALUE;

    /** Footprint size hard cap (defensive — refuse insanely large surveys). */
    private static final int MAX_FOOTPRINT_CELLS = 16_384; // 128×128

    private GroundSurveyHelpers() {}

    public record CornerSample(int x, int z, int y, @Nonnull String topBlock) {}

    public record TerrainProfile(
            int originX, int originZ,
            int sizeX, int sizeZ,
            int columnsScanned,
            int columnsUnloaded,
            /** Lowest top-block Y in the footprint, ignoring unloaded columns. */
            int minY,
            /** Highest top-block Y in the footprint, ignoring unloaded columns. */
            int maxY,
            /** Median Y across scanned columns. */
            int medianY,
            /** Most common Y (modal). Ties broken by lowest. */
            int modalY,
            /** Mean Y rounded to int. */
            int meanY,
            /** {@code maxY - minY}. 0 = perfectly flat; ≥4 = noticeably uneven. */
            int span,
            /** Variance of Y values (rounded). Surface roughness signal beyond min/max. */
            int yVariance,
            /** Hytale id → count of columns where that id was the top block. Order: descending. */
            @Nonnull Map<String, Integer> topBlockHistogram,
            /** Four explicit footprint corners for slope description. SW, SE, NW, NE order. */
            @Nonnull List<CornerSample> corners,
            long elapsedMs) {

        /** Convenience: true if every column came back with a Y. */
        public boolean isFullyLoaded() {
            return columnsUnloaded == 0;
        }

        /**
         * Suggested {@code slope_strategy} based on the {@code span}. The placement tools
         * use this as the default when the caller doesn't override.
         *
         * <ul>
         *   <li>{@code "flat"} for span ≤ 1 — origin = medianY, place.</li>
         *   <li>{@code "gentle_slope"} for span 2–3 — origin = minY (cut into the hill on the
         *       uphill side; never floats on the downhill).</li>
         *   <li>{@code "steep"} for span ≥ 4 — surface to the caller, refuse-by-default.</li>
         * </ul>
         */
        @Nonnull
        public String suggestedStrategy() {
            if (span <= 1) return "flat";
            if (span <= 3) return "gentle_slope";
            return "steep";
        }
    }

    /**
     * Run the per-column survey. Caller must already be on the world thread.
     *
     * @param world  world to read from
     * @param originX  SW corner X of the footprint
     * @param originZ  SW corner Z of the footprint
     * @param sizeX  footprint length along +X (must be ≥ 1)
     * @param sizeZ  footprint length along +Z (must be ≥ 1)
     * @param blockNames  resolver for the histogram + corner sample labels
     * @return profile, or {@code null} if the footprint is empty / too large
     */
    public static TerrainProfile surveyFootprint(@Nonnull World world,
                                                  int originX, int originZ,
                                                  int sizeX, int sizeZ,
                                                  @Nonnull BlockNameRegistry blockNames) {
        if (sizeX <= 0 || sizeZ <= 0) return null;
        long cells = (long) sizeX * sizeZ;
        if (cells > MAX_FOOTPRINT_CELLS) {
            LOG.warning("[ground-survey] footprint " + sizeX + "×" + sizeZ
                    + " exceeds cap " + MAX_FOOTPRINT_CELLS + " — refusing");
            return null;
        }
        long t0 = System.nanoTime();

        int total = sizeX * sizeZ;
        int[] ys = new int[total];           // sentinel UNLOADED for missed columns
        int[] topIds = new int[total];
        int unloaded = 0;
        Map<String, Integer> hist = new HashMap<>(8);

        for (int dx = 0; dx < sizeX; dx++) {
            int wx = originX + dx;
            int lx = wx & 31;
            for (int dz = 0; dz < sizeZ; dz++) {
                int wz = originZ + dz;
                int lz = wz & 31;
                int idx = dx * sizeZ + dz;

                long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
                if (chunk == null) {
                    ys[idx] = UNLOADED;
                    topIds[idx] = BlockType.EMPTY_ID;
                    unloaded++;
                    continue;
                }
                int foundY = WORLD_Y_MIN - 1;
                int foundId = BlockType.EMPTY_ID;
                for (int y = SCAN_START_Y; y >= WORLD_Y_MIN; y--) {
                    int id;
                    try {
                        id = chunk.getBlock(lx, y, lz);
                    } catch (Throwable t) {
                        LOG.log(Level.FINE, "[ground-survey] getBlock threw at ("
                                + wx + "," + y + "," + wz + ")", t);
                        continue;
                    }
                    if (id != BlockType.EMPTY_ID) {
                        foundY = y;
                        foundId = id;
                        break;
                    }
                }
                if (foundY >= WORLD_Y_MIN) {
                    ys[idx] = foundY;
                    topIds[idx] = foundId;
                    String name = blockNames.name(foundId);
                    hist.merge(name, 1, Integer::sum);
                } else {
                    // Column was entirely air (very unusual outside void) — treat as no signal.
                    ys[idx] = UNLOADED;
                    topIds[idx] = BlockType.EMPTY_ID;
                    unloaded++;
                }
            }
        }

        int scanned = total - unloaded;
        if (scanned == 0) {
            // Whole footprint unloaded — return a degenerate profile so the caller can
            // surface "force-load chunks or move" rather than crash.
            return new TerrainProfile(originX, originZ, sizeX, sizeZ,
                    0, unloaded,
                    WORLD_Y_MIN, WORLD_Y_MIN, WORLD_Y_MIN, WORLD_Y_MIN, WORLD_Y_MIN,
                    0, 0,
                    Map.of(),
                    cornerSamples(originX, originZ, sizeX, sizeZ, ys, topIds, blockNames),
                    (System.nanoTime() - t0) / 1_000_000L);
        }

        // Extract just the loaded Ys into a compact array for stats.
        int[] loaded = new int[scanned];
        int li = 0;
        long sum = 0;
        int mn = Integer.MAX_VALUE;
        int mx = Integer.MIN_VALUE;
        Map<Integer, Integer> yCounts = new HashMap<>(scanned);
        for (int y : ys) {
            if (y == UNLOADED) continue;
            loaded[li++] = y;
            sum += y;
            if (y < mn) mn = y;
            if (y > mx) mx = y;
            yCounts.merge(y, 1, Integer::sum);
        }
        Arrays.sort(loaded);
        int median = loaded[loaded.length / 2];
        int mean = (int) Math.round((double) sum / scanned);

        // Modal Y — pick the highest-count, break ties on the lowest Y (preferring "ground"
        // over a peak that happens to also have N counts).
        int modal = mn;
        int modalCount = -1;
        for (Map.Entry<Integer, Integer> e : yCounts.entrySet()) {
            int y = e.getKey();
            int c = e.getValue();
            if (c > modalCount || (c == modalCount && y < modal)) {
                modal = y;
                modalCount = c;
            }
        }

        // Variance — rough surface-roughness signal beyond span. Cheap to compute since we
        // already have sum.
        long sqSum = 0;
        for (int y : loaded) {
            long d = y - mean;
            sqSum += d * d;
        }
        int variance = (int) Math.round((double) sqSum / scanned);

        // Sort the histogram by descending count for a stable LLM-facing emit order.
        Map<String, Integer> sortedHist = new LinkedHashMap<>();
        hist.entrySet().stream()
                .sorted((a, b) -> Integer.compare(b.getValue(), a.getValue()))
                .forEach(e -> sortedHist.put(e.getKey(), e.getValue()));

        return new TerrainProfile(originX, originZ, sizeX, sizeZ,
                scanned, unloaded,
                mn, mx, median, modal, mean,
                mx - mn, variance,
                sortedHist,
                cornerSamples(originX, originZ, sizeX, sizeZ, ys, topIds, blockNames),
                (System.nanoTime() - t0) / 1_000_000L);
    }

    /** Build the SW / SE / NW / NE corner sample list from the populated grid. */
    @Nonnull
    private static List<CornerSample> cornerSamples(int originX, int originZ,
                                                     int sizeX, int sizeZ,
                                                     @Nonnull int[] ys,
                                                     @Nonnull int[] topIds,
                                                     @Nonnull BlockNameRegistry names) {
        int swIdx = 0;                                    // (0, 0)
        int seIdx = 0 * sizeZ + (sizeZ - 1);              // (0, sizeZ-1)
        int nwIdx = (sizeX - 1) * sizeZ + 0;              // (sizeX-1, 0)
        int neIdx = (sizeX - 1) * sizeZ + (sizeZ - 1);    // (sizeX-1, sizeZ-1)

        return List.of(
                cornerOf(originX, originZ, ys[swIdx], topIds[swIdx], names),
                cornerOf(originX, originZ + (sizeZ - 1), ys[seIdx], topIds[seIdx], names),
                cornerOf(originX + (sizeX - 1), originZ, ys[nwIdx], topIds[nwIdx], names),
                cornerOf(originX + (sizeX - 1), originZ + (sizeZ - 1), ys[neIdx], topIds[neIdx], names));
    }

    @Nonnull
    private static CornerSample cornerOf(int x, int z, int y, int blockId, @Nonnull BlockNameRegistry names) {
        return new CornerSample(x, z, y == UNLOADED ? UNLOADED : y, names.name(blockId));
    }
}
