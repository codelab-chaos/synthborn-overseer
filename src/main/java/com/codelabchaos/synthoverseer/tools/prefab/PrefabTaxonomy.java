package com.codelabchaos.synthoverseer.tools.prefab;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class PrefabTaxonomy {

    private PrefabTaxonomy() {}

    record Tags(@Nonnull String safety, @Nonnull List<String> roles, @Nonnull List<String> themes) {}

    @Nonnull
    static Tags classify(@Nonnull PrefabCatalog.Entry e) {
        String text = searchableText(e);
        String safety = safety(text, e.category());
        Set<String> roles = new LinkedHashSet<>();
        Set<String> themes = new LinkedHashSet<>();

        addRole(roles, text, "dwelling", "house", "cottage", "hut", "home", "shack", "cabin");
        addRole(roles, text, "central_feature", "well", "fountain", "plaza", "statue", "shrine");
        addRole(roles, text, "farm", "farm", "barn", "stable", "chicken", "crop", "field", "silo");
        addRole(roles, text, "craft", "smith", "forge", "workshop", "kiln", "mill");
        addRole(roles, text, "commerce", "store", "shop", "market", "stall", "tavern", "inn");
        addRole(roles, text, "defense", "watch", "tower", "wall", "gate", "barricade", "fort");
        addRole(roles, text, "infrastructure", "road", "path", "bridge", "stair", "stairs", "dock", "pier");
        addRole(roles, text, "waterfront", "dock", "pier", "boat", "fishing", "fish", "water");
        addRole(roles, text, "camp", "camp", "tent", "bedroll", "firepit");
        addRole(roles, text, "nature_detail", "tree", "bush", "plant", "rock", "mushroom", "flower");
        addRole(roles, text, "adventure_site", "dungeon", "crypt", "cave", "mine", "mineshaft", "ruin", "lair");
        addRole(roles, text, "hazard", "trap", "spike", "warning", "lava", "poison");

        addTheme(themes, text, "grasslands", "grassland", "grasslands", "plains", "meadow");
        addTheme(themes, text, "forest", "forest", "woods", "woodland", "oak", "pine", "fir", "wisteria");
        addTheme(themes, text, "arid", "arid", "desert", "sand", "cactus", "cacti");
        addTheme(themes, text, "winter", "winter", "snow", "ice", "frost", "yeti");
        addTheme(themes, text, "jungle", "jungle", "lush");
        addTheme(themes, text, "swamp", "swamp", "bog", "mire");
        addTheme(themes, text, "coastal", "coast", "ocean", "sea", "coral", "kelp", "dock", "pier");
        addTheme(themes, text, "underground", "cave", "crypt", "dungeon", "mine", "mineshaft");
        addTheme(themes, text, "npc_faction", "npc", "trork", "outlander", "yeti", "scarak");
        addTheme(themes, text, "stone", "stone", "brick", "quartzite", "cobble", "slate");
        addTheme(themes, text, "wood", "wood", "timber", "log", "plank", "oak", "pine", "fir");

        return new Tags(safety, List.copyOf(roles), List.copyOf(themes));
    }

    static boolean matchesSafety(@Nonnull Tags tags, String wanted) {
        if (wanted == null || wanted.isBlank() || "any".equalsIgnoreCase(wanted)) return true;
        return tags.safety().equalsIgnoreCase(wanted.trim());
    }

    static boolean matchesRole(@Nonnull Tags tags, String wanted) {
        if (wanted == null || wanted.isBlank()) return true;
        return contains(tags.roles(), wanted);
    }

    static boolean matchesTheme(@Nonnull Tags tags, String wanted) {
        if (wanted == null || wanted.isBlank()) return true;
        return contains(tags.themes(), wanted);
    }

    private static boolean contains(@Nonnull List<String> values, @Nonnull String wanted) {
        String needle = wanted.trim().toLowerCase(Locale.ROOT);
        for (String value : values) {
            String v = value.toLowerCase(Locale.ROOT);
            if (v.equals(needle) || v.contains(needle) || needle.contains(v)) return true;
        }
        return false;
    }

    @Nonnull
    private static String safety(@Nonnull String text, @Nonnull String category) {
        String cat = category.toLowerCase(Locale.ROOT);
        if (cat.equals("dungeon") || cat.equals("mineshaft") || cat.equals("mineshaft_drift")) {
            return "dangerous";
        }
        if (hasAny(text, "trap", "crypt", "lair", "hive", "scarak", "trork", "outlander", "yeti",
                "warning", "spike", "barricade", "watchtower")) {
            return "dangerous";
        }
        if (cat.equals("cave") || hasAny(text, "ruin", "camp", "watch", "tower", "fort", "mine")) {
            return "mixed";
        }
        if (cat.equals("trees") || cat.equals("plants") || cat.equals("rock_formations")
                || hasAny(text, "house", "cottage", "farm", "barn", "well", "market", "shop",
                "store", "bridge", "dock", "garden", "spawn")) {
            return "peaceful";
        }
        return "mixed";
    }

    private static void addRole(@Nonnull Set<String> roles, @Nonnull String text,
                                @Nonnull String role, @Nonnull String... needles) {
        if (hasAny(text, needles)) roles.add(role);
    }

    private static void addTheme(@Nonnull Set<String> themes, @Nonnull String text,
                                 @Nonnull String theme, @Nonnull String... needles) {
        if (hasAny(text, needles)) themes.add(theme);
    }

    private static boolean hasAny(@Nonnull String text, @Nonnull String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) return true;
        }
        return false;
    }

    @Nonnull
    private static String searchableText(@Nonnull PrefabCatalog.Entry e) {
        List<String> parts = new ArrayList<>();
        parts.add(e.id());
        parts.add(e.category());
        parts.add(e.subcategory());
        for (PrefabCatalog.TopBlock topBlock : e.topBlocks()) {
            parts.add(topBlock.name());
        }
        return String.join(" ", parts).toLowerCase(Locale.ROOT);
    }
}
