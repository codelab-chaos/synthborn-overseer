package com.codelabchaos.synthoverseer.tools.creator.village;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;

/**
 * Typed mirror of the {@code village-plan.v1.json} schema (Story 4.12). The LLM authors
 * this as JSON; {@link VillagePlanJson#fromMap(java.util.Map)} deserialises it;
 * {@link VillagePlanCompiler} consumes it.
 *
 * <h2>Conventions (also documented on {@link VillagePlanCompiler})</h2>
 *
 * <ul>
 *   <li>{@link #anchorPosition} is the village's centre in world space; {@code y} is
 *       informational (plot Y comes from per-cell terrain).</li>
 *   <li>{@link #approximateRadius} is the half-side of the village's square footprint;
 *       passes straight through to {@code scan_terrain}.</li>
 *   <li>{@link Building#near} is freeform: one of {@code central|edge|anywhere|N..NW}
 *       OR a snake_case role reference. The compiler validates role refs against the
 *       buildings list at compile time and surfaces unresolved refs as structured errors.</li>
 *   <li>{@link Building#facing} defaults to {@code "central"} (toward the central feature);
 *       v1 compiler does not actually rotate prefabs — facing is preserved on the record
 *       but {@code rotationDegrees} on the compiled placement stays at 0. Rotation
 *       deferred to v2 (same trade-off as Story 4.6 materialize_building).</li>
 * </ul>
 */
public record VillagePlan(
        @Nonnull String name,
        @Nonnull String intent,
        @Nonnull StyleTheme styleTheme,
        @Nonnull int[] anchorPosition,
        int approximateRadius,
        @Nullable CentralFeature centralFeature,
        @Nonnull List<Building> buildings,
        @Nullable Paths paths) {

    public VillagePlan {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(intent, "intent");
        Objects.requireNonNull(styleTheme, "styleTheme");
        Objects.requireNonNull(anchorPosition, "anchorPosition");
        Objects.requireNonNull(buildings, "buildings");
        if (anchorPosition.length != 3) {
            throw new IllegalArgumentException("anchorPosition must be [x,y,z]; got "
                    + anchorPosition.length + " ints");
        }
        buildings = List.copyOf(buildings);
    }

    public enum CentralKind { WELL, PLAZA, MONUMENT, TREE, NONE }

    public enum PathKind { AUTO, NONE }

    public enum Facing { CENTRAL, N, NE, E, SE, S, SW, W, NW }

    public record StyleTheme(
            @Nonnull String label,
            @Nonnull String description,
            @Nonnull List<String> vibeTags) {

        public StyleTheme {
            Objects.requireNonNull(label, "styleTheme.label");
            Objects.requireNonNull(description, "styleTheme.description");
            Objects.requireNonNull(vibeTags, "styleTheme.vibe_tags");
            vibeTags = List.copyOf(vibeTags);
        }
    }

    public record CentralFeature(@Nonnull CentralKind kind, @Nullable String prefabRef) {

        public CentralFeature {
            Objects.requireNonNull(kind, "centralFeature.kind");
            // Schema's conditional allOf already enforced "prefabRef required when kind != none";
            // the typed record keeps it nullable so kind=NONE doesn't need a phantom string.
        }

        public boolean isNone() { return kind == CentralKind.NONE; }
    }

    public record Building(
            @Nonnull String role,
            @Nonnull String prefabRef,
            @Nonnull String near,
            @Nonnull Facing facing,
            int minSpacing) {

        public Building {
            Objects.requireNonNull(role, "building.role");
            Objects.requireNonNull(prefabRef, "building.prefab_ref");
            Objects.requireNonNull(near, "building.near");
            Objects.requireNonNull(facing, "building.facing");
        }
    }

    public record Paths(@Nonnull PathKind kind, @Nullable String block) {

        public Paths {
            Objects.requireNonNull(kind, "paths.kind");
            // Schema's conditional allOf already enforced "block required when kind=auto".
        }
    }
}
