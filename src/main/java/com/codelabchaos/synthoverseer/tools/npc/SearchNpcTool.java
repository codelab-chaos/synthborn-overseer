package com.codelabchaos.synthoverseer.tools.npc;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

/**
 * First half of the two-tool NPC lookup pattern. Pure fuzzy search against the in-memory
 * {@link NpcSearchIndex}. Returns just ids — no stats. The LLM then calls
 * {@link NpcDetailsTool} with the id it picked.
 *
 * <p>Tool id: {@code search_npc}. Default-deny per the registry contract; enable in config.
 *
 * <p>Why split from details: the user explicitly wanted a terse index (fast, names-only) and
 * a separate details fetch (on-demand JSON read). Splitting lets the LLM cheaply ask "what
 * variants of skeleton exist?" without paying for a 974-entry detail read.
 */
public final class SearchNpcTool implements Tool {

    public static final String NAME = "search_npc";

    private static final String DESCRIPTION =
            "Search the Hytale NPC role index by fuzzy name. Returns up to 10 matching ids. "
                    + "Use this ONCE per question when the player asks about a creature type and "
                    + "you want to see what variants exist (e.g. \"skeleton\" → [Skeleton, "
                    + "Skeleton_Praetorian, Skeleton_Guard, ...]). Search is case-insensitive — "
                    + "do not retry with different capitalizations. For full stats on a specific "
                    + "id, call npc_details. Ignore ids ending in _Wander, _Patrol, or other AI "
                    + "behaviour suffixes — those are spawn variants, not entity templates.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"query\":{\"type\":\"string\",\"description\":\"Name or substring. Case-insensitive.\"}"
                    + "},"
                    + "\"required\":[\"query\"]}";

    private final NpcSearchIndex index;

    public SearchNpcTool(@Nonnull NpcSearchIndex index) {
        this.index = index;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Object q = args.get("query");
        if (!(q instanceof String query) || query.isBlank()) {
            return "{\"error\":\"missing or empty 'query' argument\"}";
        }
        if (!index.isLoaded()) {
            return "{\"error\":\"NPC index not yet loaded (AllNPCsLoadedEvent hasn't fired)\"}";
        }
        List<String> hits = index.search(query, 10);
        if (hits.isEmpty()) {
            return "{\"matches\":[]}";
        }
        StringBuilder sb = new StringBuilder("{\"matches\":[");
        for (int i = 0; i < hits.size(); i++) {
            if (i > 0) sb.append(',');
            sb.append('"').append(jsonEscape(hits.get(i))).append('"');
        }
        sb.append("],\"total_index_size\":").append(index.size()).append('}');
        return sb.toString();
    }

    @Nonnull
    private static String jsonEscape(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
