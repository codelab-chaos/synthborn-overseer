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
import java.util.Objects;

/**
 * Converts between the wire shape (a {@code Map<String, Object>} parsed from JSON) and the
 * typed {@link BuildingSpec} record. Used by {@link ProposeBuildingTool} to read what the LLM
 * authored as its tool-call arguments.
 *
 * <p>Throws {@link IllegalArgumentException} with a JSON-Pointer-style path
 * (e.g. {@code "/openings/0/wall: unknown enum 'up'"}) so the tool can pass the message back
 * to the LLM verbatim and the model gets a precise correction signal.
 *
 * <p>This is hand-written rather than reflection-driven so we keep two helpful properties:
 * (1) no runtime dependency on a JSON-binding library, and (2) the conversion is the single
 * place where wire-shape quirks (snake_case vs camelCase, default size=1, etc.) get
 * normalised, instead of leaking into the typed model.
 */
public final class BuildingSpecJson {

    private BuildingSpecJson() {}

    @Nonnull
    public static BuildingSpec fromMap(@Nonnull Map<String, Object> root) {
        Objects.requireNonNull(root, "args");
        return new BuildingSpec(
                requireString(root, "name", ""),
                styleFromMap(requireObject(root, "style", "")),
                footprintFromMap(requireObject(root, "footprint", "")),
                requireInt(root, "height", ""),
                wallsFromMap(requireObject(root, "walls", "")),
                requireString(root, "floor", ""),
                roofFromMap(requireObject(root, "roof", "")),
                openingsFromList(root.get("openings"), "/openings"));
    }

    @Nonnull
    private static Style styleFromMap(@Nonnull Map<String, Object> m) {
        return new Style(
                requireString(m, "label", "/style"),
                requireString(m, "description", "/style"),
                requireStringList(m, "vibe_tags", "/style"));
    }

    @Nonnull
    private static Footprint footprintFromMap(@Nonnull Map<String, Object> m) {
        return new Footprint(
                requireInt(m, "length", "/footprint"),
                requireInt(m, "width", "/footprint"));
    }

    @Nonnull
    private static Walls wallsFromMap(@Nonnull Map<String, Object> m) {
        return new Walls(
                requireString(m, "primary", "/walls"),
                optionalString(m, "accent"));
    }

    @Nonnull
    private static Roof roofFromMap(@Nonnull Map<String, Object> m) {
        Shape shape = parseShape(requireString(m, "shape", "/roof"), "/roof/shape");
        String block = requireString(m, "block", "/roof");
        // pitch_blocks is required for gabled, optional otherwise — schema enforces this via
        // allOf; here we just pass through with a 0 default for flat to keep the typed record
        // simple. SpecCompiler ignores it for FLAT.
        int pitch = optionalInt(m, "pitch_blocks", 0);
        return new Roof(shape, block, pitch);
    }

    @Nonnull
    private static List<Opening> openingsFromList(Object node, @Nonnull String pathBase) {
        if (node == null) return List.of();
        if (!(node instanceof List<?> raw)) {
            throw new IllegalArgumentException(pathBase + ": expected array, got "
                    + classOf(node));
        }
        List<Opening> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            if (!(item instanceof Map<?, ?> obj)) {
                throw new IllegalArgumentException(pathBase + "/" + i
                        + ": expected object, got " + classOf(item));
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) obj;
            String openingPath = pathBase + "/" + i;
            OpeningType type = parseOpeningType(requireString(typed, "type", openingPath),
                    openingPath + "/type");
            Wall wall = parseWall(requireString(typed, "wall", openingPath),
                    openingPath + "/wall");
            int offset = requireInt(typed, "offset", openingPath);
            int size = optionalInt(typed, "size", 1);
            int yFromFloor = optionalInt(typed, "y_from_floor", 0);
            String block = requireString(typed, "block", openingPath);
            out.add(new Opening(type, wall, offset, size, yFromFloor, block));
        }
        return out;
    }

    /**
     * Render a BuildingSpec back to a compact JSON object. Used so the tool can echo what
     * was successfully authored without depending on a JSON-binding library.
     */
    @Nonnull
    public static String toJson(@Nonnull BuildingSpec spec) {
        StringBuilder b = new StringBuilder(512);
        b.append('{');
        b.append("\"name\":\"").append(esc(spec.name())).append('"');
        b.append(",\"style\":{");
        b.append("\"label\":\"").append(esc(spec.style().label())).append('"');
        b.append(",\"description\":\"").append(esc(spec.style().description())).append('"');
        b.append(",\"vibe_tags\":[");
        for (int i = 0; i < spec.style().vibeTags().size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(esc(spec.style().vibeTags().get(i))).append('"');
        }
        b.append("]},");
        b.append("\"footprint\":{\"length\":").append(spec.footprint().length())
                .append(",\"width\":").append(spec.footprint().width()).append("},");
        b.append("\"height\":").append(spec.height()).append(',');
        b.append("\"walls\":{\"primary\":\"").append(esc(spec.walls().primary())).append('"');
        if (spec.walls().accent() != null) {
            b.append(",\"accent\":\"").append(esc(spec.walls().accent())).append('"');
        }
        b.append("},");
        b.append("\"floor\":\"").append(esc(spec.floor())).append("\",");
        b.append("\"roof\":{\"shape\":\"").append(spec.roof().shape().name().toLowerCase(Locale.ROOT))
                .append("\",\"block\":\"").append(esc(spec.roof().block())).append('"');
        if (spec.roof().shape() == Shape.GABLED) {
            b.append(",\"pitch_blocks\":").append(spec.roof().pitchBlocks());
        }
        b.append("},");
        b.append("\"openings\":[");
        for (int i = 0; i < spec.openings().size(); i++) {
            Opening op = spec.openings().get(i);
            if (i > 0) b.append(',');
            b.append("{\"type\":\"").append(op.type().name().toLowerCase(Locale.ROOT)).append('"');
            b.append(",\"wall\":\"").append(op.wall().name().toLowerCase(Locale.ROOT)).append('"');
            b.append(",\"offset\":").append(op.offset());
            b.append(",\"size\":").append(op.size());
            b.append(",\"y_from_floor\":").append(op.yFromFloor());
            b.append(",\"block\":\"").append(esc(op.block())).append("\"}");
        }
        b.append("]}");
        return b.toString();
    }

    // ----- field accessors with JSON-Pointer error paths -----

    @Nonnull
    private static String requireString(@Nonnull Map<String, Object> m, @Nonnull String key,
                                        @Nonnull String pathPrefix) {
        Object v = m.get(key);
        if (!(v instanceof String s) || s.isEmpty()) {
            throw new IllegalArgumentException(pathPrefix + "/" + key
                    + ": required string, got " + classOf(v));
        }
        return s;
    }

    private static String optionalString(@Nonnull Map<String, Object> m, @Nonnull String key) {
        Object v = m.get(key);
        return v instanceof String s && !s.isEmpty() ? s : null;
    }

    private static int requireInt(@Nonnull Map<String, Object> m, @Nonnull String key,
                                  @Nonnull String pathPrefix) {
        Object v = m.get(key);
        if (v instanceof Number n) return n.intValue();
        throw new IllegalArgumentException(pathPrefix + "/" + key
                + ": required integer, got " + classOf(v));
    }

    private static int optionalInt(@Nonnull Map<String, Object> m, @Nonnull String key,
                                   int fallback) {
        Object v = m.get(key);
        return v instanceof Number n ? n.intValue() : fallback;
    }

    @Nonnull
    @SuppressWarnings("unchecked")
    private static Map<String, Object> requireObject(@Nonnull Map<String, Object> m,
                                                     @Nonnull String key,
                                                     @Nonnull String pathPrefix) {
        Object v = m.get(key);
        if (!(v instanceof Map<?, ?> obj)) {
            throw new IllegalArgumentException(pathPrefix + "/" + key
                    + ": required object, got " + classOf(v));
        }
        return (Map<String, Object>) obj;
    }

    @Nonnull
    private static List<String> requireStringList(@Nonnull Map<String, Object> m,
                                                  @Nonnull String key,
                                                  @Nonnull String pathPrefix) {
        Object v = m.get(key);
        if (!(v instanceof List<?> raw)) {
            throw new IllegalArgumentException(pathPrefix + "/" + key
                    + ": required array, got " + classOf(v));
        }
        List<String> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            if (!(item instanceof String s)) {
                throw new IllegalArgumentException(pathPrefix + "/" + key + "/" + i
                        + ": required string, got " + classOf(item));
            }
            out.add(s);
        }
        return out;
    }

    @Nonnull
    private static Shape parseShape(@Nonnull String raw, @Nonnull String path) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "flat" -> Shape.FLAT;
            case "gabled" -> Shape.GABLED;
            default -> throw new IllegalArgumentException(path + ": unknown enum '"
                    + raw + "', expected flat|gabled");
        };
    }

    @Nonnull
    private static OpeningType parseOpeningType(@Nonnull String raw, @Nonnull String path) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "door" -> OpeningType.DOOR;
            case "window" -> OpeningType.WINDOW;
            default -> throw new IllegalArgumentException(path + ": unknown enum '"
                    + raw + "', expected door|window");
        };
    }

    @Nonnull
    private static Wall parseWall(@Nonnull String raw, @Nonnull String path) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "north" -> Wall.NORTH;
            case "south" -> Wall.SOUTH;
            case "east" -> Wall.EAST;
            case "west" -> Wall.WEST;
            default -> throw new IllegalArgumentException(path + ": unknown enum '"
                    + raw + "', expected north|south|east|west");
        };
    }

    @Nonnull
    private static String classOf(Object o) {
        return o == null ? "null" : o.getClass().getSimpleName();
    }

    @Nonnull
    private static String esc(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n', '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
