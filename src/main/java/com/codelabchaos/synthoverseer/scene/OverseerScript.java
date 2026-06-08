package com.codelabchaos.synthoverseer.scene;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * One JSON-wrapped Scene DSL script (see {@code overseer-docs/dsl-research.md} §12.6). The
 * envelope carries catalog metadata — {@code name}, {@code description}, {@code params} — so the
 * LLM can list/recall scripts without parsing or running Lua, mirroring {@code builder-commands.json}.
 *
 * <p>The {@code lua} body is stored in the JSON as an <em>array of lines</em> (readable, no
 * {@code \n}-escaping) and joined into {@link #luaSource()} at load. A single string is also
 * accepted.
 *
 * <p>On-disk shape:
 * <pre>
 * {
 *   "name": "stone_rain",
 *   "description": "Rain N stones, then carve to solid.",
 *   "version": 1,
 *   "params": [ { "name": "count", "type": "int", "default": 20 } ],
 *   "lua": [ "for i = 1, count do", "  say(i)", "  wait(300)", "end" ]
 * }
 * </pre>
 */
public record OverseerScript(
        @Nonnull String name,
        @Nonnull String description,
        int version,
        @Nonnull List<Param> params,
        @Nonnull String luaSource) {

    /** A declared invoke-time parameter, bound as a Lua global (default value, overridable). */
    public record Param(@Nonnull String name, @Nonnull String type, @Nullable Object defaultValue) {}

    /**
     * Build from a parsed JSON object (the tree produced by {@code llm.Json#parse}). Throws
     * {@link IllegalArgumentException} on a missing name or empty body so the catalog can skip
     * a malformed file with a clear log line.
     */
    @Nonnull
    public static OverseerScript fromJson(@Nonnull Map<String, Object> root) {
        String name = str(root.get("name"), null);
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("missing 'name'");
        }
        String description = str(root.get("description"), "");
        int version = root.get("version") instanceof Number n ? n.intValue() : 1;

        String lua = readLua(root.get("lua"));
        if (lua.isBlank()) {
            throw new IllegalArgumentException("script '" + name + "' has an empty 'lua' body");
        }

        List<Param> params = new ArrayList<>();
        if (root.get("params") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> pm)) continue;
                String pn = str(pm.get("name"), null);
                if (pn == null || pn.isBlank()) continue;
                String pt = str(pm.get("type"), "string");
                params.add(new Param(pn, pt, pm.get("default")));
            }
        }

        return new OverseerScript(name, description, version, List.copyOf(params), lua);
    }

    @Nonnull
    private static String readLua(@Nullable Object luaNode) {
        if (luaNode instanceof String s) {
            return s;
        }
        if (luaNode instanceof List<?> lines) {
            StringBuilder sb = new StringBuilder();
            for (Object line : lines) {
                sb.append(line == null ? "" : line.toString()).append('\n');
            }
            return sb.toString();
        }
        return "";
    }

    @Nullable
    private static String str(@Nullable Object o, @Nullable String fallback) {
        return o instanceof String s ? s : fallback;
    }
}
