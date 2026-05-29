package com.codelabchaos.synthoverseer.tools.scan;

import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.server.core.universe.world.World;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Compiler-internal terrain adapter for the Epic D village layer (Story 4.13). Wraps the
 * M5.1 {@link TerrainScanner} but emits a different output shape than the LLM-facing
 * {@code scan_terrain} tool: a per-cell view of buildable ground grouped by compass sector,
 * suited to the plot grid (Story 4.14) and path router (Story 4.15).
 *
 * <h2>Why a separate type from {@link TerrainFeatures.Features}</h2>
 *
 * <ul>
 *   <li>{@code TerrainFeatures.Features} is optimised for LLM consumption — sector summaries,
 *       greedy rectangular patches, compact JSON envelope. The compiler doesn't want patches;
 *       it wants every individual cell it can place a building footprint on.</li>
 *   <li>The plot grid algorithm (4.14) needs to know which {@code (worldX, worldZ)} cells are
 *       buildable so it can grid-divide them into named cells the LLM places buildings into.
 *       Pre-computed rectangular patches would over-constrain the layout.</li>
 *   <li>The path router (4.15) needs the same cell-level grid so its routing graph is full
 *       resolution.</li>
 * </ul>
 *
 * Both shapes are useful — they share the underlying {@link TerrainScanner.RawScan} but
 * fan out into different consumer-tier views. No duplication of work: this scanner runs
 * once and exposes the data the compiler needs.
 *
 * <h2>What it produces</h2>
 *
 * <pre>{@code
 * BuildableArea {
 *   anchor: [x, y, z],
 *   radius: 30,
 *   cellsBySector: { "N": [BuildableCell, ...], "NE": [...], ... },   // 8 sector keys
 *   totalBuildableCells: 1240,
 *   unloadedColumns: 0,
 *   scanElapsedMs: 47
 * }
 *
 * BuildableCell {
 *   worldX, worldZ, topY,             // exact coords
 *   sector: "NE",                     // which compass sector
 *   material: "Soil_Grass"            // top block id (the dominant material at this cell)
 * }
 * }</pre>
 *
 * Only {@link TerrainFeatures.Material#SOIL} and {@link TerrainFeatures.Material#ROCK}
 * cells are included as buildable. Fluid/structure/foliage/snow are excluded outright;
 * the plot grid handles "near water" via its own avoidance check, not by including marginal
 * cells here.
 *
 * <h2>Threading</h2>
 *
 * {@link #preScan} hops to the world thread internally for the {@link TerrainScanner#scan}
 * call (which reads chunks). The pure-extraction half ({@link #extract}) is safe to call
 * from any thread once the raw scan is in hand — useful for tests.
 */
public final class VillageTerrainPreScanner {

    private VillageTerrainPreScanner() {}

    public record BuildableCell(int worldX, int worldZ, int topY,
                                @Nonnull String sector, @Nonnull String material) {}

    public record BuildableArea(@Nonnull int[] anchor, int radius,
                                @Nonnull Map<String, List<BuildableCell>> cellsBySector,
                                int totalBuildableCells,
                                int unloadedColumns,
                                long scanElapsedMs) {

        /** Convenience: flat iteration over every buildable cell in sector order N..NW. */
        @Nonnull
        public List<BuildableCell> allCells() {
            List<BuildableCell> all = new ArrayList<>(totalBuildableCells);
            for (List<BuildableCell> bucket : cellsBySector.values()) all.addAll(bucket);
            return all;
        }

        public int cellsIn(@Nonnull String sectorName) {
            List<BuildableCell> bucket = cellsBySector.get(sectorName);
            return bucket == null ? 0 : bucket.size();
        }
    }

    /**
     * World-thread entry point. Runs the M5.1 scanner then extracts the per-cell buildable
     * view. Same Y-range and unloaded-chunk handling as {@code scan_terrain}; same
     * {@link BlockNameRegistry} for id → name resolution.
     */
    @Nonnull
    public static BuildableArea preScan(@Nonnull World world, int anchorX, int anchorY, int anchorZ,
                                        int radius, @Nonnull BlockNameRegistry names) {
        TerrainScanner.RawScan raw = TerrainScanner.scan(world, anchorX, anchorY, anchorZ, radius);
        return extract(raw, names::name);
    }

    /**
     * Pure extraction. Takes a raw scan + name lookup; classifies each top cell; groups
     * buildable cells by sector. Doesn't touch the SDK — testable cold from a fixture
     * {@link TerrainScanner.RawScan}.
     */
    @Nonnull
    public static BuildableArea extract(@Nonnull TerrainScanner.RawScan raw,
                                        @Nonnull TerrainFeatures.BlockNameLookup nameLookup) {
        int radius = raw.radius();
        int size = raw.gridSize();
        Map<String, List<BuildableCell>> bySector = new LinkedHashMap<>();
        for (String s : TerrainFeatures.SECTOR_NAMES) bySector.put(s, new ArrayList<>());

        int total = 0;
        for (int dx = 0; dx < size; dx++) {
            for (int dz = 0; dz < size; dz++) {
                int idx = dx * size + dz;
                int topY = raw.topY()[idx];
                if (topY == TerrainScanner.UNLOADED) continue;
                int blockId = raw.topBlockId()[idx];
                String name = nameLookup.nameOf(blockId);
                TerrainFeatures.Material mat = TerrainFeatures.classify(blockId, name);
                if (mat != TerrainFeatures.Material.SOIL && mat != TerrainFeatures.Material.ROCK) {
                    continue;
                }
                String sector = TerrainFeatures.sectorFor(dx - radius, dz - radius);
                int worldX = raw.centerX() - radius + dx;
                int worldZ = raw.centerZ() - radius + dz;
                bySector.get(sector).add(new BuildableCell(worldX, worldZ, topY, sector, name));
                total++;
            }
        }

        // Wrap each bucket so callers can't mutate the catalog.
        Map<String, List<BuildableCell>> immutable = new LinkedHashMap<>();
        for (Map.Entry<String, List<BuildableCell>> e : bySector.entrySet()) {
            immutable.put(e.getKey(), List.copyOf(e.getValue()));
        }
        int[] anchor = { raw.centerX(), raw.centerY(), raw.centerZ() };
        return new BuildableArea(anchor, radius,
                java.util.Collections.unmodifiableMap(immutable),
                total, raw.unloadedColumns(), raw.elapsedMs());
    }
}
