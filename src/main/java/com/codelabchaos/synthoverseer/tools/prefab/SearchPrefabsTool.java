package com.codelabchaos.synthoverseer.tools.prefab;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Search the bundled Hytale prefab catalog (7,800+ entries). The LLM uses this to pick a
 * prefab id to feed into {@code place_prefab} rather than guessing paths.
 *
 * <p>Filters are AND-combined. All optional; an empty filter set returns the first
 * {@code limit} entries (use this sparingly — the catalog is large).
 *
 * <p>Result shape:
 * <pre>{@code
 * {
 *   "total": 7825,
 *   "matched": 142,
 *   "shown": 30,
 *   "results": [
 *     {
 *       "id": "Trees/Oak/Oak_Tree_01",
 *       "category": "Trees",
 *       "subcategory": "Oak",
 *       "footprint_size": [5, 8, 5],
 *       "block_count": 42,
 *       "safety": "peaceful",
 *       "roles": ["nature_detail"],
 *       "theme_tags": ["forest", "wood"],
 *       "top_blocks": ["BlockWoodOakLog", "BlockLeavesOak"]
 *     }
 *   ]
 * }
 * }</pre>
 */
public final class SearchPrefabsTool implements Tool {

    public static final String NAME = "search_prefabs";

    private static final int DEFAULT_LIMIT = 25;
    private static final int HARD_MAX_LIMIT = 100;
    private static final String CATEGORY_GUIDE =
            "Use exact top-level category names for category: Trees, Plants, Rock_Formations, "
                    + "Monuments, Dungeon, Cave, Mineshaft, Mineshaft_Drift, Npc, Spawn. "
                    + "Use subcategory_substring for path details inside a category, e.g. "
                    + "'Incidental/Grasslands', 'Oak', 'Wisteria', 'Crypt', 'Scarak', "
                    + "'Formations/Rock_Stone'.";

    private static final String DESCRIPTION =
            "Search the bundled Hytale prefab catalog (~7,800 entries shipped with the game). "
                    + "Returns ids you can feed into place_prefab. All filters are optional and "
                    + "AND-combined. " + CATEGORY_GUIDE + " Use name_substring to fuzzy-match "
                    + "the full prefab path, contains_block to find prefabs that use a specific "
                    + "block id (e.g. 'BlockWoodOakLog'), and footprint caps to limit size. "
                    + "If a search returns too many results, add category/subcategory/size; if "
                    + "it returns zero, relax subcategory first, then category. Default limit is "
                    + DEFAULT_LIMIT + ". Use safety, role, and theme for creator-mode settlement "
                    + "lookups such as peaceful cottages, dangerous ruins, farm buildings, or "
                    + "forest/grasslands/underground prefabs.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"category\":{\"type\":\"string\",\"description\":\"Top-level category, "
                    + "case-insensitive exact match. Known useful categories: Trees, Plants, "
                    + "Rock_Formations, Monuments, Dungeon, Cave, Mineshaft, Mineshaft_Drift, "
                    + "Npc, Spawn. Use no category when exploring broadly.\"},"
                    + "\"subcategory_substring\":{\"type\":\"string\",\"description\":\"Substring "
                    + "match against the remaining path inside category. Examples: Oak, "
                    + "Wisteria, Incidental/Grasslands, Houses, Camps, Crypt, Scarak, "
                    + "Formations/Rock_Stone. Use after category to narrow intent.\"},"
                    + "\"name_substring\":{\"type\":\"string\",\"description\":\"Substring match "
                    + "against the full prefab id/path (case-insensitive).\"},"
                    + "\"contains_block\":{\"type\":\"string\",\"description\":\"Only return "
                    + "prefabs whose top blocks include this block id (case-insensitive substring "
                    + "match against the top-5 block names).\"},"
                    + "\"safety\":{\"type\":\"string\",\"enum\":[\"peaceful\",\"mixed\","
                    + "\"dangerous\",\"any\"],\"description\":\"Heuristic safety category. "
                    + "Use peaceful for creator villages, dangerous for encounter/dungeon "
                    + "content, mixed when either is acceptable.\"},"
                    + "\"role\":{\"type\":\"string\",\"description\":\"Heuristic settlement role "
                    + "filter. Useful values include dwelling, central_feature, farm, craft, "
                    + "commerce, defense, infrastructure, waterfront, camp, nature_detail, "
                    + "adventure_site, hazard.\"},"
                    + "\"theme\":{\"type\":\"string\",\"description\":\"Heuristic theme tag "
                    + "filter. Useful values include grasslands, forest, arid, winter, jungle, "
                    + "swamp, coastal, underground, npc_faction, stone, wood.\"},"
                    + "\"max_width\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Max "
                    + "footprint X size.\"},"
                    + "\"max_height\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Max "
                    + "footprint Y size.\"},"
                    + "\"max_depth\":{\"type\":\"integer\",\"minimum\":1,\"description\":\"Max "
                    + "footprint Z size.\"},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_LIMIT
                    + ",\"description\":\"Max results to return (default " + DEFAULT_LIMIT + ").\"}"
                    + "},"
                    + "\"required\":[]}";

    private final PrefabCatalog catalog;

    public SearchPrefabsTool(@Nonnull PrefabCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String category = lower(stringArg(args, "category"));
        String subSub = lower(stringArg(args, "subcategory_substring"));
        String nameSub = lower(stringArg(args, "name_substring"));
        String containsBlock = lower(stringArg(args, "contains_block"));
        String safety = lower(stringArg(args, "safety"));
        String role = lower(stringArg(args, "role"));
        String theme = lower(stringArg(args, "theme"));
        int maxW = intArg(args, "max_width", Integer.MAX_VALUE);
        int maxH = intArg(args, "max_height", Integer.MAX_VALUE);
        int maxD = intArg(args, "max_depth", Integer.MAX_VALUE);
        int limit = clamp(intArg(args, "limit", DEFAULT_LIMIT), 1, HARD_MAX_LIMIT);

        List<PrefabCatalog.Entry> all = catalog.all();
        List<PrefabCatalog.Entry> matched = new ArrayList<>();
        for (PrefabCatalog.Entry e : all) {
            if (category != null && !e.category().toLowerCase(Locale.ROOT).equals(category)) continue;
            if (subSub != null && !e.subcategory().toLowerCase(Locale.ROOT).contains(subSub)) continue;
            if (nameSub != null && !e.id().toLowerCase(Locale.ROOT).contains(nameSub)) continue;
            if (containsBlock != null && !hasBlock(e, containsBlock)) continue;
            PrefabTaxonomy.Tags tags = PrefabTaxonomy.classify(e);
            if (!PrefabTaxonomy.matchesSafety(tags, safety)) continue;
            if (!PrefabTaxonomy.matchesRole(tags, role)) continue;
            if (!PrefabTaxonomy.matchesTheme(tags, theme)) continue;
            if (e.footprint() != null) {
                int[] sz = e.footprint().size();
                if (sz[0] > maxW || sz[1] > maxH || sz[2] > maxD) continue;
            }
            matched.add(e);
        }

        StringBuilder b = new StringBuilder(256 + Math.min(matched.size(), limit) * 160);
        b.append('{');
        b.append("\"total\":").append(all.size()).append(',');
        b.append("\"matched\":").append(matched.size()).append(',');
        b.append("\"shown\":").append(Math.min(matched.size(), limit)).append(',');
        b.append("\"results\":[");
        int shown = Math.min(matched.size(), limit);
        for (int i = 0; i < shown; i++) {
            if (i > 0) b.append(',');
            appendEntry(b, matched.get(i));
        }
        b.append("]}");
        return b.toString();
    }

    private static boolean hasBlock(@Nonnull PrefabCatalog.Entry e, @Nonnull String lowerSubstring) {
        for (PrefabCatalog.TopBlock tb : e.topBlocks()) {
            if (tb.name().toLowerCase(Locale.ROOT).contains(lowerSubstring)) return true;
        }
        return false;
    }

    private static void appendEntry(@Nonnull StringBuilder b, @Nonnull PrefabCatalog.Entry e) {
        b.append('{');
        b.append("\"id\":\"").append(escape(e.id())).append('"');
        b.append(",\"category\":\"").append(escape(e.category())).append('"');
        b.append(",\"subcategory\":\"").append(escape(e.subcategory())).append('"');
        b.append(",\"block_count\":").append(e.blockCount());
        PrefabTaxonomy.Tags tags = PrefabTaxonomy.classify(e);
        b.append(",\"safety\":\"").append(escape(tags.safety())).append('"');
        appendStringArray(b, "roles", tags.roles());
        appendStringArray(b, "theme_tags", tags.themes());
        if (e.footprint() != null) {
            int[] sz = e.footprint().size();
            b.append(",\"footprint_size\":[")
                    .append(sz[0]).append(',').append(sz[1]).append(',').append(sz[2]).append(']');
        }
        b.append(",\"top_blocks\":[");
        List<PrefabCatalog.TopBlock> tops = e.topBlocks();
        for (int i = 0; i < tops.size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(escape(tops.get(i).name())).append('"');
        }
        b.append(']');
        b.append('}');
    }

    private static void appendStringArray(@Nonnull StringBuilder b, @Nonnull String key,
                                          @Nonnull List<String> values) {
        b.append(",\"").append(key).append("\":[");
        for (int i = 0; i < values.size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(escape(values.get(i))).append('"');
        }
        b.append(']');
    }

    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (!(v instanceof String s)) return null;
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static String lower(String s) {
        return s == null ? null : s.toLowerCase(Locale.ROOT);
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(v, hi));
    }

    @Nonnull
    private static String escape(String s) {
        if (s == null) return "";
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
