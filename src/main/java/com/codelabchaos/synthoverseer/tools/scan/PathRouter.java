package com.codelabchaos.synthoverseer.tools.scan;

import com.codelabchaos.synthoverseer.tools.creator.BlockPlacement;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * Pure A* path router over a 2D buildable-cell map (Story 4.15). The shared spatial engine
 * behind both:
 *
 * <ul>
 *   <li>{@link RoutePathTool} — LLM-facing standalone tool. "Build a marble path from my
 *       base to that temple."</li>
 *   <li>{@code materialize_village} (Story 4.16, when wired) — auto-routes paths from each
 *       building door to the central feature when {@code VillagePlan.paths.kind == "auto"}.</li>
 * </ul>
 *
 * <h2>Algorithm</h2>
 *
 * Standard A* over 4-connected cells in the X/Z plane. Each cell's Y comes from
 * {@link CellLookup#topYAt}; cells the lookup returns {@code null} for are obstacles
 * (water, foliage, structures, snow — anything the village pre-scanner excluded). The
 * heuristic is Manhattan distance to the target. Slope tolerance is bounded by
 * {@link Options#maxYStep} so paths don't try to climb cliffs.
 *
 * <h2>What the router does NOT do</h2>
 *
 * <ul>
 *   <li>Doesn't place blocks — returns {@link BlockPlacement} list for the caller to write
 *       or stash. {@link RoutePathTool} writes via {@code chunk.setBlock}; the village
 *       compiler stashes for atomic placement with the buildings.</li>
 *   <li>Doesn't scan the world — takes a pre-built {@link CellLookup}. Callers either
 *       wrap an existing {@code BuildableArea} or scan a fresh bounding box.</li>
 *   <li>Doesn't validate the path block id — that's a caller concern at place time via
 *       {@code BlockType.fromString}.</li>
 * </ul>
 *
 * <h2>v1 scope</h2>
 *
 * <ul>
 *   <li>Width 1 only. Wider paths (e.g. a 3-wide marble road) are a v2 follow-up — needs
 *       a cell-cluster path representation.</li>
 *   <li>4-connected (N/E/S/W). 8-connected would produce more diagonal paths; for v1 we
 *       prefer right-angle "deliberate" routes.</li>
 *   <li>Cap on cells searched ({@link Options#maxCellsSearched}) bounds runtime; long-distance
 *       routes return {@link RouteResult#failure}.</li>
 * </ul>
 */
public final class PathRouter {

    private PathRouter() {}

    /**
     * Caller-supplied lookup of "is this (x, z) cell walkable, and at what Y?" Returns
     * {@code null} for obstacle cells. Same shape the village pre-scanner already gives us.
     */
    @FunctionalInterface
    public interface CellLookup {
        @Nullable Integer topYAt(int worldX, int worldZ);
    }

    public record Options(int maxYStep, int maxCellsSearched, int maxPathCells) {
        public static final Options DEFAULT = new Options(1, 4096, 256);
    }

    /** Result of a routing attempt. Either a placed path or a failure message. */
    public record RouteResult(boolean ok,
                              @Nonnull List<BlockPlacement> placements,
                              int cellsConsidered,
                              @Nullable String error) {

        @Nonnull
        public static RouteResult success(@Nonnull List<BlockPlacement> placements, int considered) {
            return new RouteResult(true, List.copyOf(placements), considered, null);
        }

        @Nonnull
        public static RouteResult failure(@Nonnull String reason, int considered) {
            return new RouteResult(false, List.of(), considered, reason);
        }
    }

    /**
     * Route a path from {@code (fromX, fromZ)} to {@code (toX, toZ)} via A*, placing
     * {@code pathBlockId} at each cell's terrain top Y.
     *
     * @param fromX        start X (worldX)
     * @param fromZ        start Z (worldZ)
     * @param toX          end X (worldX)
     * @param toZ          end Z (worldZ)
     * @param cellLookup   "is (x, z) walkable, and at what Y?" — {@code null} = obstacle
     * @param pathBlockId  block id to place at each path cell's top Y
     * @param options      slope tolerance, search caps, max path length
     * @return placements + status
     */
    @Nonnull
    public static RouteResult route(int fromX, int fromZ, int toX, int toZ,
                                    @Nonnull CellLookup cellLookup,
                                    @Nonnull String pathBlockId,
                                    @Nonnull Options options) {
        // Validate endpoints up front so trivial mistakes (start/end equal, start/end an
        // obstacle) surface as clear errors rather than empty-result success.
        if (fromX == toX && fromZ == toZ) {
            Integer y = cellLookup.topYAt(fromX, fromZ);
            if (y == null) return RouteResult.failure("start/end cell is not walkable", 0);
            return RouteResult.success(List.of(new BlockPlacement(fromX, y, fromZ, pathBlockId)), 1);
        }
        Integer fromY = cellLookup.topYAt(fromX, fromZ);
        if (fromY == null) return RouteResult.failure("start cell is not walkable", 0);
        Integer toY = cellLookup.topYAt(toX, toZ);
        if (toY == null) return RouteResult.failure("end cell is not walkable", 0);

        long start = packXZ(fromX, fromZ);
        long end = packXZ(toX, toZ);

        // A* state. cameFrom records parent for path reconstruction; gScore tracks known
        // best cost from start; openSet pops lowest fScore.
        Map<Long, Long> cameFrom = new HashMap<>();
        Map<Long, Integer> gScore = new HashMap<>();
        gScore.put(start, 0);

        PriorityQueue<long[]> openSet = new PriorityQueue<>(
                Comparator.comparingInt(a -> (int) (a[1] & 0xFFFFFFFFL)));
        openSet.add(new long[]{ start, manhattan(fromX, fromZ, toX, toZ) });

        int considered = 0;
        int[][] DIRS = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};

        while (!openSet.isEmpty()) {
            considered++;
            if (considered > options.maxCellsSearched()) {
                return RouteResult.failure("search exceeded max_cells_searched="
                        + options.maxCellsSearched(), considered);
            }
            long[] currentEntry = openSet.poll();
            long current = currentEntry[0];
            int cx = unpackX(current);
            int cz = unpackZ(current);

            if (current == end) {
                return reconstructPath(cameFrom, end, cellLookup, pathBlockId,
                        options.maxPathCells(), considered);
            }

            Integer currentY = cellLookup.topYAt(cx, cz);
            if (currentY == null) continue; // shouldn't happen — we validated entry

            for (int[] d : DIRS) {
                int nx = cx + d[0];
                int nz = cz + d[1];
                Integer ny = cellLookup.topYAt(nx, nz);
                if (ny == null) continue; // obstacle
                if (Math.abs(ny - currentY) > options.maxYStep()) continue; // too steep

                long neighbor = packXZ(nx, nz);
                int tentativeG = gScore.get(current) + 1;
                Integer existingG = gScore.get(neighbor);
                if (existingG != null && tentativeG >= existingG) continue;

                cameFrom.put(neighbor, current);
                gScore.put(neighbor, tentativeG);
                int f = tentativeG + manhattan(nx, nz, toX, toZ);
                openSet.add(new long[]{ neighbor, f });
            }
        }
        return RouteResult.failure("no path found between endpoints (obstacles block every "
                + "route within slope tolerance)", considered);
    }

    @Nonnull
    private static RouteResult reconstructPath(@Nonnull Map<Long, Long> cameFrom,
                                               long end,
                                               @Nonnull CellLookup cellLookup,
                                               @Nonnull String pathBlockId,
                                               int maxPathCells,
                                               int considered) {
        List<long[]> reversed = new ArrayList<>();
        long cur = end;
        reversed.add(new long[]{ cur });
        while (cameFrom.containsKey(cur)) {
            cur = cameFrom.get(cur);
            reversed.add(new long[]{ cur });
            if (reversed.size() > maxPathCells) {
                return RouteResult.failure("reconstructed path exceeds max_path_cells="
                        + maxPathCells, considered);
            }
        }
        Collections.reverse(reversed);

        List<BlockPlacement> out = new ArrayList<>(reversed.size());
        for (long[] cell : reversed) {
            int x = unpackX(cell[0]);
            int z = unpackZ(cell[0]);
            Integer y = cellLookup.topYAt(x, z);
            if (y == null) continue; // defensive — shouldn't happen
            out.add(new BlockPlacement(x, y, z, pathBlockId));
        }
        return RouteResult.success(out, considered);
    }

    private static int manhattan(int ax, int az, int bx, int bz) {
        return Math.abs(ax - bx) + Math.abs(az - bz);
    }

    static long packXZ(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFFFFFFL);
    }

    static int unpackX(long packed) {
        return (int) (packed >> 32);
    }

    static int unpackZ(long packed) {
        return (int) packed;
    }
}
