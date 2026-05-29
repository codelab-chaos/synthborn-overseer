package com.codelabchaos.synthoverseer.tools.creator.village;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;

/**
 * Output of {@link VillagePlanCompiler#compile}. Carries the original plan plus every
 * concrete placement decision the compiler made — central feature, building plots, the
 * underlying grid (so 4.15's path router can A* over it) and any warnings.
 *
 * <p>Equivalent to the {@code List<BlockPlacement>} that the single-building
 * {@code SpecCompiler} returns, just one altitude up: instead of (x, y, z, blockId), the
 * unit is (role, prefab_ref, world_origin, rotation) which Story 4.16's
 * {@code materialize_village} then dispatches as N {@code place_prefab}-equivalent calls.
 */
public record CompiledVillage(
        @Nonnull VillagePlan plan,
        @Nullable Placement centralFeature,
        @Nonnull List<Placement> buildings,
        @Nonnull PlotGrid grid,
        @Nonnull List<String> warnings) {

    public CompiledVillage {
        Objects.requireNonNull(plan, "plan");
        Objects.requireNonNull(buildings, "buildings");
        Objects.requireNonNull(grid, "grid");
        Objects.requireNonNull(warnings, "warnings");
        buildings = List.copyOf(buildings);
        warnings = List.copyOf(warnings);
    }

    /** Role string the compiler emits for the central-feature placement. Distinguishes it from user-authored roles. */
    public static final String CENTRAL_ROLE = "<central>";

    /**
     * One concrete placement decision — what to place, where, at what rotation, with a
     * back-reference to the plot cell so 4.15's path router has the bounding-box info it
     * needs to avoid building footprints when routing paths.
     */
    public record Placement(
            @Nonnull String role,
            @Nonnull String prefabRef,
            @Nonnull int[] worldOrigin,
            int rotationDegrees,
            @Nonnull PlotGrid.PlotCell plotCell) {

        public Placement {
            Objects.requireNonNull(role, "placement.role");
            Objects.requireNonNull(prefabRef, "placement.prefabRef");
            Objects.requireNonNull(worldOrigin, "placement.worldOrigin");
            Objects.requireNonNull(plotCell, "placement.plotCell");
            if (worldOrigin.length != 3) {
                throw new IllegalArgumentException("worldOrigin must be [x,y,z]; got "
                        + worldOrigin.length + " ints");
            }
        }

        /** Total placements including central feature is N + (0 or 1). */
        public boolean isCentralFeature() {
            return CENTRAL_ROLE.equals(role);
        }
    }

    /** Convenience: how many actual placements will be materialised (buildings + central). */
    public int placementCount() {
        return buildings.size() + (centralFeature != null ? 1 : 0);
    }
}
