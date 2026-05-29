package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures;
import com.codelabchaos.synthoverseer.tools.scan.VillageTerrainPreScanner;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Deterministic resolver: {@link VillagePlan} + {@link VillageTerrainPreScanner.BuildableArea}
 * → {@link CompiledVillage} containing concrete plot assignments and world coords for each
 * building plus the central feature. The Epic D analogue of {@code SpecCompiler} — same
 * architectural pattern at one altitude up.
 *
 * <h2>Compile order</h2>
 *
 * <ol>
 *   <li>Build the {@link PlotGrid} from the {@link VillageTerrainPreScanner.BuildableArea}.</li>
 *   <li>Place the central feature (if any) at the grid's central cell. Claim that cell.</li>
 *   <li>Place buildings in spec order. For each, resolve {@code near} to a target plot cell:
 *       <ul>
 *         <li>{@code central} — adjacent to the central cell, closest unclaimed.</li>
 *         <li>{@code edge} — at the grid's outer ring, closest unclaimed.</li>
 *         <li>{@code N|NE|E|SE|S|SW|W|NW} — within that compass sector, closest to centre.</li>
 *         <li>{@code anywhere} — any unclaimed cell.</li>
 *         <li>{@code <role>} — adjacent to that prior building's plot. Forward refs are an error.</li>
 *       </ul>
 *   </li>
 *   <li>Filter candidates by spacing — at least {@code min_spacing}-block separation from
 *       any already-claimed plot. We approximate spacing as
 *       {@code ceil(min_spacing / cellSize)} plot units (cellSize=8 → 4-block spacing is 1 plot).</li>
 *   <li>If no candidate fits, surface a structured error naming the building, the unresolved
 *       constraint, and what would work (closest available sector / closest unclaimed cell).</li>
 * </ol>
 *
 * <h2>What's deferred to later stories</h2>
 *
 * <ul>
 *   <li><b>Footprint fitting</b> — v1 assumes the plot cell (default 8×8) accommodates any
 *       v1 building (max 7×7 BuildingSpec footprint). Story 4.16 will surface
 *       {@code prefab_details}-derived footprints to the compiler so over-sized prefabs
 *       can be rejected or rotated before placement.</li>
 *   <li><b>Rotation</b> — v1 emits rotation=0 for every building. Per-{@code facing}
 *       rotation needs Hytale's prefab rotation API and a way to map "central" to a
 *       concrete yaw given each plot's offset from centre. Deferred to v2.</li>
 *   <li><b>Path routing</b> — Story 4.15 (`route_path` tool) operates on the compiled output.</li>
 * </ul>
 */
public final class VillagePlanCompiler {

    private VillagePlanCompiler() {}

    /**
     * Compile a plan against a buildable area. Returns a successful {@link CompileResult}
     * with placements OR a failure carrying structured errors. Idempotent and deterministic;
     * same inputs always yield the same output.
     */
    @Nonnull
    public static CompileResult compile(@Nonnull VillagePlan plan,
                                        @Nonnull VillageTerrainPreScanner.BuildableArea area) {
        // 1. Build the grid.
        PlotGrid grid = PlotGrid.from(area);
        if (grid.cells().isEmpty()) {
            return CompileResult.failure(List.of(
                    "/anchor_position: no buildable plot cells around anchor "
                            + posStr(area.anchor())
                            + " — try a different anchor or shrink approximate_radius"));
        }

        List<CompiledVillage.Placement> placements = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        Set<PlotGrid.PlotCell> claimed = new HashSet<>();
        Map<String, PlotGrid.PlotCell> plotByRole = new HashMap<>();
        CompiledVillage.Placement centralPlacement = null;

        // 2. Central feature.
        if (plan.centralFeature() != null && !plan.centralFeature().isNone()) {
            PlotGrid.PlotCell centralCell = grid.centralCell();
            if (centralCell == null) {
                return CompileResult.failure(List.of(
                        "/central_feature: centre plot is not buildable — pick a different "
                                + "anchor or set central_feature.kind=none"));
            }
            centralPlacement = new CompiledVillage.Placement(
                    CompiledVillage.CENTRAL_ROLE,
                    plan.centralFeature().prefabRef(),
                    new int[]{ centralCell.worldCenterX(), centralCell.worldCenterY(), centralCell.worldCenterZ() },
                    0,
                    centralCell);
            claimed.add(centralCell);
        }

        // 3. Buildings. Iterate spec order so role-references can only point backwards.
        for (int i = 0; i < plan.buildings().size(); i++) {
            VillagePlan.Building b = plan.buildings().get(i);
            int minSpacingPlots = Math.max(1, (int) Math.ceil((double) b.minSpacing() / grid.cellSize()));
            List<PlotGrid.PlotCell> candidates = resolveCandidates(b, grid, plotByRole, claimed,
                    minSpacingPlots, plan.centralFeature() != null && !plan.centralFeature().isNone());
            if (candidates.isEmpty()) {
                return CompileResult.failure(List.of(
                        "/buildings/" + i + ": no plot fits role='" + b.role()
                                + "' near='" + b.near() + "' min_spacing=" + b.minSpacing()
                                + " — try a smaller min_spacing or a different near target"));
            }
            PlotGrid.PlotCell chosen = candidates.get(0);
            CompiledVillage.Placement p = new CompiledVillage.Placement(
                    b.role(),
                    b.prefabRef(),
                    new int[]{ chosen.worldCenterX(), chosen.worldCenterY(), chosen.worldCenterZ() },
                    0,
                    chosen);
            placements.add(p);
            claimed.add(chosen);
            plotByRole.put(b.role(), chosen);
        }

        return CompileResult.success(new CompiledVillage(plan, centralPlacement, placements,
                grid, warnings));
    }

    /**
     * Map a building's {@code near} string to candidate plot cells, sorted by preference
     * (closest-to-intent first). Empty list means no plot satisfies the constraint.
     */
    @Nonnull
    private static List<PlotGrid.PlotCell> resolveCandidates(
            @Nonnull VillagePlan.Building b,
            @Nonnull PlotGrid grid,
            @Nonnull Map<String, PlotGrid.PlotCell> plotByRole,
            @Nonnull Set<PlotGrid.PlotCell> claimed,
            int minSpacingPlots,
            boolean centralExists) {

        List<PlotGrid.PlotCell> available = grid.availableAfterSpacing(claimed, minSpacingPlots);
        if (available.isEmpty()) return List.of();

        String near = b.near();
        return switch (near) {
            case "central" -> rankByDistanceTo(available, grid.centralCell(), grid);
            case "edge" -> {
                List<PlotGrid.PlotCell> edges = grid.edgeCells(claimed);
                List<PlotGrid.PlotCell> intersect = new ArrayList<>();
                Set<PlotGrid.PlotCell> availSet = new HashSet<>(available);
                for (PlotGrid.PlotCell e : edges) if (availSet.contains(e)) intersect.add(e);
                yield rankByDistanceTo(intersect, grid.centralCell(), grid);
            }
            case "anywhere" -> rankByDistanceTo(available, grid.centralCell(), grid);
            case "N", "NE", "E", "SE", "S", "SW", "W", "NW" -> {
                List<PlotGrid.PlotCell> inSector = grid.cellsInSector(near);
                List<PlotGrid.PlotCell> intersect = new ArrayList<>();
                Set<PlotGrid.PlotCell> availSet = new HashSet<>(available);
                for (PlotGrid.PlotCell c : inSector) if (availSet.contains(c)) intersect.add(c);
                // Closest-to-centre wins so "smithy NE" lands in the inner NE plot, not the edge.
                yield rankByDistanceTo(intersect, grid.centralCell(), grid);
            }
            default -> {
                // Role reference.
                PlotGrid.PlotCell ref = plotByRole.get(near);
                if (ref == null) {
                    // Either unknown role (forward ref or typo). Caller surfaces this via empty list.
                    yield List.of();
                }
                yield rankByDistanceTo(available, ref, grid);
            }
        };
    }

    /** Sort by Manhattan grid distance to {@code target} ascending; null target = no sort. */
    @Nonnull
    private static List<PlotGrid.PlotCell> rankByDistanceTo(@Nonnull List<PlotGrid.PlotCell> cells,
                                                            @Nullable PlotGrid.PlotCell target,
                                                            @Nonnull PlotGrid grid) {
        if (cells.isEmpty()) return cells;
        if (target == null) return cells;
        List<PlotGrid.PlotCell> out = new ArrayList<>(cells);
        out.sort(Comparator.comparingInt(c -> c.gridDistance(target)));
        return out;
    }

    @Nonnull
    private static String posStr(@Nonnull int[] xyz) {
        return "(" + xyz[0] + "," + xyz[1] + "," + xyz[2] + ")";
    }

    // ----- result envelopes --------------------------------------------------------------

    public record CompileResult(
            boolean ok,
            @Nullable CompiledVillage village,
            @Nonnull List<String> errors) {

        @Nonnull
        public static CompileResult success(@Nonnull CompiledVillage village) {
            return new CompileResult(true, village, List.of());
        }

        @Nonnull
        public static CompileResult failure(@Nonnull List<String> errors) {
            return new CompileResult(false, null, List.copyOf(errors));
        }
    }
}
