package com.codelabchaos.synthoverseer.tools.creator.village;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Converts between the wire shape (a {@code Map<String, Object>} parsed from JSON) and the
 * typed {@link VillagePlan} record. Used by {@code propose_village} (Story 4.16) to read
 * what the LLM authored as its tool-call arguments.
 *
 * <p>Throws {@link IllegalArgumentException} with a JSON-Pointer-style path (e.g.
 * {@code "/buildings/2/near: required string, got null"}) so the tool can pass the message
 * back to the LLM verbatim and the model gets a precise correction signal.
 *
 * <p>Parallel to {@code BuildingSpecJson} — same hand-written approach to keep the runtime
 * dependency-free and to centralise wire-shape quirks (snake_case vs camelCase, default
 * facing=central, default min_spacing=4) in one place.
 */
public final class VillagePlanJson {

    private VillagePlanJson() {}

    public static final int DEFAULT_MIN_SPACING = 4;

    @Nonnull
    public static VillagePlan fromMap(@Nonnull Map<String, Object> root) {
        Objects.requireNonNull(root, "args");
        return new VillagePlan(
                requireString(root, "name", ""),
                requireString(root, "intent", ""),
                styleThemeFromMap(requireObject(root, "style_theme", "")),
                requireIntArr3(root, "anchor_position", ""),
                requireInt(root, "approximate_radius", ""),
                centralFeatureFromMap(root.get("central_feature")),
                buildingsFromList(root.get("buildings"), "/buildings"),
                pathsFromMap(root.get("paths")));
    }

    @Nonnull
    private static VillagePlan.StyleTheme styleThemeFromMap(@Nonnull Map<String, Object> m) {
        return new VillagePlan.StyleTheme(
                requireString(m, "label", "/style_theme"),
                requireString(m, "description", "/style_theme"),
                requireStringList(m, "vibe_tags", "/style_theme"));
    }

    private static VillagePlan.CentralFeature centralFeatureFromMap(Object node) {
        if (node == null) return null;
        if (!(node instanceof Map<?, ?> obj)) {
            throw new IllegalArgumentException("/central_feature: expected object, got "
                    + classOf(node));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> typed = (Map<String, Object>) obj;
        VillagePlan.CentralKind kind = parseCentralKind(
                requireString(typed, "kind", "/central_feature"));
        String prefabRef = optionalString(typed, "prefab_ref");
        if (kind != VillagePlan.CentralKind.NONE && (prefabRef == null || prefabRef.isBlank())) {
            throw new IllegalArgumentException("/central_feature/prefab_ref: required when "
                    + "kind != none, got null/blank");
        }
        return new VillagePlan.CentralFeature(kind, prefabRef);
    }

    @Nonnull
    private static List<VillagePlan.Building> buildingsFromList(Object node, @Nonnull String pathBase) {
        if (!(node instanceof List<?> raw)) {
            throw new IllegalArgumentException(pathBase + ": required array, got "
                    + classOf(node));
        }
        if (raw.isEmpty()) {
            throw new IllegalArgumentException(pathBase + ": at least one building required");
        }
        List<VillagePlan.Building> out = new ArrayList<>(raw.size());
        for (int i = 0; i < raw.size(); i++) {
            Object item = raw.get(i);
            if (!(item instanceof Map<?, ?> obj)) {
                throw new IllegalArgumentException(pathBase + "/" + i
                        + ": expected object, got " + classOf(item));
            }
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) obj;
            String basePath = pathBase + "/" + i;
            String role = requireString(typed, "role", basePath);
            String prefabRef = requireString(typed, "prefab_ref", basePath);
            String near = requireString(typed, "near", basePath);
            VillagePlan.Facing facing = parseFacing(
                    typed.containsKey("facing") ? requireString(typed, "facing", basePath) : "central",
                    basePath + "/facing");
            int minSpacing = typed.containsKey("min_spacing")
                    ? requireInt(typed, "min_spacing", basePath)
                    : DEFAULT_MIN_SPACING;
            out.add(new VillagePlan.Building(role, prefabRef, near, facing, minSpacing));
        }
        return out;
    }

    private static VillagePlan.Paths pathsFromMap(Object node) {
        if (node == null) return null;
        if (!(node instanceof Map<?, ?> obj)) {
            throw new IllegalArgumentException("/paths: expected object, got " + classOf(node));
        }
        @SuppressWarnings("unchecked")
        Map<String, Object> typed = (Map<String, Object>) obj;
        VillagePlan.PathKind kind = parsePathKind(requireString(typed, "kind", "/paths"));
        String block = optionalString(typed, "block");
        if (kind == VillagePlan.PathKind.AUTO && (block == null || block.isBlank())) {
            throw new IllegalArgumentException("/paths/block: required when kind=auto, "
                    + "got null/blank");
        }
        return new VillagePlan.Paths(kind, block);
    }

    // ----- field accessors with JSON-Pointer error paths ----------------------------------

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
    private static int[] requireIntArr3(@Nonnull Map<String, Object> m, @Nonnull String key,
                                        @Nonnull String pathPrefix) {
        Object v = m.get(key);
        if (!(v instanceof List<?> raw) || raw.size() != 3) {
            throw new IllegalArgumentException(pathPrefix + "/" + key
                    + ": required [x, y, z] integer array, got " + classOf(v));
        }
        int[] out = new int[3];
        for (int i = 0; i < 3; i++) {
            Object item = raw.get(i);
            if (!(item instanceof Number n)) {
                throw new IllegalArgumentException(pathPrefix + "/" + key + "/" + i
                        + ": required integer, got " + classOf(item));
            }
            out[i] = n.intValue();
        }
        return out;
    }

    @Nonnull
    private static VillagePlan.CentralKind parseCentralKind(@Nonnull String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "well" -> VillagePlan.CentralKind.WELL;
            case "plaza" -> VillagePlan.CentralKind.PLAZA;
            case "monument" -> VillagePlan.CentralKind.MONUMENT;
            case "tree" -> VillagePlan.CentralKind.TREE;
            case "none" -> VillagePlan.CentralKind.NONE;
            default -> throw new IllegalArgumentException(
                    "/central_feature/kind: unknown '" + raw
                            + "', expected well|plaza|monument|tree|none");
        };
    }

    @Nonnull
    private static VillagePlan.PathKind parsePathKind(@Nonnull String raw) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "auto" -> VillagePlan.PathKind.AUTO;
            case "none" -> VillagePlan.PathKind.NONE;
            default -> throw new IllegalArgumentException(
                    "/paths/kind: unknown '" + raw + "', expected auto|none");
        };
    }

    @Nonnull
    private static VillagePlan.Facing parseFacing(@Nonnull String raw, @Nonnull String path) {
        return switch (raw.toLowerCase(Locale.ROOT)) {
            case "central" -> VillagePlan.Facing.CENTRAL;
            case "n" -> VillagePlan.Facing.N;
            case "ne" -> VillagePlan.Facing.NE;
            case "e" -> VillagePlan.Facing.E;
            case "se" -> VillagePlan.Facing.SE;
            case "s" -> VillagePlan.Facing.S;
            case "sw" -> VillagePlan.Facing.SW;
            case "w" -> VillagePlan.Facing.W;
            case "nw" -> VillagePlan.Facing.NW;
            default -> throw new IllegalArgumentException(path
                    + ": unknown facing '" + raw + "', expected central|N|NE|E|SE|S|SW|W|NW");
        };
    }

    @Nonnull
    private static String classOf(Object o) {
        return o == null ? "null" : o.getClass().getSimpleName();
    }
}
