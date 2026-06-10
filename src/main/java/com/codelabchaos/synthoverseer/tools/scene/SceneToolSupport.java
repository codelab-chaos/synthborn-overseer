package com.codelabchaos.synthoverseer.tools.scene;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.scene.OverseerScript;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

/**
 * Shared helpers for the {@code *_script} tools: JSON error/encoding, script serialisation, the
 * shared {@code luascript.enabled} gate, and arg coercion mirroring {@link OverseerScript} param
 * binding. Kept package-private — these are tool-layer plumbing, not public API.
 */
final class SceneToolSupport {

    private SceneToolSupport() {}

    /** All script tools require BOTH the per-tool toggle (default on) and the feature flag. */
    static boolean luaEnabled(@Nonnull OverseerConfig config, @Nonnull String toolName) {
        return config.isLuaScriptEnabled() && config.isToolEnabled(toolName, true);
    }

    @Nonnull
    static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + Json.escape(message) + "\"}";
    }

    @Nullable
    static String str(@Nonnull Map<String, Object> args, @Nonnull String key) {
        return args.get(key) instanceof String s && !s.isBlank() ? s : null;
    }

    /** Read a Lua body arg that may be a string or an array of lines. */
    @Nullable
    static String luaBody(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object node = args.get(key);
        if (node instanceof String s) {
            return s.isBlank() ? null : s;
        }
        if (node instanceof List<?> lines) {
            StringBuilder sb = new StringBuilder();
            for (Object line : lines) {
                sb.append(line == null ? "" : line.toString()).append('\n');
            }
            return sb.length() == 0 ? null : sb.toString();
        }
        return null;
    }

    /** Parse a {@code params} arg (array of {name,type,default}) into model params. */
    @Nonnull
    static List<OverseerScript.Param> parseParams(@Nonnull Map<String, Object> args) {
        java.util.List<OverseerScript.Param> out = new java.util.ArrayList<>();
        if (args.get("params") instanceof List<?> list) {
            for (Object o : list) {
                if (!(o instanceof Map<?, ?> pm)) continue;
                Object n = pm.get("name");
                if (!(n instanceof String name) || name.isBlank()) continue;
                String type = pm.get("type") instanceof String t ? t : "string";
                out.add(new OverseerScript.Param(name, type, pm.get("default")));
            }
        }
        return out;
    }

    /** {name, description, params:[…]} — the compact list/summary form. */
    @Nonnull
    static String summaryJson(@Nonnull OverseerScript s) {
        return "{\"name\":\"" + Json.escape(s.name())
                + "\",\"description\":\"" + Json.escape(s.description())
                + "\",\"params\":" + paramsJson(s.params()) + "}";
    }

    /** {name, description, version, params, lua} — the full read form. */
    @Nonnull
    static String fullJson(@Nonnull OverseerScript s) {
        return "{\"name\":\"" + Json.escape(s.name())
                + "\",\"description\":\"" + Json.escape(s.description())
                + "\",\"version\":" + s.version()
                + ",\"params\":" + paramsJson(s.params())
                + ",\"lua\":\"" + Json.escape(s.luaSource()) + "\"}";
    }

    @Nonnull
    static String paramsJson(@Nonnull List<OverseerScript.Param> params) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < params.size(); i++) {
            OverseerScript.Param p = params.get(i);
            if (i > 0) sb.append(",");
            sb.append("{\"name\":\"").append(Json.escape(p.name()))
                    .append("\",\"type\":\"").append(Json.escape(p.type())).append("\"");
            if (p.defaultValue() != null) {
                sb.append(",\"default\":").append(scalar(p.defaultValue()));
            }
            sb.append("}");
        }
        return sb.append("]").toString();
    }

    @Nonnull
    static String scalar(@Nonnull Object v) {
        if (v instanceof Number n) return n.toString();
        if (v instanceof Boolean b) return b.toString();
        return "\"" + Json.escape(String.valueOf(v)) + "\"";
    }
}
