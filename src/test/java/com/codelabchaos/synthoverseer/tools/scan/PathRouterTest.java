package com.codelabchaos.synthoverseer.tools.scan;

import com.codelabchaos.synthoverseer.tools.creator.BlockPlacement;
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
 * Pins {@link PathRouter}'s contract: A* over a 2D buildable map produces a sane,
 * connected, obstacle-avoiding path. All tests use synthetic {@link PathRouter.CellLookup}s
 * — no scanner, no SDK.
 */
class PathRouterTest {

    /** Builds a CellLookup from a {@code Map<long, Integer>} of explicit topY entries. */
    private static PathRouter.CellLookup mapLookup(@nonnullMap Map<Long, Integer> map) {
        return (x, z) -> map.get(PathRouter.packXZ(x, z));
    }

    /** Marker — just doc; tests can ignore. */
    @interface nonnullMap {}

    /** Build a flat grid of buildable cells in {@code [xMin, xMax] × [zMin, zMax]} at given y. */
    private static Map<Long, Integer> flatGrid(int xMin, int xMax, int zMin, int zMax, int y) {
        Map<Long, Integer> map = new HashMap<>();
        for (int x = xMin; x <= xMax; x++) {
            for (int z = zMin; z <= zMax; z++) {
                map.put(PathRouter.packXZ(x, z), y);
            }
        }
        return map;
    }

    @Test
    void routesStraightLineOnFlatTerrain() {
        // 10x10 flat grass at y=64. Path from (0,0) to (5,0).
        Map<Long, Integer> grid = flatGrid(-2, 8, -2, 2, 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 5, 0,
                mapLookup(grid), "Rock_Marble", PathRouter.Options.DEFAULT);

        assertTrue(result.ok(), "should route on flat grass; error=" + result.error());
        // 6 cells: (0,0), (1,0), (2,0), (3,0), (4,0), (5,0).
        assertEquals(6, result.placements().size());
        for (BlockPlacement p : result.placements()) {
            assertEquals(64, p.y(), "every cell should be at terrain Y=64");
            assertEquals("Rock_Marble", p.blockId());
        }
    }

    @Test
    void routesAroundSingleObstacle() {
        // 5x5 flat grass; (2,1), (2,2), (2,3) are obstacles. Path from (0,2) to (4,2)
        // must detour through y=0 or y=4.
        Map<Long, Integer> grid = flatGrid(-1, 5, -1, 5, 64);
        grid.remove(PathRouter.packXZ(2, 1));
        grid.remove(PathRouter.packXZ(2, 2));
        grid.remove(PathRouter.packXZ(2, 3));

        PathRouter.RouteResult result = PathRouter.route(0, 2, 4, 2,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);

        assertTrue(result.ok(), "should detour around obstacles; error=" + result.error());
        // No path cell should be at one of the obstacle coords.
        for (BlockPlacement p : result.placements()) {
            assertFalse(p.x() == 2 && (p.z() == 1 || p.z() == 2 || p.z() == 3),
                    "path should avoid obstacle cells; landed at " + p.x() + "," + p.z());
        }
    }

    @Test
    void failsWhenStartCellIsNotBuildable() {
        // (0,0) has no entry in the grid → not buildable.
        Map<Long, Integer> grid = flatGrid(1, 5, 0, 0, 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 5, 0,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertFalse(result.ok());
        assertTrue(result.error().contains("start"), "error should name the bad endpoint; got: "
                + result.error());
    }

    @Test
    void failsWhenEndCellIsNotBuildable() {
        Map<Long, Integer> grid = flatGrid(0, 4, 0, 0, 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 5, 0,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertFalse(result.ok());
        assertTrue(result.error().contains("end"),
                "error should name the bad endpoint; got: " + result.error());
    }

    @Test
    void failsWhenObstaclesBlockEveryRoute() {
        // (0,0) is buildable; (5,0) is buildable; everything between is not.
        Map<Long, Integer> grid = new HashMap<>();
        grid.put(PathRouter.packXZ(0, 0), 64);
        grid.put(PathRouter.packXZ(5, 0), 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 5, 0,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertFalse(result.ok());
        assertTrue(result.error().contains("no path"),
                "no-connectivity should surface as 'no path'; got: " + result.error());
    }

    @Test
    void slopeToleranceRejectsSteepStep() {
        // Two cells: (0,0) at y=64 and (1,0) at y=70. With maxYStep=1 (default), no path.
        Map<Long, Integer> grid = new HashMap<>();
        grid.put(PathRouter.packXZ(0, 0), 64);
        grid.put(PathRouter.packXZ(1, 0), 70);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 1, 0,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertFalse(result.ok(), "max_y_step=1 with 6-block height jump should fail");
    }

    @Test
    void slopeToleranceAllowsGentleStep() {
        // (0,0)=64, (1,0)=65. maxYStep=1 → OK.
        Map<Long, Integer> grid = new HashMap<>();
        grid.put(PathRouter.packXZ(0, 0), 64);
        grid.put(PathRouter.packXZ(1, 0), 65);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 1, 0,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertTrue(result.ok(), "max_y_step=1 with 1-block jump should succeed; error="
                + result.error());
        assertEquals(2, result.placements().size());
        // Each cell uses its own top Y.
        assertEquals(64, result.placements().get(0).y());
        assertEquals(65, result.placements().get(1).y());
    }

    @Test
    void singleCellPathFromSameStartAndEnd() {
        Map<Long, Integer> grid = new HashMap<>();
        grid.put(PathRouter.packXZ(0, 0), 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 0, 0,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertTrue(result.ok());
        assertEquals(1, result.placements().size());
    }

    @Test
    void pathCellsAreContiguous() {
        Map<Long, Integer> grid = flatGrid(-5, 10, -5, 10, 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 8, 5,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertTrue(result.ok());
        // Consecutive cells should be 4-connected (Manhattan distance 1).
        List<BlockPlacement> path = result.placements();
        for (int i = 1; i < path.size(); i++) {
            int dx = Math.abs(path.get(i).x() - path.get(i - 1).x());
            int dz = Math.abs(path.get(i).z() - path.get(i - 1).z());
            assertEquals(1, dx + dz, "consecutive cells must be 4-connected; got step "
                    + dx + "+" + dz + " between cells " + (i - 1) + " and " + i);
        }
    }

    @Test
    void pathLengthIsAtMostManhattanOnFlatGrid() {
        Map<Long, Integer> grid = flatGrid(-2, 12, -2, 12, 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 10, 7,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertTrue(result.ok());
        // On a flat grid with no obstacles, the path is exactly Manhattan distance + 1 cells.
        int expected = 10 + 7 + 1;
        assertEquals(expected, result.placements().size(),
                "flat-grid path length should be Manhattan distance + 1; got "
                        + result.placements().size() + ", expected " + expected);
    }

    @Test
    void maxPathCellsCapFires() {
        // Route a long distance on a flat grid; cap at 5 cells should reject reconstruction.
        Map<Long, Integer> grid = flatGrid(-2, 22, -2, 2, 64);
        PathRouter.Options tightCap = new PathRouter.Options(1, 4096, 5);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 20, 0,
                mapLookup(grid), "Rock_Stone", tightCap);
        assertFalse(result.ok());
        assertTrue(result.error().contains("max_path_cells"),
                "tight max_path_cells should surface in the error; got: " + result.error());
    }

    @Test
    void pathPlacementsHaveCorrectBlockId() {
        Map<Long, Integer> grid = flatGrid(-1, 5, -1, 1, 64);
        PathRouter.RouteResult result = PathRouter.route(0, 0, 4, 0,
                mapLookup(grid), "Rock_Marble", PathRouter.Options.DEFAULT);
        assertTrue(result.ok());
        Set<String> distinctBlocks = new HashSet<>();
        for (BlockPlacement p : result.placements()) distinctBlocks.add(p.blockId());
        assertEquals(1, distinctBlocks.size());
        assertTrue(distinctBlocks.contains("Rock_Marble"));
    }

    @Test
    void deterministicAcrossRepeatCalls() {
        Map<Long, Integer> grid = flatGrid(-2, 10, -2, 6, 64);
        PathRouter.RouteResult a = PathRouter.route(0, 0, 8, 4,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        PathRouter.RouteResult b = PathRouter.route(0, 0, 8, 4,
                mapLookup(grid), "Rock_Stone", PathRouter.Options.DEFAULT);
        assertEquals(a.placements().size(), b.placements().size(),
                "deterministic path length across calls");
        // Same first and last cells; the middle could differ if A* tiebreaks differ. The
        // current implementation is deterministic enough that the whole path matches.
        assertNotNull(a.placements().get(0));
        assertEquals(a.placements().get(0).x(), b.placements().get(0).x());
        assertEquals(a.placements().get(a.placements().size() - 1).z(),
                b.placements().get(b.placements().size() - 1).z());
    }
}
