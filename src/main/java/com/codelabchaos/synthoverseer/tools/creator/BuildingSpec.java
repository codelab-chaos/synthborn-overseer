package com.codelabchaos.synthoverseer.tools.creator;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Objects;

/**
 * Typed mirror of the BuildingSpec v1 JSON schema at
 * {@code src/main/resources/synthoverseer/specs/building-spec.v1.json}. The LLM authors a
 * spec as JSON; the propose_building tool (Story 4.5) deserialises it into this record;
 * {@link SpecCompiler} consumes it.
 *
 * <p>This is intentionally a pure data record with compact-constructor guards that mirror
 * the schema's hard rejections — defence in depth so a deserialiser bug or a hand-built
 * test spec can't slip an invalid shape past the compiler.
 *
 * <h2>Conventions (also documented on {@link SpecCompiler})</h2>
 *
 * <ul>
 *   <li>{@link Footprint#length} runs along {@code +X} (east). {@link Footprint#width} runs
 *       along {@code +Z} (south).</li>
 *   <li>Walls: {@code north} = {@code -Z} face (at {@code z=originZ}); {@code south} =
 *       {@code +Z} face; {@code west} = {@code -X}; {@code east} = {@code +X}.</li>
 *   <li>{@link Opening#offset} is the position along the wall measured from the wall's
 *       lowest-coordinate corner (same as the schema description).</li>
 *   <li>{@link Opening#yFromFloor} is the vertical offset of the opening's lowest row above
 *       the floor — so {@code y_from_floor=0} cuts the first wall row (typical for doors).</li>
 * </ul>
 *
 * Schema-side caps that aren't re-enforced here (the schema validator catches them upstream):
 * footprint bounds 2..7, height 2..6, vibe_tags enum, opening counts (≤ 2 doors / ≤ 4 windows).
 * The compact constructors only catch the things that would cause downstream geometric chaos.
 */
public record BuildingSpec(
        @Nonnull String name,
        @Nonnull Style style,
        @Nonnull Footprint footprint,
        int height,
        @Nonnull Walls walls,
        @Nonnull String floor,
        @Nonnull Roof roof,
        @Nonnull List<Opening> openings) {

    public BuildingSpec {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(style, "style");
        Objects.requireNonNull(footprint, "footprint");
        Objects.requireNonNull(walls, "walls");
        Objects.requireNonNull(floor, "floor");
        Objects.requireNonNull(roof, "roof");
        Objects.requireNonNull(openings, "openings");
        openings = List.copyOf(openings);
    }

    public enum Shape { FLAT, GABLED }

    public enum OpeningType { DOOR, WINDOW }

    public enum Wall {
        NORTH, SOUTH, EAST, WEST;

        /** True for walls running along the X axis (north + south). */
        public boolean runsAlongX() {
            return this == NORTH || this == SOUTH;
        }
    }

    public record Style(
            @Nonnull String label,
            @Nonnull String description,
            @Nonnull List<String> vibeTags) {

        public Style {
            Objects.requireNonNull(label, "style.label");
            Objects.requireNonNull(description, "style.description");
            Objects.requireNonNull(vibeTags, "style.vibe_tags");
            vibeTags = List.copyOf(vibeTags);
        }
    }

    public record Footprint(int length, int width) {
    }

    public record Walls(@Nonnull String primary, @Nullable String accent) {

        public Walls {
            Objects.requireNonNull(primary, "walls.primary");
        }
    }

    public record Roof(@Nonnull Shape shape, @Nonnull String block, int pitchBlocks) {

        public Roof {
            Objects.requireNonNull(shape, "roof.shape");
            Objects.requireNonNull(block, "roof.block");
        }
    }

    public record Opening(
            @Nonnull OpeningType type,
            @Nonnull Wall wall,
            int offset,
            int size,
            int yFromFloor,
            @Nonnull String block) {

        public Opening {
            Objects.requireNonNull(type, "opening.type");
            Objects.requireNonNull(wall, "opening.wall");
            Objects.requireNonNull(block, "opening.block");
            if (size < 1) size = 1;     // schema default
        }
    }
}
