package com.codelabchaos.synthoverseer.tools.npc;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.nio.file.Path;
import java.util.Map;

/**
 * Second half of the two-tool NPC lookup pattern. Takes a confirmed id, reads the source
 * JSON on demand via {@link NpcDetailReader}, returns the parsed stats.
 *
 * <p>Tool id: {@code npc_details}. Default-deny per the registry contract; enable in config.
 *
 * <p>If the LLM passes a non-canonical name (e.g. {@code "skeleton"} lowercase), we
 * canonicalize via {@link NpcSearchIndex#canonicalize(String)} first. Truly-unknown names
 * return an error so the LLM can fall back to {@link SearchNpcTool}.
 */
public final class NpcDetailsTool implements Tool {

    public static final String NAME = "npc_details";

    private static final String DESCRIPTION =
            "Fetch stats and metadata for a specific Hytale NPC by exact id (case-insensitive). "
                    + "Returns max HP, attitude (passive/neutral/hostile), role category, parent "
                    + "template, drop list, and appearance. Use the BASE id only — strip suffixes "
                    + "like _Wander, _Patrol, _Guard_Wander before calling; those are AI variants "
                    + "without their own template. If the id is unknown, the response includes an "
                    + "error — do NOT retry with case or suffix variations; call search_npc to "
                    + "find candidates instead. When comparing variants, fetch at most 2-3 — "
                    + "don't enumerate every match from search_npc.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"id\":{\"type\":\"string\",\"description\":\"Exact NPC id (e.g. \\\"Skeleton\\\"). Case-insensitive — we canonicalize.\"}"
                    + "},"
                    + "\"required\":[\"id\"]}";

    private final NpcSearchIndex index;
    private final NpcDetailReader reader;

    public NpcDetailsTool(@Nonnull NpcSearchIndex index, @Nonnull NpcDetailReader reader) {
        this.index = index;
        this.reader = reader;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Object idArg = args.get("id");
        if (!(idArg instanceof String idRaw) || idRaw.isBlank()) {
            return "{\"error\":\"missing or empty 'id' argument\"}";
        }
        if (!index.isLoaded()) {
            return "{\"error\":\"NPC index not yet loaded\"}";
        }
        String canonical = index.canonicalize(idRaw);
        if (canonical == null) {
            return "{\"error\":\"no such NPC id\",\"query\":\"" + jsonEscape(idRaw) + "\","
                    + "\"hint\":\"call search_npc with the same query to find candidates\"}";
        }
        Path path = index.pathFor(canonical);
        NpcDetailReader.Details d = reader.read(canonical, path);
        if (d == null) {
            return "{\"error\":\"detail read failed\",\"id\":\"" + jsonEscape(canonical) + "\"}";
        }

        StringBuilder sb = new StringBuilder();
        sb.append('{');
        sb.append("\"id\":\"").append(jsonEscape(d.id())).append('"');
        appendNullable(sb, "category", d.category());
        appendNullable(sb, "attitude", d.attitude());
        appendNullable(sb, "reference", d.reference());
        if (d.maxHealth() != null) sb.append(",\"maxHealth\":").append(d.maxHealth());
        appendNullable(sb, "dropList", d.dropList());
        appendNullable(sb, "appearance", d.appearance());
        sb.append('}');
        return sb.toString();
    }

    private static void appendNullable(@Nonnull StringBuilder sb, @Nonnull String key, Object value) {
        if (value == null) return;
        sb.append(",\"").append(key).append("\":\"").append(jsonEscape(value.toString())).append('"');
    }

    @Nonnull
    private static String jsonEscape(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 4);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
