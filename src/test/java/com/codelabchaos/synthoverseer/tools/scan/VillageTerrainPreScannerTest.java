package com.codelabchaos.synthoverseer.tools.scan;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link VillageTerrainPreScanner}'s extraction contract: per-cell buildable view
 * grouped by sector, with non-SOIL/non-ROCK materials excluded outright. Tests run against
 * hand-crafted {@link TerrainScanner.RawScan} fixtures — no Hytale runtime needed.
 */
class VillageTerrainPreScannerTest {

    /** Stub lookup so tests don't pull the SDK. */
    private static final class NameMap implements TerrainFeatures.BlockNameLookup {
        final Map<Integer, String> names = new HashMap<>();

        @Override
        public String nameOf(int blockId) {
            return names.getOrDefault(blockId, "block_" + blockId);
        }

        NameMap put(int id, String name) { names.put(id, name); return this; }
    }

    private static TerrainScanner.RawScan uniformGrid(int cx, int cy, int cz, int radius,
                                                      int blockId, int topY) {
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        for (int i = 0; i < size * size; i++) { tops[i] = topY; ids[i] = blockId; }
        return new TerrainScanner.RawScan(cx, cy, cz, radius, size, tops, ids, 0, 5L);
    }

    @Test
    void uniformGrassYieldsBuildableCellsAcrossAllSectors() {
        TerrainScanner.RawScan scan = uniformGrid(0, 64, 0, 5, /*blockId*/ 10, /*topY*/ 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);

        // 11×11 = 121 cells; uniformly buildable. All 8 sectors get cells; the centre cell
        // falls into the N tie-break per TerrainFeatures.sectorFor.
        assertEquals(121, area.totalBuildableCells());
        for (String s : new String[]{ "N", "NE", "E", "SE", "S", "SW", "W", "NW" }) {
            assertTrue(area.cellsIn(s) > 0,
                    "sector " + s + " should have at least one buildable cell on uniform grass");
        }
    }

    @Test
    void uniformWaterYieldsNoBuildableCells() {
        TerrainScanner.RawScan scan = uniformGrid(0, 64, 0, 5, 30, 62);
        NameMap names = new NameMap().put(30, "Fluid_Water");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);

        assertEquals(0, area.totalBuildableCells(),
                "water everywhere → no buildable cells");
    }

    @Test
    void uniformStructureExcludedFromBuildable() {
        // STRUCTURE classification (Wood_Softwood_Planks) means existing build; not buildable
        // because we don't want the village compiler to land on top of someone's house.
        TerrainScanner.RawScan scan = uniformGrid(0, 64, 0, 4, 60, 64);
        NameMap names = new NameMap().put(60, "Wood_Softwood_Planks");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);
        assertEquals(0, area.totalBuildableCells(),
                "STRUCTURE-classified cells must be excluded so the compiler doesn't land on existing builds");
    }

    @Test
    void rockClassificationIsBuildable() {
        TerrainScanner.RawScan scan = uniformGrid(0, 64, 0, 4, 20, 64);
        NameMap names = new NameMap().put(20, "Rock_Stone");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);
        // Rock is buildable (you can place foundations on bare stone).
        assertTrue(area.totalBuildableCells() > 0,
                "Rock_Stone should be classified as buildable; got 0 cells");
    }

    @Test
    void mixedTerrainOnlyClassifiesSoilAndRockAsBuildable() {
        // Half the grid is grass (buildable), half is water (avoid). Buildable count should
        // be exactly the soil half.
        int radius = 4;
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        for (int dx = 0; dx < size; dx++) {
            for (int dz = 0; dz < size; dz++) {
                int idx = dx * size + dz;
                tops[idx] = 64;
                ids[idx] = (dx < radius) ? 10 : 30; // grass W half, water E half
            }
        }
        TerrainScanner.RawScan scan = new TerrainScanner.RawScan(0, 64, 0, radius, size,
                tops, ids, 0, 5L);
        NameMap names = new NameMap().put(10, "Soil_Grass").put(30, "Fluid_Water");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);

        // Soil cells: dx in [0, radius) = 4 columns × 9 rows = 36.
        assertEquals(36, area.totalBuildableCells());
        // Every buildable cell should report Soil_Grass as its material.
        for (VillageTerrainPreScanner.BuildableCell c : area.allCells()) {
            assertEquals("Soil_Grass", c.material());
        }
    }

    @Test
    void unloadedColumnsExcludedAndCounted() {
        int radius = 3;
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        int unloaded = 0;
        for (int i = 0; i < size * size; i++) {
            if (i % 3 == 0) {
                tops[i] = TerrainScanner.UNLOADED;
                ids[i] = 0;
                unloaded++;
            } else {
                tops[i] = 64;
                ids[i] = 10;
            }
        }
        TerrainScanner.RawScan scan = new TerrainScanner.RawScan(0, 64, 0, radius, size,
                tops, ids, unloaded, 5L);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);

        // Buildable count = total - unloaded (since loaded cells are all grass).
        assertEquals((size * size) - unloaded, area.totalBuildableCells());
        assertEquals(unloaded, area.unloadedColumns());
    }

    @Test
    void cellWorldCoordsAlignWithAnchorAndOffset() {
        // Spot-check that worldX/Z are computed correctly relative to anchor.
        TerrainScanner.RawScan scan = uniformGrid(/*cx*/ 100, /*cy*/ 64, /*cz*/ -50, /*radius*/ 2, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);

        // Anchor preserved exactly.
        assertEquals(100, area.anchor()[0]);
        assertEquals(64, area.anchor()[1]);
        assertEquals(-50, area.anchor()[2]);

        // World coords span [anchor - radius, anchor + radius].
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (VillageTerrainPreScanner.BuildableCell c : area.allCells()) {
            if (c.worldX() < minX) minX = c.worldX();
            if (c.worldX() > maxX) maxX = c.worldX();
            if (c.worldZ() < minZ) minZ = c.worldZ();
            if (c.worldZ() > maxZ) maxZ = c.worldZ();
        }
        assertEquals(98, minX, "min worldX = anchor.x - radius");
        assertEquals(102, maxX, "max worldX = anchor.x + radius");
        assertEquals(-52, minZ, "min worldZ = anchor.z - radius");
        assertEquals(-48, maxZ, "max worldZ = anchor.z + radius");
    }

    @Test
    void cellsBySectorBucketsAreImmutable() {
        TerrainScanner.RawScan scan = uniformGrid(0, 64, 0, 3, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        VillageTerrainPreScanner.BuildableArea area = VillageTerrainPreScanner.extract(scan, names);
        List<VillageTerrainPreScanner.BuildableCell> nSector = area.cellsBySector().get("N");
        assertNotNull(nSector);
        try {
            nSector.add(new VillageTerrainPreScanner.BuildableCell(999, 999, 999, "N", "Bogus"));
            assertFalse(true, "should not be able to mutate the returned bucket");
        } catch (UnsupportedOperationException expected) {
            // pass
        }
    }

    @Test
    void extractIsDeterministicAcrossRepeatCalls() {
        TerrainScanner.RawScan scan = uniformGrid(0, 64, 0, 4, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        VillageTerrainPreScanner.BuildableArea a = VillageTerrainPreScanner.extract(scan, names);
        VillageTerrainPreScanner.BuildableArea b = VillageTerrainPreScanner.extract(scan, names);
        assertEquals(a.totalBuildableCells(), b.totalBuildableCells());
        for (String s : new String[]{ "N", "NE", "E", "SE", "S", "SW", "W", "NW" }) {
            assertEquals(a.cellsIn(s), b.cellsIn(s),
                    "sector " + s + " cell count must be deterministic across calls");
        }
    }
}
