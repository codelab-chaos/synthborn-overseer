package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures;
import com.codelabchaos.synthoverseer.tools.scan.TerrainScanner;
import com.codelabchaos.synthoverseer.tools.scan.VillageTerrainPreScanner;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link PlotGrid}'s contract: grid construction over a uniform buildable area gives
 * a centred grid with stable sector assignment; non-buildable plots are dropped; spacing +
 * edge queries return the expected subsets.
 */
class PlotGridTest {

    /** Stub for the scan-side BlockNameLookup; only needs to map a single id. */
    private static final class NameMap implements TerrainFeatures.BlockNameLookup {
        final Map<Integer, String> names = new HashMap<>();

        @Override
        public String nameOf(int blockId) {
            return names.getOrDefault(blockId, "block_" + blockId);
        }
    }

    /** Build a uniform-grass buildable area centred on (ax, ay, az) with given radius. */
    private static VillageTerrainPreScanner.BuildableArea uniformGrass(int ax, int ay, int az,
                                                                       int radius) {
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        for (int i = 0; i < size * size; i++) { tops[i] = ay; ids[i] = 10; }
        TerrainScanner.RawScan raw = new TerrainScanner.RawScan(ax, ay, az, radius, size,
                tops, ids, 0, 5L);
        NameMap names = new NameMap();
        names.names.put(10, "Soil_Grass");
        return VillageTerrainPreScanner.extract(raw, names);
    }

    @Test
    void uniformAreaProducesGridWithCentralCell() {
        // radius 16, cell size 8 → gridSize = floor(32/8) = 4, made odd → 3 → 3×3 = 9 cells.
        VillageTerrainPreScanner.BuildableArea area = uniformGrass(0, 64, 0, 16);
        PlotGrid grid = PlotGrid.from(area);
        assertEquals(9, grid.cells().size(), "3×3 grid expected for radius 16 / cellSize 8");
        assertNotNull(grid.centralCell(),
                "centre plot at anchor (0,0) should be buildable on uniform grass");
        assertEquals(0, grid.centralCell().gridX());
        assertEquals(0, grid.centralCell().gridZ());
        assertEquals(0, grid.centralCell().worldCenterX());
        assertEquals(0, grid.centralCell().worldCenterZ());
    }

    @Test
    void centralCellTaggedWithCentralSector() {
        PlotGrid grid = PlotGrid.from(uniformGrass(0, 64, 0, 16));
        assertEquals(PlotGrid.CENTRAL_SECTOR_NAME, grid.centralCell().sector(),
                "centre cell should be tagged 'central' so the resolver can find it");
    }

    @Test
    void nonCentreCellsTaggedByCompassOctant() {
        PlotGrid grid = PlotGrid.from(uniformGrass(0, 64, 0, 16));
        // For a 3×3 grid, the 8 non-centre cells should land in the 8 compass sectors.
        Set<String> seen = new HashSet<>();
        for (PlotGrid.PlotCell c : grid.cells()) {
            if (!c.sector().equals(PlotGrid.CENTRAL_SECTOR_NAME)) seen.add(c.sector());
        }
        assertEquals(8, seen.size(),
                "non-centre cells should populate all 8 compass sectors; got " + seen);
        assertTrue(seen.contains("N"));
        assertTrue(seen.contains("S"));
        assertTrue(seen.contains("E"));
        assertTrue(seen.contains("W"));
    }

    @Test
    void edgeCellsAreMaxManhattanDistance() {
        PlotGrid grid = PlotGrid.from(uniformGrass(0, 64, 0, 16));
        // 3×3 grid → max |dx|+|dz| = 2 → 4 corners are at distance 2.
        List<PlotGrid.PlotCell> edges = grid.edgeCells(Set.of());
        assertEquals(4, edges.size(), "4 corners at max Manhattan distance 2; got " + edges.size());
        for (PlotGrid.PlotCell c : edges) {
            assertEquals(2, Math.abs(c.gridX()) + Math.abs(c.gridZ()));
        }
    }

    @Test
    void availableAfterSpacingExcludesClaimedAndNeighbours() {
        PlotGrid grid = PlotGrid.from(uniformGrass(0, 64, 0, 16));
        PlotGrid.PlotCell central = grid.centralCell();
        Set<PlotGrid.PlotCell> claimed = new HashSet<>();
        claimed.add(central);

        // minSpacingPlots = 1 → claimed cell excluded but adjacent cells allowed (distance 0 < 1
        // → excluded; distance 1 < 1 → false). Actually d < spacing excludes, so spacing 1 → only
        // the claimed cell itself excluded.
        List<PlotGrid.PlotCell> avail1 = grid.availableAfterSpacing(claimed, 1);
        assertEquals(grid.cells().size() - 1, avail1.size(),
                "spacing 1 excludes only the claimed cell");

        // minSpacingPlots = 2 → cells within distance 1 of central are also excluded → 4 axial neighbours.
        List<PlotGrid.PlotCell> avail2 = grid.availableAfterSpacing(claimed, 2);
        // 9 total - 1 claimed - 4 axial neighbours = 4 remaining (the corners).
        assertEquals(4, avail2.size(),
                "spacing 2 excludes claimed + 4 axial neighbours; got " + avail2.size());
    }

    @Test
    void emptyClaimedReturnsAllCellsForSpacingQuery() {
        PlotGrid grid = PlotGrid.from(uniformGrass(0, 64, 0, 16));
        List<PlotGrid.PlotCell> avail = grid.availableAfterSpacing(Set.of(), 5);
        assertEquals(grid.cells().size(), avail.size(),
                "empty claimed set → spacing constraint is vacuous; all cells available");
    }

    @Test
    void worldCoordsAlignWithAnchorPlusGridOffset() {
        VillageTerrainPreScanner.BuildableArea area = uniformGrass(100, 64, -50, 16);
        PlotGrid grid = PlotGrid.from(area);
        PlotGrid.PlotCell central = grid.centralCell();
        // anchor is (100, 64, -50); centre grid cell (0,0) → centre at exactly the anchor.
        assertEquals(100, central.worldCenterX());
        assertEquals(-50, central.worldCenterZ());
    }

    @Test
    void cellsInSectorRespectsBucketing() {
        PlotGrid grid = PlotGrid.from(uniformGrass(0, 64, 0, 16));
        List<PlotGrid.PlotCell> nCells = grid.cellsInSector("N");
        assertFalse(nCells.isEmpty(), "N sector should have at least one cell on uniform grass");
        for (PlotGrid.PlotCell c : nCells) {
            assertEquals("N", c.sector());
            // N sector means dz negative (north = -Z in our convention).
            assertTrue(c.gridZ() < 0, "N sector cells should have negative gridZ; got " + c.gridZ());
        }
    }
}
