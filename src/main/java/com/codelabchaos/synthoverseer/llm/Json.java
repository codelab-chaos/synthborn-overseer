package com.codelabchaos.synthoverseer.llm;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Tiny zero-dependency JSON parser/encoder, sized just for SynthOverseer's needs:
 * encode a chat-completions request, parse the response (`choices[0].message.content`,
 * `model`, `choices[0].finish_reason`, or `error.message`).
 *
 * <p>The parser yields a tree of {@link Map}{@code <String,Object>}, {@link List}{@code <Object>},
 * {@link String}, {@link Double}, {@link Boolean}, or {@code null}. Numbers are always doubles —
 * Hytale's chat-completions usage doesn't need long-precision integers.
 *
 * <p>Not a general-purpose library. If a future feature wants tool-call schemas or function
 * arguments we may swap this for a real JSON library; until then this stays small.
 */
public final class Json {
    private Json() {}

    // ----- encoding -----

    @Nonnull
    public static String escape(@Nonnull String s) {
        StringBuilder out = new StringBuilder(s.length() + 2);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                default -> {
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        return out.toString();
    }

    // ----- parsing -----

    @Nullable
    public static Object parse(@Nonnull String text) {
        Parser p = new Parser(text);
        p.skipWhitespace();
        Object value = p.readValue();
        p.skipWhitespace();
        if (!p.atEnd()) throw new JsonParseException("trailing content at position " + p.position());
        return value;
    }

    /**
     * Navigate a parsed tree by a slash-delimited path. Path tokens are object keys, or
     * decimal indices for lists. Returns null on any miss.
     *
     * <pre>get(tree, "choices/0/message/content")</pre>
     */
    @Nullable
    static Object get(@Nullable Object root, @Nonnull String path) {
        Object cur = root;
        for (String segment : path.split("/")) {
            if (cur == null) return null;
            if (cur instanceof Map<?, ?> m) {
                cur = m.get(segment);
            } else if (cur instanceof List<?> list) {
                int index;
                try { index = Integer.parseInt(segment); } catch (NumberFormatException nfe) { return null; }
                if (index < 0 || index >= list.size()) return null;
                cur = list.get(index);
            } else {
                return null;
            }
        }
        return cur;
    }

    @Nullable
    public static String getString(@Nullable Object root, @Nonnull String path) {
        Object v = get(root, path);
        return v instanceof String s ? s : null;
    }

    static class JsonParseException extends RuntimeException {
        JsonParseException(String msg) { super(msg); }
    }

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) { this.src = src; this.pos = 0; }

        int position() { return pos; }

        boolean atEnd() { return pos >= src.length(); }

        void skipWhitespace() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }

        @Nullable
        Object readValue() {
            skipWhitespace();
            if (atEnd()) throw new JsonParseException("unexpected end of input");
            char c = src.charAt(pos);
            return switch (c) {
                case '{' -> readObject();
                case '[' -> readArray();
                case '"' -> readString();
                case 't', 'f' -> readBoolean();
                case 'n' -> readNull();
                default -> readNumber();
            };
        }

        Map<String, Object> readObject() {
            expect('{');
            Map<String, Object> obj = new LinkedHashMap<>();
            skipWhitespace();
            if (peek() == '}') { pos++; return obj; }
            while (true) {
                skipWhitespace();
                String key = readString();
                skipWhitespace();
                expect(':');
                obj.put(key, readValue());
                skipWhitespace();
                char next = consume();
                if (next == ',') continue;
                if (next == '}') return obj;
                throw new JsonParseException("expected ',' or '}' at " + pos);
            }
        }

        List<Object> readArray() {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWhitespace();
            if (peek() == ']') { pos++; return list; }
            while (true) {
                list.add(readValue());
                skipWhitespace();
                char next = consume();
                if (next == ',') continue;
                if (next == ']') return list;
                throw new JsonParseException("expected ',' or ']' at " + pos);
            }
        }

        String readString() {
            expect('"');
            StringBuilder out = new StringBuilder();
            while (!atEnd()) {
                char c = src.charAt(pos++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (atEnd()) throw new JsonParseException("dangling escape at " + pos);
                    char esc = src.charAt(pos++);
                    switch (esc) {
                        case '"' -> out.append('"');
                        case '\\' -> out.append('\\');
                        case '/' -> out.append('/');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            if (pos + 4 > src.length()) throw new JsonParseException("bad unicode escape at " + pos);
                            out.append((char) Integer.parseInt(src.substring(pos, pos + 4), 16));
                            pos += 4;
                        }
                        default -> throw new JsonParseException("unknown escape \\" + esc + " at " + pos);
                    }
                } else {
                    out.append(c);
                }
            }
            throw new JsonParseException("unterminated string starting at " + pos);
        }

        Boolean readBoolean() {
            if (src.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (src.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            throw new JsonParseException("expected boolean at " + pos);
        }

        Object readNull() {
            if (src.startsWith("null", pos)) { pos += 4; return null; }
            throw new JsonParseException("expected null at " + pos);
        }

        Double readNumber() {
            int start = pos;
            if (peek() == '-') pos++;
            while (pos < src.length() && "0123456789.eE+-".indexOf(src.charAt(pos)) >= 0) pos++;
            if (start == pos) throw new JsonParseException("expected number at " + pos);
            try {
                return Double.parseDouble(src.substring(start, pos));
            } catch (NumberFormatException e) {
                throw new JsonParseException("bad number at " + start + ": " + src.substring(start, pos));
            }
        }

        char peek() { return atEnd() ? '\0' : src.charAt(pos); }

        char consume() {
            if (atEnd()) throw new JsonParseException("unexpected end of input");
            return src.charAt(pos++);
        }

        void expect(char c) {
            char actual = consume();
            if (actual != c) throw new JsonParseException("expected '" + c + "' but got '" + actual + "' at " + (pos - 1));
        }
    }
}
