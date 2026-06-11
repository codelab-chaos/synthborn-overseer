package com.codelabchaos.synthoverseer.tools.creator.village;

import javax.annotation.Nonnull;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/** Shared visual vocabulary for village planning markers. */
public final class VillageMarkerStyles {

    private VillageMarkerStyles() {}

    public record Style(@Nonnull String type, @Nonnull String category,
                        @Nonnull String color, @Nonnull String block) {
        @Nonnull
        public Map<String, Object> toMap() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("type", type);
            out.put("category", category);
            out.put("color", color);
            out.put("block", block);
            return out;
        }
    }

    @Nonnull public static final Style CENTER =
            new Style("village center", "center", "white", "Build_Lightsource_White");
    @Nonnull public static final Style PATH =
            new Style("main path", "path", "yellow_light", "Build_Lightsource_YellowLight");
    @Nonnull public static final Style LIGHTPOST =
            new Style("lightpost", "lightpost", "yellow", "Build_Lightsource_Yellow");
    @Nonnull public static final Style COTTAGE =
            new Style("cottage", "building", "cyan", "Build_Lightsource_Cyan");
    @Nonnull public static final Style WORKSHOP =
            new Style("workshop", "building", "orange", "Build_Lightsource_Orange");
    @Nonnull public static final Style STOREHOUSE =
            new Style("storehouse", "building", "blue", "Build_Lightsource_Blue");
    @Nonnull public static final Style WATCHTOWER =
            new Style("watchtower", "building", "pink", "Build_Lightsource_Pink");
    @Nonnull public static final Style SHRINE =
            new Style("shrine", "building", "white", "Build_Lightsource_White");

    @Nonnull
    public static Style forType(@Nonnull String type) {
        return switch (normalize(type)) {
            case "center", "village_center" -> CENTER;
            case "path", "main_path", "cross_path" -> PATH;
            case "lamp", "street_lamp", "streetlamp", "lightpost" -> LIGHTPOST;
            case "workshop", "smithy", "craft" -> WORKSHOP;
            case "storehouse", "storage", "warehouse", "barn" -> STOREHOUSE;
            case "watchtower", "tower", "guard_tower" -> WATCHTOWER;
            case "shrine", "well", "central_feature" -> SHRINE;
            case "cottage", "house", "dwelling" -> COTTAGE;
            default -> COTTAGE;
        };
    }

    @Nonnull
    public static Map<String, Object> legend() {
        Map<String, Object> out = new LinkedHashMap<>();
        for (Style style : new Style[]{CENTER, PATH, LIGHTPOST, COTTAGE, WORKSHOP, STOREHOUSE, WATCHTOWER, SHRINE}) {
            out.put(normalize(style.type()), style.toMap());
        }
        return out;
    }

    @Nonnull
    private static String normalize(@Nonnull String s) {
        String key = s.trim().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        return key.replaceAll("^_+|_+$", "");
    }
}
