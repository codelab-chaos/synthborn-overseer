package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures;
import com.codelabchaos.synthoverseer.tools.scan.VillageTerrainPreScanner;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Divides a {@link VillageTerrainPreScanner.BuildableArea} into fixed-size rectangular
 * "plot cells" the {@link VillagePlanCompiler} addresses by name and sector. The LLM
 * places buildings into named cells via the {@code near} field; the grid is the lookup
 * layer between the LLM's abstract intent ("NE", "edge", "near main_house") and concrete
 * world coords.
 *
 * <h2>Why a fixed-size grid (and not adaptive plots)</h2>
 *
 * Greedy variable-size plotting depends on knowing prefab footprints up front. We don't —
 * the LLM picks prefabs in the same authoring pass that picks roles, and the compiler is
 * downstream. A fixed cell size (default 8×8) sized for typical M4 buildings (5×4 footprint
 * + 2-3 spacing buffer) keeps the grid construction independent of the prefab catalog and
 * makes resolution algorithms deterministic.
 *
 * <p>Trade-off: a 7×7 building (max BuildingSpec v1 footprint) just barely fits an 8×8
 * plot; tomorrow's 9×6 prefab won't. v2 can take {@code cellSizeX, cellSizeZ} from the
 * largest expected footprint after a catalog query.
 *
 * <h2>Plot eligibility</h2>
 *
 * A plot cell is "buildable" if at least {@link #MIN_BUILDABILITY_RATIO} of its
 * {@code cellSize × cellSize} positions appear in the {@link VillageTerrainPreScanner.BuildableArea}
 * (i.e. were classified SOIL or ROCK by the pre-scanner). Cells below threshold are
 * dropped — the compiler never sees them.
 *
 * <h2>Sector assignment</h2>
 *
 * Each plot cell's sector is derived from the offset of its centre relative to the village
 * anchor, via {@link TerrainFeatures#sectorFor}. The centre cell of the grid is included in
 * the {@link #CENTRAL_SECTOR_NAME} virtual sector so the compiler's "central" resolver has
 * a stable target even when the geometric centre cell would otherwise tie-break into N.
 */
public final class PlotGrid {

    /** Default plot cell side in blocks. Sized for typical M4 buildings + spacing. */
    public static final int DEFAULT_CELL_SIZE = 8;

    /** Buildability ratio below which a plot cell is rejected. 60% keeps marginal patches. */
    public static final double MIN_BUILDABILITY_RATIO = 0.60;

    /** Virtual sector name for the cell containing the village anchor. */
    public static final String CENTRAL_SECTOR_NAME = "central";

    public record PlotCell(
            int gridX,
            int gridZ,
            int worldCenterX,
            int worldCenterY,
            int worldCenterZ,
            int cellSize,
            @Nonnull String sector,
            int buildableCellCount,
            double buildabilityRatio) {

        /** Half-side of the plot in blocks; for footprint-fit checks. */
        public int halfSide() {
            return cellSize / 2;
        }

        /** Manhattan distance to another plot in grid units. */
        public int gridDistance(@Nonnull PlotCell other) {
            return Math.abs(gridX - other.gridX) + Math.abs(gridZ - other.gridZ);
        }
    }

    private final int cellSize;
    private final int[] anchor;
    private final int radius;
    private final List<PlotCell> cells;
    private final Map<String, List<PlotCell>> cellsBySector;
    @Nullable
    private final PlotCell centralCell;

    private PlotGrid(int cellSize, @Nonnull int[] anchor, int radius,
                     @Nonnull List<PlotCell> cells,
                     @Nonnull Map<String, List<PlotCell>> cellsBySector,
                     @Nullable PlotCell centralCell) {
        this.cellSize = cellSize;
        this.anchor = anchor;
        this.radius = radius;
        this.cells = List.copyOf(cells);
        this.cellsBySector = Map.copyOf(cellsBySector);
        this.centralCell = centralCell;
    }

    @Nonnull
    public static PlotGrid from(@Nonnull VillageTerrainPreScanner.BuildableArea area) {
        return from(area, DEFAULT_CELL_SIZE);
    }

    @Nonnull
    public static PlotGrid from(@Nonnull VillageTerrainPreScanner.BuildableArea area, int cellSize) {
        if (cellSize < 2) {
            throw new IllegalArgumentException("cellSize must be >= 2, got " + cellSize);
        }
        int radius = area.radius();
        int anchorX = area.anchor()[0];
        int anchorZ = area.anchor()[2];

        // Index buildable cells by world (x, z) so we can probe whether a plot is buildable.
        Map<Long, VillageTerrainPreScanner.BuildableCell> byPos = indexByPos(area);

        // Grid layout: cellsAcross = floor(2*radius / cellSize); we use odd count so there's
        // a centre cell. If 2*radius isn't a multiple of cellSize we lose a fringe band — fine
        // for v1.
        int gridSize = (2 * radius) / cellSize;
        if (gridSize < 1) gridSize = 1;
        // Make sure gridSize is odd so a centre cell exists.
        if (gridSize % 2 == 0) gridSize--;
        if (gridSize < 1) gridSize = 1;
        int gridHalf = gridSize / 2;

        List<PlotCell> all = new ArrayList<>();
        Map<String, List<PlotCell>> bySector = new HashMap<>();
        PlotCell central = null;

        int minBuildable = (int) Math.ceil(cellSize * cellSize * MIN_BUILDABILITY_RATIO);

        for (int gx = -gridHalf; gx <= gridHalf; gx++) {
            for (int gz = -gridHalf; gz <= gridHalf; gz++) {
                int worldCenterX = anchorX + gx * cellSize;
                int worldCenterZ = anchorZ + gz * cellSize;
                // Probe the cellSize × cellSize block centred on (worldCenterX, worldCenterZ).
                int halfSide = cellSize / 2;
                int buildableCount = 0;
                int observed = 0;
                int minTopY = Integer.MAX_VALUE;
                int minX = worldCenterX - halfSide;
                int maxX = worldCenterX + halfSide - 1;
                int minZ = worldCenterZ - halfSide;
                int maxZ = worldCenterZ + halfSide - 1;
                for (int wx = minX; wx <= maxX; wx++) {
                    for (int wz = minZ; wz <= maxZ; wz++) {
                        VillageTerrainPreScanner.BuildableCell bc =
                                byPos.get(packPos(wx, wz));
                        if (bc != null) {
                            buildableCount++;
                            observed++;
                            if (bc.topY() < minTopY) minTopY = bc.topY();
                        }
                    }
                }
                if (buildableCount < minBuildable) continue; // skip non-buildable plot
                // Anchor the plot Y to the LOWEST top-block in its footprint, then +1 so
                // the prefab origin sits one block above the lowest ground. Using min (not
                // average) prevents the prefab from floating over dips on uneven terrain —
                // the prefab's own foundation/walls tuck into small bumps instead.
                int worldCenterY = observed > 0 ? minTopY + 1 : area.anchor()[1];
                double ratio = (double) buildableCount / (cellSize * cellSize);

                // Sector: centre cell tagged "central"; everything else by atan2 octant.
                String sector;
                if (gx == 0 && gz == 0) {
                    sector = CENTRAL_SECTOR_NAME;
                } else {
                    sector = TerrainFeatures.sectorFor(gx, gz);
                }
                PlotCell cell = new PlotCell(gx, gz, worldCenterX, worldCenterY, worldCenterZ,
                        cellSize, sector, buildableCount, ratio);
                all.add(cell);
                bySector.computeIfAbsent(sector, k -> new ArrayList<>()).add(cell);
                if (sector.equals(CENTRAL_SECTOR_NAME)) {
                    central = cell;
                }
            }
        }

        return new PlotGrid(cellSize, area.anchor(), radius, all, bySector, central);
    }

    @Nonnull
    public List<PlotCell> cells() {
        return cells;
    }

    /** Lookup by sector name; empty list when the sector has no plots. */
    @Nonnull
    public List<PlotCell> cellsInSector(@Nonnull String sector) {
        return cellsBySector.getOrDefault(sector, List.of());
    }

    /** The plot cell at the village centre, or null if it didn't pass the buildability check. */
    @Nullable
    public PlotCell centralCell() {
        return centralCell;
    }

    public int cellSize() { return cellSize; }
    public int radius() { return radius; }

    @Nonnull
    public int[] anchor() { return anchor; }

    /**
     * Cells at the maximum grid distance from the centre — the "edge" of the village.
     * Excludes claimed cells. Empty when the grid has no eligible edge plots.
     */
    @Nonnull
    public List<PlotCell> edgeCells(@Nonnull Set<PlotCell> claimed) {
        int maxDist = 0;
        for (PlotCell c : cells) {
            int d = Math.abs(c.gridX()) + Math.abs(c.gridZ());
            if (d > maxDist) maxDist = d;
        }
        if (maxDist == 0) return List.of();
        List<PlotCell> out = new ArrayList<>();
        for (PlotCell c : cells) {
            int d = Math.abs(c.gridX()) + Math.abs(c.gridZ());
            if (d == maxDist && !claimed.contains(c)) out.add(c);
        }
        return out;
    }

    /**
     * Cells not yet claimed AND not within {@code minSpacingPlots} grid units of any claimed
     * cell. The compiler uses this to enforce per-building spacing.
     */
    @Nonnull
    public List<PlotCell> availableAfterSpacing(@Nonnull Set<PlotCell> claimed, int minSpacingPlots) {
        if (claimed.isEmpty()) return new ArrayList<>(cells);
        Set<PlotCell> excluded = new HashSet<>(claimed);
        for (PlotCell c : cells) {
            if (excluded.contains(c)) continue;
            for (PlotCell other : claimed) {
                if (c.gridDistance(other) < minSpacingPlots) {
                    excluded.add(c);
                    break;
                }
            }
        }
        List<PlotCell> out = new ArrayList<>(cells.size());
        for (PlotCell c : cells) {
            if (!excluded.contains(c)) out.add(c);
        }
        return out;
    }

    // ----- helpers ------------------------------------------------------------------------

    @Nonnull
    private static Map<Long, VillageTerrainPreScanner.BuildableCell> indexByPos(
            @Nonnull VillageTerrainPreScanner.BuildableArea area) {
        Map<Long, VillageTerrainPreScanner.BuildableCell> out =
                new HashMap<>(area.totalBuildableCells() * 2);
        for (VillageTerrainPreScanner.BuildableCell c : area.allCells()) {
            out.put(packPos(c.worldX(), c.worldZ()), c);
        }
        return out;
    }

    /** Pack (worldX, worldZ) into a long for fast lookup. 32 bits each — covers any sane radius. */
    static long packPos(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }
}
