package com.codelabchaos.synthoverseer.tools.prefab;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * Return the full catalog entry for a single prefab id. Use after
 * {@code search_prefabs} narrows the field to a few candidates and the LLM wants to inspect
 * anchor / footprint / top-block makeup before committing to {@code place_prefab}.
 *
 * <p>Result shape:
 * <pre>{@code
 * {
 *   "id": "Trees/Oak/Oak_Tree_01",
 *   "category": "Trees",
 *   "subcategory": "Oak",
 *   "anchor": [0, 0, 0],
 *   "block_count": 42,
 *   "safety": "peaceful",
 *   "roles": ["nature_detail"],
 *   "theme_tags": ["forest", "wood"],
 *   "footprint": { "min": [-2, 0, -2], "max": [2, 7, 2], "size": [5, 8, 5] },
 *   "top_blocks": [
 *     { "name": "BlockWoodOakLog", "count": 18 },
 *     { "name": "BlockLeavesOak", "count": 24 }
 *   ]
 * }
 * }</pre>
 * Unknown id returns {@code {"error":"not found","id":"…"}}.
 */
public final class PrefabDetailsTool implements Tool {

    public static final String NAME = "prefab_details";

    private static final String DESCRIPTION =
            "Return the full bundled-catalog entry for a single Hytale prefab id. Use after "
                    + "search_prefabs narrows candidates and you want to inspect anchor, "
                    + "footprint, and block composition before calling place_prefab.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"id\":{\"type\":\"string\",\"description\":\"Prefab id as returned by "
                    + "search_prefabs (e.g. \\\"Trees/Oak/Oak_Tree_01\\\"). Path under "
                    + "_Assets/Server/Prefabs/ without the .prefab.json suffix.\"}"
                    + "},"
                    + "\"required\":[\"id\"]}";

    private final PrefabCatalog catalog;

    public PrefabDetailsTool(@Nonnull PrefabCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Object rawId = args.get("id");
        if (!(rawId instanceof String) || ((String) rawId).isBlank()) {
            return "{\"error\":\"missing or empty 'id' argument\"}";
        }
        String id = ((String) rawId).trim();
        PrefabCatalog.Entry e = catalog.get(id);
        if (e == null) {
            return "{\"error\":\"not found\",\"id\":\"" + escape(id) + "\"}";
        }

        StringBuilder b = new StringBuilder(512);
        b.append('{');
        b.append("\"id\":\"").append(escape(e.id())).append('"');
        b.append(",\"category\":\"").append(escape(e.category())).append('"');
        b.append(",\"subcategory\":\"").append(escape(e.subcategory())).append('"');
        int[] a = e.anchor();
        b.append(",\"anchor\":[").append(a[0]).append(',').append(a[1]).append(',').append(a[2]).append(']');
        b.append(",\"block_count\":").append(e.blockCount());
        PrefabTaxonomy.Tags tags = PrefabTaxonomy.classify(e);
        b.append(",\"safety\":\"").append(escape(tags.safety())).append('"');
        appendStringArray(b, "roles", tags.roles());
        appendStringArray(b, "theme_tags", tags.themes());
        if (e.footprint() != null) {
            int[] mn = e.footprint().min();
            int[] mx = e.footprint().max();
            int[] sz = e.footprint().size();
            b.append(",\"footprint\":{");
            b.append("\"min\":[").append(mn[0]).append(',').append(mn[1]).append(',').append(mn[2]).append(']');
            b.append(",\"max\":[").append(mx[0]).append(',').append(mx[1]).append(',').append(mx[2]).append(']');
            b.append(",\"size\":[").append(sz[0]).append(',').append(sz[1]).append(',').append(sz[2]).append(']');
            b.append('}');
        }
        b.append(",\"top_blocks\":[");
        List<PrefabCatalog.TopBlock> tops = e.topBlocks();
        for (int i = 0; i < tops.size(); i++) {
            if (i > 0) b.append(',');
            PrefabCatalog.TopBlock tb = tops.get(i);
            b.append("{\"name\":\"").append(escape(tb.name())).append("\",\"count\":").append(tb.count()).append('}');
        }
        b.append(']');
        b.append('}');
        return b.toString();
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
