package com.codelabchaos.synthoverseer.tools.worldgen;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;

final class WorldgenJson {
    private WorldgenJson() {}

    @Nonnull
    static String encode(@Nullable Object value) {
        if (value == null) return "null";
        if (value instanceof Boolean b) return String.valueOf(b);
        if (value instanceof Number n) return String.valueOf(n);
        if (value instanceof String s) return "\"" + Json.escape(s) + "\"";
        if (value instanceof Map<?, ?> m) {
            StringBuilder sb = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : m.entrySet()) {
                if (e.getKey() == null) continue;
                if (!first) sb.append(',');
                first = false;
                sb.append('"').append(Json.escape(String.valueOf(e.getKey()))).append("\":")
                        .append(encode(e.getValue()));
            }
            return sb.append('}').toString();
        }
        if (value instanceof List<?> list) {
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) sb.append(',');
                sb.append(encode(list.get(i)));
            }
            return sb.append(']').toString();
        }
        return "\"" + Json.escape(String.valueOf(value)) + "\"";
    }
}
