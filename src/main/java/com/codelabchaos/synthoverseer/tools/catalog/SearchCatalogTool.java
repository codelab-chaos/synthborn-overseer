package com.codelabchaos.synthoverseer.tools.catalog;

import com.codelabchaos.synthoverseer.lang.LabelResource;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Resolves player-facing English item/NPC names to Hytale ids from the bundled en-US label map.
 */
public final class SearchCatalogTool implements Tool {

    public static final String NAME = "search_catalog";
    private static final int DEFAULT_LIMIT = 12;
    private static final int MAX_LIMIT = 30;

    private static final String DESCRIPTION =
            "Search the Hytale label catalog by player-facing English name or internal id. "
                    + "Use this when the player says 'plant fiber', 'anvil', 'copper hatchet', "
                    + "or another item/NPC name and you need candidate ids for recipe, give, "
                    + "spawn, or admin tools. Speak labels to players; pass ids to tools.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"query\":{\"type\":\"string\",\"description\":\"Player-facing name or id fragment, e.g. 'plant fiber', 'anvil', 'copper hatchet'.\"},"
                    + "\"kind\":{\"type\":\"string\",\"enum\":[\"any\",\"item\",\"npc\",\"tool\",\"weapon\",\"armor\",\"bench\",\"ingredient\",\"wood\",\"rock\",\"recipe\"],"
                    + "\"description\":\"Optional coarse filter inferred from id prefixes. Default any.\"},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":30,\"description\":\"Max results. Default 12.\"}},"
                    + "\"required\":[\"query\"]}";

    private final LabelResource labels;

    public SearchCatalogTool(@Nonnull LabelResource labels) {
        this.labels = labels;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String query = args.get("query") instanceof String s ? s.trim() : "";
        if (query.isEmpty()) {
            return "{\"ok\":false,\"error\":\"missing query\"}";
        }
        String kind = args.get("kind") instanceof String s ? s.trim().toLowerCase(Locale.ROOT) : "any";
        if (kind.isEmpty()) kind = "any";
        int limit = parseLimit(args.get("limit"));

        String normalized = normalize(query);
        List<Hit> hits = new ArrayList<>();
        for (Map.Entry<String, String> entry : labels.all().entrySet()) {
            String id = entry.getKey();
            String label = entry.getValue();
            String inferredKind = kindOf(id);
            if (!"any".equals(kind) && !kind.equals(inferredKind)) continue;
            int score = score(normalized, normalize(label), normalize(id));
            if (score <= 0) continue;
            hits.add(new Hit(id, label, inferredKind, score));
        }
        hits.sort(Comparator.comparingInt(Hit::score).reversed()
                .thenComparing(Hit::label)
                .thenComparing(Hit::id));
        if (hits.size() > limit) hits = hits.subList(0, limit);

        StringBuilder out = new StringBuilder(256 + hits.size() * 96);
        out.append("{\"ok\":true,\"query\":\"").append(escape(query)).append('"');
        out.append(",\"kind\":\"").append(escape(kind)).append('"');
        out.append(",\"matched\":").append(hits.size());
        out.append(",\"results\":[");
        for (int i = 0; i < hits.size(); i++) {
            Hit h = hits.get(i);
            if (i > 0) out.append(',');
            out.append("{\"id\":\"").append(escape(h.id)).append('"');
            out.append(",\"label\":\"").append(escape(h.label)).append('"');
            out.append(",\"kind\":\"").append(escape(h.kind)).append('"');
            out.append(",\"score\":").append(h.score).append('}');
        }
        out.append("]}");
        return out.toString();
    }

    private static int parseLimit(Object value) {
        if (value instanceof Number n) {
            return Math.max(1, Math.min(MAX_LIMIT, n.intValue()));
        }
        if (value instanceof String s) {
            try {
                return Math.max(1, Math.min(MAX_LIMIT, Integer.parseInt(s.trim())));
            } catch (NumberFormatException ignored) {
                return DEFAULT_LIMIT;
            }
        }
        return DEFAULT_LIMIT;
    }

    private static int score(@Nonnull String query, @Nonnull String label, @Nonnull String id) {
        if (label.equals(query)) return 1000;
        if (id.equals(query)) return 950;
        if (label.startsWith(query)) return 850 - Math.min(100, label.length() - query.length());
        if (id.startsWith(query)) return 800 - Math.min(100, id.length() - query.length());
        if (containsWords(label, query)) return 700 - Math.min(100, label.length() - query.length());
        if (containsWords(id, query)) return 650 - Math.min(100, id.length() - query.length());
        if (label.contains(query)) return 500 - Math.min(100, label.length() - query.length());
        if (id.contains(query)) return 450 - Math.min(100, id.length() - query.length());
        return 0;
    }

    private static boolean containsWords(@Nonnull String text, @Nonnull String query) {
        String[] words = query.split(" ");
        for (String word : words) {
            if (!word.isEmpty() && !text.contains(word)) return false;
        }
        return true;
    }

    @Nonnull
    private static String normalize(@Nonnull String value) {
        return value.toLowerCase(Locale.ROOT)
                .replace('_', ' ')
                .replace('-', ' ')
                .replaceAll("[^a-z0-9 ]+", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    @Nonnull
    private static String kindOf(@Nonnull String id) {
        if (id.startsWith("Tool_")) return "tool";
        if (id.startsWith("Weapon_")) return "weapon";
        if (id.startsWith("Armor_")) return "armor";
        if (id.startsWith("Bench_") || id.startsWith("Workbench_") || id.startsWith("Alchemy_")) return "bench";
        if (id.startsWith("Ingredient_")) return "ingredient";
        if (id.startsWith("Wood_")) return "wood";
        if (id.startsWith("Rock_") || id.startsWith("Rubble_") || id.startsWith("Ore_") || id.startsWith("Bar_")) return "rock";
        if (id.startsWith("Recipe_")) return "recipe";
        if (Character.isUpperCase(id.charAt(0)) && !id.contains("_")) return "npc";
        return "item";
    }

    @Nonnull
    private static String escape(@Nonnull String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private record Hit(String id, String label, String kind, int score) {}
}
