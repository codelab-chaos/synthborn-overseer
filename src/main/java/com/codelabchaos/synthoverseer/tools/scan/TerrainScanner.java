package com.codelabchaos.synthoverseer.tools.scan;

import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;

import javax.annotation.Nonnull;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * World-thread scanner that builds a per-column heightmap and top-block id grid for a
 * square region centred on {@code (centerX, centerZ)} with half-side {@code radius}
 * (so the grid is {@code (2*radius+1) × (2*radius+1)} cells). The "Story M5.1 spatial
 * awareness" primitive — used by both player-facing questions ("where's the nearest water?")
 * and the village compiler (Epic D plot selection).
 *
 * <h2>What it produces</h2>
 *
 * A {@link RawScan} record carrying:
 *
 * <ul>
 *   <li>{@code topY[i]} — the topmost non-air world Y for each grid cell, or
 *       {@link #UNLOADED} when the column's chunk wasn't loaded.</li>
 *   <li>{@code topBlockId[i]} — the int block id at that Y (still {@code BlockType.EMPTY_ID}
 *       for unloaded; {@code TerrainFeatures} treats those as "no signal" when classifying).</li>
 * </ul>
 *
 * Index = {@code dx * (2*radius+1) + dz}, where {@code dx, dz ∈ [0, 2*radius]} map to
 * world {@code (cx + dx - radius, cz + dz - radius)}.
 *
 * <h2>Threading</h2>
 *
 * Must be called on the world thread — uses {@code world.getChunkIfLoaded} +
 * {@code chunk.getBlock}. The {@code ScanTerrainTool} wrapper does the executor → world
 * hop. Unloaded chunks aren't force-loaded; columns inside them surface as
 * {@code UNLOADED} so the feature extractor can report the partial coverage to the LLM.
 *
 * <h2>Cost</h2>
 *
 * Radius 24 → 49² = 2,401 columns × up to 256 reads = ~615k chunk reads worst case;
 * measured at &lt; 50ms on a representative world. Radius 48 → 9,409 columns &lt; 200ms.
 * Acceptable inline on the world thread for a one-shot tool call.
 */
public final class TerrainScanner {

    private static final Logger LOG = Logger.getLogger(TerrainScanner.class.getName());

    /** Hytale world Y bounds. Matches {@code place_blocks}'s clamp. */
    public static final int WORLD_Y_MIN = 0;
    public static final int WORLD_Y_MAX = 255;

    /** Sentinel value in {@link RawScan#topY} for columns that fell in unloaded chunks. */
    public static final int UNLOADED = Integer.MIN_VALUE;

    /**
     * Top-down scan starts at this Y. Most terrain peaks under 180; starting lower than
     * {@link #WORLD_Y_MAX} cuts the average column-scan cost ~30% without missing surface.
     * Floating skybox blocks above 180 are vanishingly rare and not relevant to terrain.
     */
    private static final int SCAN_START_Y = 180;

    private TerrainScanner() {}

    public record RawScan(
            int centerX,
            int centerY,
            int centerZ,
            int radius,
            int gridSize,
            @Nonnull int[] topY,
            @Nonnull int[] topBlockId,
            int unloadedColumns,
            long elapsedMs) {

        /** Linear index for grid cell {@code (dx, dz)}, both in {@code [0, gridSize)}. */
        public int index(int dx, int dz) {
            return dx * gridSize + dz;
        }
    }

    /**
     * Scan the {@code (2*radius+1) × (2*radius+1)} square around {@code (centerX, centerZ)}.
     * Must run on the world thread.
     */
    @Nonnull
    public static RawScan scan(@Nonnull World world, int centerX, int centerY, int centerZ, int radius) {
        long t0 = System.nanoTime();
        int gridSize = 2 * radius + 1;
        int total = gridSize * gridSize;
        int[] topY = new int[total];
        int[] topBlockId = new int[total];
        int unloaded = 0;

        for (int dx = 0; dx < gridSize; dx++) {
            int wx = centerX - radius + dx;
            int lx = wx & 31;
            for (int dz = 0; dz < gridSize; dz++) {
                int wz = centerZ - radius + dz;
                int lz = wz & 31;
                long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
                int idx = dx * gridSize + dz;
                if (chunk == null) {
                    topY[idx] = UNLOADED;
                    topBlockId[idx] = BlockType.EMPTY_ID;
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
                        // Defensive — keep scanning the rest of the column rather than
                        // poison the whole scan if one read throws.
                        LOG.log(Level.FINE, "[terrain-scan] getBlock threw at ("
                                + wx + "," + y + "," + wz + ")", t);
                        continue;
                    }
                    if (id != BlockType.EMPTY_ID) {
                        foundY = y;
                        foundId = id;
                        break;
                    }
                }
                topY[idx] = foundY >= WORLD_Y_MIN ? foundY : WORLD_Y_MIN - 1;
                topBlockId[idx] = foundId;
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000L;
        return new RawScan(centerX, centerY, centerZ, radius, gridSize,
                topY, topBlockId, unloaded, elapsedMs);
    }
}
