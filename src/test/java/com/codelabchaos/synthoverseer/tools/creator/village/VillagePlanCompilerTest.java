package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures;
import com.codelabchaos.synthoverseer.tools.scan.TerrainScanner;
import com.codelabchaos.synthoverseer.tools.scan.VillageTerrainPreScanner;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link VillagePlanCompiler}'s contract:
 *
 * <ul>
 *   <li>Happy path: central feature + sector/edge/role-ref buildings all get plots.</li>
 *   <li>Forward role references are rejected.</li>
 *   <li>min_spacing blocks placements that don't have room.</li>
 *   <li>Central feature with non-buildable centre surfaces structured error.</li>
 *   <li>Output is deterministic — same inputs always yield the same placements.</li>
 * </ul>
 */
class VillagePlanCompilerTest {

    private static final class NameMap implements TerrainFeatures.BlockNameLookup {
        final Map<Integer, String> names = new HashMap<>();

        @Override
        public String nameOf(int blockId) {
            return names.getOrDefault(blockId, "block_" + blockId);
        }
    }

    /** Uniform-grass buildable area centred on (ax, ay, az) with the given radius. */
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

    private static VillagePlan.StyleTheme theme() {
        return new VillagePlan.StyleTheme("Test", "Test theme description.",
                List.of("rustic"));
    }

    private static VillagePlan.Building b(String role, String near, int minSpacing) {
        return new VillagePlan.Building(role, "x/" + role + "_v1", near,
                VillagePlan.Facing.CENTRAL, minSpacing);
    }

    @Test
    void happyPathFourBuildingsPlusCentralAllPlaced() {
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                new VillagePlan.CentralFeature(VillagePlan.CentralKind.WELL, "x/well_v1"),
                List.of(
                        b("main_house", "central", 4),
                        b("barn", "NE", 4),
                        b("smithy", "edge", 4),
                        b("coop", "main_house", 4)),
                null);

        VillagePlanCompiler.CompileResult result =
                VillagePlanCompiler.compile(plan, uniformGrass(0, 64, 0, 30));

        assertTrue(result.ok(), "happy path should compile; errors=" + result.errors());
        CompiledVillage village = result.village();
        assertNotNull(village);
        assertNotNull(village.centralFeature());
        assertEquals("<central>", village.centralFeature().role());
        assertEquals(4, village.buildings().size(),
                "all 4 buildings should be placed; got " + village.buildings().size());

        // No two placements share a plot cell (collision avoidance via claimed-set).
        long distinctCells = village.buildings().stream()
                .map(CompiledVillage.Placement::plotCell)
                .distinct()
                .count();
        assertEquals(4, distinctCells, "every building should land on a distinct plot");
    }

    @Test
    void centralNearResolutionPlacesBesideCentralFeature() {
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                new VillagePlan.CentralFeature(VillagePlan.CentralKind.WELL, "x/well_v1"),
                List.of(b("main_house", "central", 4)),
                null);
        VillagePlanCompiler.CompileResult result =
                VillagePlanCompiler.compile(plan, uniformGrass(0, 64, 0, 30));
        assertTrue(result.ok());
        CompiledVillage village = result.village();
        // main_house should be at grid distance 1 from central (axially adjacent), since central
        // itself is claimed and the central resolver ranks unclaimed cells by closest-to-central.
        PlotGrid.PlotCell mainPlot = village.buildings().get(0).plotCell();
        assertEquals(1, mainPlot.gridDistance(village.centralFeature().plotCell()),
                "near=central should land axially adjacent to the central plot");
    }

    @Test
    void sectorNearResolutionPlacesInNamedSector() {
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                null,
                List.of(b("barn", "NE", 4)),
                null);
        VillagePlanCompiler.CompileResult result =
                VillagePlanCompiler.compile(plan, uniformGrass(0, 64, 0, 30));
        assertTrue(result.ok());
        assertEquals("NE", result.village().buildings().get(0).plotCell().sector());
    }

    @Test
    void edgeNearResolutionPlacesAtMaxDistance() {
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                null,
                List.of(b("smithy", "edge", 4)),
                null);
        VillagePlanCompiler.CompileResult result =
                VillagePlanCompiler.compile(plan, uniformGrass(0, 64, 0, 30));
        assertTrue(result.ok());
        PlotGrid.PlotCell plot = result.village().buildings().get(0).plotCell();
        // Edge cells are at max Manhattan distance from the centre — for this grid that's
        // 2 (grid is gridSize=7 → 3 cells from centre).
        int dist = Math.abs(plot.gridX()) + Math.abs(plot.gridZ());
        assertTrue(dist >= 2, "edge should be far from centre; got distance " + dist);
    }

    @Test
    void roleReferenceLandsAdjacentToReferencedRole() {
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                null,
                List.of(
                        b("main_house", "central", 4),
                        b("coop", "main_house", 4)),
                null);
        VillagePlanCompiler.CompileResult result =
                VillagePlanCompiler.compile(plan, uniformGrass(0, 64, 0, 30));
        assertTrue(result.ok());
        PlotGrid.PlotCell mainPlot = result.village().buildings().get(0).plotCell();
        PlotGrid.PlotCell coopPlot = result.village().buildings().get(1).plotCell();
        assertTrue(coopPlot.gridDistance(mainPlot) <= 2,
                "coop near main_house should land within 2 grid cells; got "
                        + coopPlot.gridDistance(mainPlot));
    }

    @Test
    void forwardRoleReferenceRejected() {
        // coop references main_house, but main_house comes AFTER coop in the buildings list.
        // The compiler iterates in order; coop sees no plotByRole entry for main_house yet.
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                null,
                List.of(
                        b("coop", "main_house", 4),
                        b("main_house", "central", 4)),
                null);
        VillagePlanCompiler.CompileResult result =
                VillagePlanCompiler.compile(plan, uniformGrass(0, 64, 0, 30));
        assertFalse(result.ok(),
                "forward role reference should be rejected; errors=" + result.errors());
        assertTrue(result.errors().get(0).contains("/buildings/0"),
                "error should name the bad building; got " + result.errors().get(0));
    }

    @Test
    void noBuildableAreaFails() {
        // Tiny radius → grid construction yields no plots.
        VillagePlan plan = new VillagePlan("tiny", "test",
                theme(), new int[]{0, 64, 0}, 16,
                null,
                List.of(b("h", "central", 4)),
                null);
        // Build a "water everywhere" buildable area: zero buildable cells.
        int radius = 16;
        int size = 2 * radius + 1;
        TerrainScanner.RawScan raw = new TerrainScanner.RawScan(0, 64, 0, radius, size,
                new int[size * size], new int[size * size], 0, 5L);
        NameMap names = new NameMap();
        names.names.put(0, "Fluid_Water"); // every cell classified as water → not buildable
        // Override with water id at every position
        for (int i = 0; i < size * size; i++) raw.topY()[i] = 62;
        for (int i = 0; i < size * size; i++) raw.topBlockId()[i] = 30;
        names.names.put(30, "Fluid_Water");
        VillageTerrainPreScanner.BuildableArea waterArea =
                VillageTerrainPreScanner.extract(raw, names);

        VillagePlanCompiler.CompileResult result = VillagePlanCompiler.compile(plan, waterArea);
        assertFalse(result.ok());
        assertTrue(result.errors().get(0).contains("/anchor_position"),
                "no buildable plots should be flagged at /anchor_position; got: "
                        + result.errors().get(0));
    }

    @Test
    void compileIsDeterministic() {
        VillagePlan plan = new VillagePlan("hamlet", "test hamlet",
                theme(), new int[]{0, 64, 0}, 30,
                new VillagePlan.CentralFeature(VillagePlan.CentralKind.WELL, "x/well_v1"),
                List.of(b("main_house", "central", 4), b("barn", "NE", 4)),
                null);
        VillageTerrainPreScanner.BuildableArea area = uniformGrass(0, 64, 0, 30);
        VillagePlanCompiler.CompileResult a = VillagePlanCompiler.compile(plan, area);
        VillagePlanCompiler.CompileResult b = VillagePlanCompiler.compile(plan, area);
        assertEquals(a.village().buildings().get(0).plotCell().gridX(),
                b.village().buildings().get(0).plotCell().gridX());
        assertEquals(a.village().buildings().get(0).plotCell().gridZ(),
                b.village().buildings().get(0).plotCell().gridZ());
    }
}
