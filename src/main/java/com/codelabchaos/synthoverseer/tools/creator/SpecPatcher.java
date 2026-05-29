package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Footprint;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Opening;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.OpeningType;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Roof;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Shape;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Style;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Wall;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Walls;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Apply a typed patch sequence to a {@link BuildingSpec}, returning a new spec — the
 * "make it taller, swap stone for wood, add a south window" engine for Story 4.7.
 *
 * <h2>Why typed patches over JSON Pointer / RFC 6902</h2>
 *
 * Generic JSON Pointer patches assume a mutable map model. Our spec is a typed record tree
 * with enum constraints on shape, opening type, wall direction. A loose JSON Patch lets the
 * LLM emit {@code {op:"replace", path:"/openings/2/wall", value:"up"}} which would deserialise
 * into garbage, materialise into garbage, and surface as a confusing error five steps later.
 * Typed patches with a small op vocabulary mean each op is a method with a narrow input
 * shape — invalid values fail at the patch boundary, not after the spec is partly mutated.
 *
 * <h2>v1 op vocabulary</h2>
 *
 * <ul>
 *   <li>{@code set} — generic field setter on a small allowlist of paths
 *       ({@code /height}, {@code /footprint/length}, {@code /footprint/width},
 *       {@code /walls/primary}, {@code /walls/accent}, {@code /floor},
 *       {@code /roof/shape}, {@code /roof/block}, {@code /roof/pitch_blocks},
 *       {@code /style/label}, {@code /style/description}). Anything else is rejected
 *       with the supported paths listed in the error.</li>
 *   <li>{@code add_opening} — append a new door or window. Same field shape as the schema's
 *       opening object.</li>
 *   <li>{@code remove_opening} — drop the opening matching {@code (wall, offset)}. The
 *       schema's "no two openings at the same wall+offset" convention means this is
 *       unambiguous; if it matches none, the patch fails with a descriptive error.</li>
 *   <li>{@code swap_block_role} — convenience for {@code set} on the four block-role
 *       fields ({@code walls.primary}, {@code walls.accent}, {@code floor},
 *       {@code roof.block}). Matches the LLM's likely phrasing ("swap stone for wood")
 *       better than the equivalent set on a path.</li>
 * </ul>
 *
 * Patches apply in order; if patch N fails, patches 0..N-1 have already mutated the working
 * copy but the caller's input is untouched (the entry point takes the original spec by value
 * and returns a new one; partial-application visibility is the caller's job to handle by
 * not committing the result on exception).
 *
 * <p>All failures throw {@link IllegalArgumentException} with a JSON-Pointer-style path
 * ({@code "/patches/2/value: required integer, got String"}) so the {@code revise_spec} tool
 * can pass the message verbatim back to the LLM.
 */
public final class SpecPatcher {

    private SpecPatcher() {}

    @Nonnull
    public static BuildingSpec apply(@Nonnull BuildingSpec spec,
                                     @Nonnull List<Map<String, Object>> patches) {
        BuildingSpec working = spec;
        for (int i = 0; i < patches.size(); i++) {
            try {
                working = applyOne(working, patches.get(i));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("/patches/" + i + e.getMessage());
            }
        }
        return working;
    }

    @Nonnull
    private static BuildingSpec applyOne(@Nonnull BuildingSpec spec,
                                         @Nonnull Map<String, Object> patch) {
        String op = requireString(patch, "op");
        return switch (op.toLowerCase(Locale.ROOT)) {
            case "set" -> applySet(spec, patch);
            case "add_opening" -> applyAddOpening(spec, patch);
            case "remove_opening" -> applyRemoveOpening(spec, patch);
            case "swap_block_role" -> applySwapBlockRole(spec, patch);
            default -> throw new IllegalArgumentException(
                    "/op: unknown op '" + op
                            + "', expected one of set|add_opening|remove_opening|swap_block_role");
        };
    }

    // ----- set ----------------------------------------------------------------------------

    @Nonnull
    private static BuildingSpec applySet(@Nonnull BuildingSpec spec,
                                         @Nonnull Map<String, Object> patch) {
        String path = requireString(patch, "path");
        Object value = patch.get("value");
        if (value == null) {
            throw new IllegalArgumentException("/value: required (cannot be null)");
        }
        return switch (path) {
            case "/height" -> spec.height() == expectInt(value, "value")
                    ? spec
                    : new BuildingSpec(spec.name(), spec.style(), spec.footprint(),
                            expectInt(value, "value"),
                            spec.walls(), spec.floor(), spec.roof(), spec.openings());
            case "/footprint/length" -> new BuildingSpec(spec.name(), spec.style(),
                    new Footprint(expectInt(value, "value"), spec.footprint().width()),
                    spec.height(), spec.walls(), spec.floor(), spec.roof(), spec.openings());
            case "/footprint/width" -> new BuildingSpec(spec.name(), spec.style(),
                    new Footprint(spec.footprint().length(), expectInt(value, "value")),
                    spec.height(), spec.walls(), spec.floor(), spec.roof(), spec.openings());
            case "/walls/primary" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(),
                    new Walls(expectString(value, "value"), spec.walls().accent()),
                    spec.floor(), spec.roof(), spec.openings());
            case "/walls/accent" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(),
                    new Walls(spec.walls().primary(), expectString(value, "value")),
                    spec.floor(), spec.roof(), spec.openings());
            case "/floor" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(), spec.walls(),
                    expectString(value, "value"),
                    spec.roof(), spec.openings());
            case "/roof/shape" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(), spec.walls(), spec.floor(),
                    new Roof(parseShape(expectString(value, "value")),
                            spec.roof().block(), spec.roof().pitchBlocks()),
                    spec.openings());
            case "/roof/block" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(), spec.walls(), spec.floor(),
                    new Roof(spec.roof().shape(), expectString(value, "value"),
                            spec.roof().pitchBlocks()),
                    spec.openings());
            case "/roof/pitch_blocks" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(), spec.walls(), spec.floor(),
                    new Roof(spec.roof().shape(), spec.roof().block(),
                            expectInt(value, "value")),
                    spec.openings());
            case "/style/label" -> new BuildingSpec(spec.name(),
                    new Style(expectString(value, "value"),
                            spec.style().description(), spec.style().vibeTags()),
                    spec.footprint(), spec.height(), spec.walls(), spec.floor(),
                    spec.roof(), spec.openings());
            case "/style/description" -> new BuildingSpec(spec.name(),
                    new Style(spec.style().label(),
                            expectString(value, "value"), spec.style().vibeTags()),
                    spec.footprint(), spec.height(), spec.walls(), spec.floor(),
                    spec.roof(), spec.openings());
            default -> throw new IllegalArgumentException(
                    "/path: unsupported path '" + path + "'. v1 set targets: "
                            + "/height, /footprint/length, /footprint/width, /walls/primary, "
                            + "/walls/accent, /floor, /roof/shape, /roof/block, "
                            + "/roof/pitch_blocks, /style/label, /style/description");
        };
    }

    // ----- add_opening / remove_opening ---------------------------------------------------

    @Nonnull
    private static BuildingSpec applyAddOpening(@Nonnull BuildingSpec spec,
                                                @Nonnull Map<String, Object> patch) {
        OpeningType type = parseOpeningType(requireString(patch, "type"));
        Wall wall = parseWall(requireString(patch, "wall"));
        int offset = expectInt(patch.get("offset"), "offset");
        int size = patch.containsKey("size") ? expectInt(patch.get("size"), "size") : 1;
        int yFromFloor = patch.containsKey("y_from_floor")
                ? expectInt(patch.get("y_from_floor"), "y_from_floor")
                : 0;
        String block = requireString(patch, "block");

        Opening added = new Opening(type, wall, offset, size, yFromFloor, block);
        List<Opening> out = new ArrayList<>(spec.openings().size() + 1);
        out.addAll(spec.openings());
        out.add(added);
        return withOpenings(spec, out);
    }

    @Nonnull
    private static BuildingSpec applyRemoveOpening(@Nonnull BuildingSpec spec,
                                                   @Nonnull Map<String, Object> patch) {
        Wall wall = parseWall(requireString(patch, "wall"));
        int offset = expectInt(patch.get("offset"), "offset");
        List<Opening> out = new ArrayList<>(spec.openings().size());
        boolean removed = false;
        for (Opening op : spec.openings()) {
            if (!removed && op.wall() == wall && op.offset() == offset) {
                removed = true;
                continue;
            }
            out.add(op);
        }
        if (!removed) {
            throw new IllegalArgumentException(
                    ": no opening matches wall=" + wall.name().toLowerCase(Locale.ROOT)
                            + " offset=" + offset);
        }
        return withOpenings(spec, out);
    }

    // ----- swap_block_role -----------------------------------------------------------------

    @Nonnull
    private static BuildingSpec applySwapBlockRole(@Nonnull BuildingSpec spec,
                                                   @Nonnull Map<String, Object> patch) {
        String role = requireString(patch, "role").toLowerCase(Locale.ROOT);
        String to = requireString(patch, "to");
        return switch (role) {
            case "walls.primary" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(),
                    new Walls(to, spec.walls().accent()),
                    spec.floor(), spec.roof(), spec.openings());
            case "walls.accent" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(),
                    new Walls(spec.walls().primary(), to),
                    spec.floor(), spec.roof(), spec.openings());
            case "floor" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(), spec.walls(), to,
                    spec.roof(), spec.openings());
            case "roof.block" -> new BuildingSpec(spec.name(), spec.style(),
                    spec.footprint(), spec.height(), spec.walls(), spec.floor(),
                    new Roof(spec.roof().shape(), to, spec.roof().pitchBlocks()),
                    spec.openings());
            default -> throw new IllegalArgumentException(
                    "/role: unsupported '" + role + "'. v1 roles: "
                            + "walls.primary, walls.accent, floor, roof.block");
        };
    }

    // ----- helpers ------------------------------------------------------------------------

    @Nonnull
    private static BuildingSpec withOpenings(@Nonnull BuildingSpec spec,
                                             @Nonnull List<Opening> openings) {
        return new BuildingSpec(spec.name(), spec.style(), spec.footprint(),
                spec.height(), spec.walls(), spec.floor(), spec.roof(), openings);
    }

    @Nonnull
    private static String requireString(@Nonnull Map<String, Object> m, @Nonnull String key) {
        Object v = m.get(key);
        if (!(v instanceof String s) || s.isEmpty()) {
            throw new IllegalArgumentException("/" + key + ": required string, got "
                    + classOf(v));
        }
        return s;
    }

    @Nonnull
    private static String expectString(Object v, @Nonnull String fieldName) {
        if (!(v instanceof String s) || s.isEmpty()) {
            throw new IllegalArgumentException("/" + fieldName + ": required string, got "
                    + classOf(v));
        }
        return s;
    }

    private static int expectInt(Object v, @Nonnull String fieldName) {
        if (v instanceof Number n) return n.intValue();
        throw new IllegalArgumentException("/" + fieldName + ": required integer, got "
                + classOf(v));
    }

    @Nonnull
    private static Shape parseShape(@Nonnull String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "flat" -> Shape.FLAT;
            case "gabled" -> Shape.GABLED;
            default -> throw new IllegalArgumentException(
                    "/value: unknown shape '" + raw + "', expected flat|gabled");
        };
    }

    @Nonnull
    private static OpeningType parseOpeningType(@Nonnull String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "door" -> OpeningType.DOOR;
            case "window" -> OpeningType.WINDOW;
            default -> throw new IllegalArgumentException(
                    "/type: unknown opening type '" + raw + "', expected door|window");
        };
    }

    @Nonnull
    private static Wall parseWall(@Nonnull String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> Wall.NORTH;
            case "south" -> Wall.SOUTH;
            case "east" -> Wall.EAST;
            case "west" -> Wall.WEST;
            default -> throw new IllegalArgumentException(
                    "/wall: unknown direction '" + raw + "', expected north|south|east|west");
        };
    }

    @Nonnull
    private static String classOf(Object o) {
        return o == null ? "null" : o.getClass().getSimpleName();
    }
}
