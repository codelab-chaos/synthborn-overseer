package com.codelabchaos.synthoverseer.config;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@link ConfigFileSource} backed by a minimal JSON file. Schema mirrors the system-property
 * names with the {@code overseer.} prefix stripped:
 *
 * <pre>{@code
 * {
 *   "llm": {
 *     "base-url":   "https://openrouter.ai/api/v1",
 *     "model":      "deepseek/deepseek-v4-flash",
 *     "api-key":    "",
 *     "timeout-ms": 30000
 *   },
 *   "context": {
 *     "player-location": { "enabled": true },
 *     "world-time":      { "enabled": false }
 *   }
 * }
 * }</pre>
 *
 * <p>Errors are best-effort: a missing file produces {@link #EMPTY}; a malformed file logs
 * a warning and produces an empty source rather than crashing the plugin.
 */
public final class JsonConfigFileSource implements ConfigFileSource {
    private static final Logger LOG = Logger.getLogger(JsonConfigFileSource.class.getName());

    private final Map<String, Object> root;

    private JsonConfigFileSource(Map<String, Object> root) {
        this.root = root;
    }

    /**
     * Read a config file from disk. If the file does not exist, returns {@link #EMPTY}. If
     * it exists but fails to parse, logs a warning and returns {@link #EMPTY}.
     */
    @Nonnull
    public static ConfigFileSource fromPath(@Nullable Path path) {
        if (path == null || !Files.isRegularFile(path)) return EMPTY;
        try {
            String text = Files.readString(path);
            Object parsed = parseJson(text);
            if (parsed instanceof Map<?, ?> m) {
                @SuppressWarnings("unchecked")
                Map<String, Object> typed = (Map<String, Object>) m;
                return new JsonConfigFileSource(typed);
            }
            LOG.log(Level.WARNING, "SynthOverseer config at " + path + " is not a JSON object; ignoring");
            return EMPTY;
        } catch (IOException io) {
            LOG.log(Level.WARNING, "SynthOverseer config at " + path + " could not be read: " + io.getMessage());
            return EMPTY;
        } catch (RuntimeException parse) {
            LOG.log(Level.WARNING, "SynthOverseer config at " + path + " could not be parsed: " + parse.getMessage());
            return EMPTY;
        }
    }

    @Override
    @Nullable
    public String getString(@Nonnull String dottedKey) {
        Object v = navigate(root, dottedKey);
        return v instanceof String s ? s : null;
    }

    @Override
    @Nullable
    public Long getLong(@Nonnull String dottedKey) {
        Object v = navigate(root, dottedKey);
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s) {
            try { return Long.parseLong(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return null;
    }

    @Override
    @Nullable
    public Boolean getBoolean(@Nonnull String dottedKey) {
        Object v = navigate(root, dottedKey);
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) return Boolean.parseBoolean(s.trim());
        return null;
    }

    @Override
    @Nonnull
    public Map<String, Boolean> contextOverrides() {
        return enabledMap("context");
    }

    @Override
    @Nonnull
    public Map<String, Boolean> toolOverrides() {
        return enabledMap("tool");
    }

    @Override
    @Nonnull
    public Map<String, Boolean> profileToolOverrides(@Nonnull String profileName) {
        if (profileName.isBlank()) return Map.of();
        Object profile = navigate(root, "profiles." + profileName);
        if (!(profile instanceof Map<?, ?> profileMap)) return Map.of();
        return enabledMap(profileMap.get("tool"));
    }

    @Override
    @Nonnull
    public java.util.List<String> getStringList(@Nonnull String dottedKey) {
        Object v = navigate(root, dottedKey);
        if (!(v instanceof java.util.List<?> list)) return java.util.List.of();
        java.util.List<String> out = new java.util.ArrayList<>(list.size());
        for (Object item : list) {
            if (item instanceof String s && !s.isBlank()) out.add(s);
        }
        return java.util.List.copyOf(out);
    }

    /**
     * Shared shape: a top-level object whose entries are {@code name → { "enabled": bool }}
     * (or {@code name → bool} as a shortcut). Used for both {@code "context"} and
     * {@code "tool"} subtrees so the file schema stays uniform.
     */
    @Nonnull
    private Map<String, Boolean> enabledMap(@Nonnull String topLevelKey) {
        Object node = root.get(topLevelKey);
        return enabledMap(node);
    }

    @Nonnull
    private static Map<String, Boolean> enabledMap(@Nullable Object node) {
        if (!(node instanceof Map<?, ?> subtree)) return Map.of();

        Map<String, Boolean> out = new HashMap<>();
        for (Map.Entry<?, ?> entry : subtree.entrySet()) {
            if (!(entry.getKey() instanceof String name) || name.isBlank()) continue;
            Object valueNode = entry.getValue();
            Boolean enabled = null;
            if (valueNode instanceof Map<?, ?> sub) {
                Object enabledNode = sub.get("enabled");
                if (enabledNode instanceof Boolean b) enabled = b;
                else if (enabledNode instanceof String s) enabled = Boolean.parseBoolean(s.trim());
            } else if (valueNode instanceof Boolean b) {
                enabled = b;
            }
            if (enabled != null) out.put(name, enabled);
        }
        return Map.copyOf(out);
    }

    @Nullable
    private static Object navigate(Map<String, Object> tree, String dottedKey) {
        Object cur = tree;
        for (String seg : dottedKey.split("\\.")) {
            if (cur instanceof Map<?, ?> m) {
                cur = m.get(seg);
            } else {
                return null;
            }
            if (cur == null) return null;
        }
        return cur;
    }

    // ----- minimal JSON parser (object/array/string/number/bool/null) -----
    // Mirrors the one in com.codelabchaos.synthoverseer.llm.Json but lives here so the config
    // package has no cross-package dependency on llm/. Tiny enough not to bother extracting
    // to a shared util for v0.

    @Nullable
    static Object parseJson(@Nonnull String text) {
        Parser p = new Parser(text);
        p.skipWs();
        Object v = p.value();
        p.skipWs();
        if (!p.atEnd()) throw new RuntimeException("trailing content at " + p.pos());
        return v;
    }

    private static final class Parser {
        final String src;
        int pos;

        Parser(String src) { this.src = src; }

        int pos() { return pos; }
        boolean atEnd() { return pos >= src.length(); }
        char peek() { return atEnd() ? '\0' : src.charAt(pos); }

        void skipWs() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        @Nullable
        Object value() {
            skipWs();
            if (atEnd()) throw new RuntimeException("unexpected end at " + pos);
            char c = peek();
            return switch (c) {
                case '{' -> object();
                case '[' -> array();
                case '"' -> string();
                case 't', 'f' -> bool();
                case 'n' -> nullLit();
                default -> number();
            };
        }

        Map<String, Object> object() {
            pos++; // skip {
            Map<String, Object> obj = new LinkedHashMap<>();
            skipWs();
            if (peek() == '}') { pos++; return obj; }
            while (true) {
                skipWs();
                String key = string();
                skipWs();
                if (peek() != ':') throw new RuntimeException("expected ':' at " + pos);
                pos++;
                obj.put(key, value());
                skipWs();
                char n = peek();
                if (n == ',') { pos++; continue; }
                if (n == '}') { pos++; return obj; }
                throw new RuntimeException("expected ',' or '}' at " + pos);
            }
        }

        List<Object> array() {
            pos++; // skip [
            List<Object> list = new java.util.ArrayList<>();
            skipWs();
            if (peek() == ']') { pos++; return list; }
            while (true) {
                list.add(value());
                skipWs();
                char n = peek();
                if (n == ',') { pos++; continue; }
                if (n == ']') { pos++; return list; }
                throw new RuntimeException("expected ',' or ']' at " + pos);
            }
        }

        String string() {
            if (peek() != '"') throw new RuntimeException("expected string at " + pos);
            pos++;
            StringBuilder out = new StringBuilder();
            while (!atEnd()) {
                char c = src.charAt(pos++);
                if (c == '"') return out.toString();
                if (c == '\\' && !atEnd()) {
                    char e = src.charAt(pos++);
                    switch (e) {
                        case '"' -> out.append('"');
                        case '\\' -> out.append('\\');
                        case '/' -> out.append('/');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            if (pos + 4 > src.length()) throw new RuntimeException("bad unicode at " + pos);
                            out.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw new RuntimeException("unknown escape \\" + e + " at " + pos);
                    }
                } else {
                    out.append(c);
                }
            }
            throw new RuntimeException("unterminated string");
        }

        Boolean bool() {
            if (src.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (src.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            throw new RuntimeException("expected boolean at " + pos);
        }

        Object nullLit() {
            if (src.startsWith("null", pos)) { pos += 4; return null; }
            throw new RuntimeException("expected null at " + pos);
        }

        Double number() {
            int start = pos;
            if (peek() == '-') pos++;
            while (pos < src.length() && "0123456789.eE+-".indexOf(src.charAt(pos)) >= 0) pos++;
            if (start == pos) throw new RuntimeException("expected number at " + pos);
            return Double.parseDouble(src.substring(start, pos));
        }
    }
}
