package com.codelabchaos.synthoverseer.tools.scan;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link TerrainFeatures}' contract: deterministic sector binning, correct material
 * classification, greedy patch-finding behaviour, and avoid-zone clustering. All tests run
 * against hand-crafted {@link TerrainScanner.RawScan} fixtures — no Hytale runtime needed.
 */
class TerrainFeaturesTest {

    // ----- name lookup stub ---------------------------------------------------------------

    /** Map<int,String> name lookup with sensible defaults for unmapped ids. */
    private static final class NameMap implements TerrainFeatures.BlockNameLookup {
        final Map<Integer, String> names = new HashMap<>();

        @Override
        public String nameOf(int blockId) {
            return names.getOrDefault(blockId, "block_" + blockId);
        }

        NameMap put(int id, String name) { names.put(id, name); return this; }
    }

    private static TerrainScanner.RawScan fixedTerrain(int cx, int cy, int cz, int radius,
                                                       int blockId, int topY) {
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        for (int i = 0; i < size * size; i++) { tops[i] = topY; ids[i] = blockId; }
        return new TerrainScanner.RawScan(cx, cy, cz, radius, size, tops, ids, 0, 5L);
    }

    // ----- sector binning ----------------------------------------------------------------

    @Test
    void sectorForBinsCardinalDirections() {
        // +Z = south, -Z = north convention.
        assertEquals("N",  TerrainFeatures.sectorFor(0, -10));
        assertEquals("S",  TerrainFeatures.sectorFor(0,  10));
        assertEquals("E",  TerrainFeatures.sectorFor(10, 0));
        assertEquals("W",  TerrainFeatures.sectorFor(-10, 0));
    }

    @Test
    void sectorForBinsIntercardinalDirections() {
        assertEquals("NE", TerrainFeatures.sectorFor(10, -10));
        assertEquals("SE", TerrainFeatures.sectorFor(10,  10));
        assertEquals("SW", TerrainFeatures.sectorFor(-10, 10));
        assertEquals("NW", TerrainFeatures.sectorFor(-10, -10));
    }

    // ----- material classification --------------------------------------------------------

    @Test
    void classifySortsBlockNamesIntoMaterialBuckets() {
        assertEquals(TerrainFeatures.Material.SOIL,      TerrainFeatures.classify(10, "Soil_Grass"));
        assertEquals(TerrainFeatures.Material.SOIL,      TerrainFeatures.classify(11, "Soil_Dirt"));
        assertEquals(TerrainFeatures.Material.ROCK,      TerrainFeatures.classify(20, "Rock_Stone"));
        assertEquals(TerrainFeatures.Material.ROCK,      TerrainFeatures.classify(21, "Rubble_Limestone_Small"));
        assertEquals(TerrainFeatures.Material.FLUID,     TerrainFeatures.classify(30, "Fluid_Water"));
        assertEquals(TerrainFeatures.Material.FOLIAGE,   TerrainFeatures.classify(40, "Plant_Leaves_Oak"));
        assertEquals(TerrainFeatures.Material.FOLIAGE,   TerrainFeatures.classify(41, "Wood_Oak_Trunk"));
        assertEquals(TerrainFeatures.Material.SNOW,      TerrainFeatures.classify(50, "Soil_Snow"));
        assertEquals(TerrainFeatures.Material.STRUCTURE, TerrainFeatures.classify(60, "Wood_Softwood_Planks"));
        assertEquals(TerrainFeatures.Material.STRUCTURE, TerrainFeatures.classify(61, "Furniture_Crude_Door"));
        assertEquals(TerrainFeatures.Material.STRUCTURE, TerrainFeatures.classify(62, "Cloth_Roof_Hide"));
        assertEquals(TerrainFeatures.Material.AIR,       TerrainFeatures.classify(0, "Air"));
        assertEquals(TerrainFeatures.Material.UNKNOWN,   TerrainFeatures.classify(999, "block_999"));
    }

    @Test
    void classifyChecksStructureBeforeMaterialPrefix() {
        // Wood_Softwood_Planks starts with Wood_ but is authored, not natural foliage.
        // The classifier must catch it as STRUCTURE first.
        assertEquals(TerrainFeatures.Material.STRUCTURE,
                TerrainFeatures.classify(1, "Wood_Softwood_Planks"));
        assertEquals(TerrainFeatures.Material.STRUCTURE,
                TerrainFeatures.classify(2, "Rock_Sandstone_Brick"));
    }

    // ----- patch finding ------------------------------------------------------------------

    @Test
    void uniformFlatGrassYieldsPatchesAcrossSectors() {
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 10, /*blockId*/ 10, /*topY*/ 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);

        // 8 sectors, each should report at least one patch since the whole grid is buildable.
        int sectorsWithPatches = 0;
        for (TerrainFeatures.Sector s : features.sectors().values()) {
            if (!s.buildablePatches().isEmpty()) sectorsWithPatches++;
        }
        assertEquals(8, sectorsWithPatches,
                "every sector should report buildable patches on uniform grass");
    }

    @Test
    void uniformWaterYieldsNoBuildablePatchesButReportsAvoidZones() {
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 10, /*blockId*/ 30, /*topY*/ 62);
        NameMap names = new NameMap().put(30, "Fluid_Water");
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);

        for (TerrainFeatures.Sector s : features.sectors().values()) {
            assertTrue(s.buildablePatches().isEmpty(),
                    "water everywhere → no buildable patches in " + s.name());
            assertFalse(s.avoidZones().isEmpty(),
                    "water everywhere → at least one avoid zone in " + s.name());
            assertEquals("water", s.avoidZones().get(0).kind());
        }
    }

    @Test
    void uniformStructureMarkedBuiltDominant() {
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 10, /*blockId*/ 60, /*topY*/ 64);
        NameMap names = new NameMap().put(60, "Wood_Softwood_Planks");
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);

        for (TerrainFeatures.Sector s : features.sectors().values()) {
            assertEquals("built", s.dominantTerrain(),
                    "structure-heavy sector should be labelled 'built'; got " + s.dominantTerrain());
        }
    }

    @Test
    void patchesAreCappedByOptions() {
        // 49x49 grass — would generate many patches. Cap to 2 per sector and verify.
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 24, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        TerrainFeatures.Options opts = new TerrainFeatures.Options(4, 1, 2);
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names, opts);
        for (TerrainFeatures.Sector s : features.sectors().values()) {
            assertTrue(s.buildablePatches().size() <= 2,
                    "patches per sector must respect cap; got " + s.buildablePatches().size()
                            + " in " + s.name());
        }
    }

    @Test
    void minPatchSizeRejectsTinyPlots() {
        // 4-cell radius (9x9 grid). With minPatchSize=8, no sector has space for an 8x8
        // buildable rectangle, so all sectors should report zero patches.
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 4, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        TerrainFeatures.Options opts = new TerrainFeatures.Options(8, 1, 3);
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names, opts);
        int totalPatches = features.sectors().values().stream()
                .mapToInt(s -> s.buildablePatches().size()).sum();
        assertEquals(0, totalPatches,
                "min patch size 8 in a 9x9 grid should reject every candidate");
    }

    @Test
    void steepSlopeBlocksPatchFormation() {
        // Build a scan with rapidly varying Y so no flat patch can fit.
        int radius = 6;
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        for (int dx = 0; dx < size; dx++) {
            for (int dz = 0; dz < size; dz++) {
                int idx = dx * size + dz;
                tops[idx] = 60 + dx; // monotonically increasing Y → steep slope
                ids[idx] = 10;
            }
        }
        TerrainScanner.RawScan scan = new TerrainScanner.RawScan(0, 64, 0, radius, size,
                tops, ids, 0, 5L);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        // maxSlope=1 with a slope that ramps 12 across should reject any large rectangle.
        TerrainFeatures.Options opts = new TerrainFeatures.Options(5, 1, 3);
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names, opts);
        // Some small patches (within sectors) might fit; assert NO patch of full extent.
        for (TerrainFeatures.Sector s : features.sectors().values()) {
            for (TerrainFeatures.Patch p : s.buildablePatches()) {
                assertTrue(p.size()[0] * p.size()[1] <= 25,
                        "no large flat patch can form on a steep slope; got "
                                + p.size()[0] + "x" + p.size()[1] + " in " + s.name());
            }
        }
    }

    @Test
    void extractIsDeterministic() {
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 8, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        TerrainFeatures.Features a = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);
        TerrainFeatures.Features b = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);
        // Sector iteration order, patch counts, summaries should all match.
        assertEquals(a.sectors().keySet(), b.sectors().keySet());
        for (String sec : a.sectors().keySet()) {
            assertEquals(a.sectors().get(sec).buildablePatches().size(),
                    b.sectors().get(sec).buildablePatches().size(),
                    "deterministic patch count for " + sec);
            assertEquals(a.sectors().get(sec).summary(), b.sectors().get(sec).summary());
        }
        assertEquals(a.globalSummary(), b.globalSummary());
    }

    @Test
    void unloadedColumnsAreSkippedDuringClassification() {
        int radius = 4;
        int size = 2 * radius + 1;
        int[] tops = new int[size * size];
        int[] ids = new int[size * size];
        // Half the columns mark as unloaded.
        for (int i = 0; i < size * size; i++) {
            if (i % 2 == 0) {
                tops[i] = TerrainScanner.UNLOADED;
                ids[i] = 0;
            } else {
                tops[i] = 64;
                ids[i] = 10;
            }
        }
        TerrainScanner.RawScan scan = new TerrainScanner.RawScan(0, 64, 0, radius, size,
                tops, ids, (size * size) / 2, 5L);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);
        assertEquals((size * size) / 2, features.unloadedColumns());
        // Global summary must mention partial coverage.
        assertTrue(features.globalSummary().contains("unloaded"),
                "global summary should mention unloaded columns; got: " + features.globalSummary());
    }

    @Test
    void globalSummaryIncludesPatchCountAndLargestSector() {
        TerrainScanner.RawScan scan = fixedTerrain(0, 64, 0, 8, 10, 64);
        NameMap names = new NameMap().put(10, "Soil_Grass");
        TerrainFeatures.Features features = TerrainFeatures.extract(scan, names,
                TerrainFeatures.Options.DEFAULT);
        String summary = features.globalSummary();
        assertNotNull(summary);
        assertTrue(summary.contains("buildable patches"),
                "summary should report patch count; got: " + summary);
        assertTrue(summary.contains("Scanned"),
                "summary should mention scan dimensions; got: " + summary);
    }
}
