package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * List entries from the {@link SavedPrefabCatalog} — the Overseer's own catalog of saved
 * buildings, distinct from the bundled Hytale prefab catalog that {@code search_prefabs}
 * covers (Story 4.8).
 *
 * <h2>Filters</h2>
 *
 * AND-combined. All optional.
 *
 * <ul>
 *   <li>{@code style_substring} — case-insensitive match against {@code style.label} or
 *       {@code style.description}. "victorian", "tudor", "shed".</li>
 *   <li>{@code tag} — exact match (case-insensitive) against the entry's tag list.</li>
 *   <li>{@code min_rating} — only entries with {@code rating >= min_rating}. Useful before
 *       Story 4.9 lands as a way to filter junk by hand.</li>
 *   <li>{@code limit} — defaults to 25, capped at 100. Results sorted newest-first by
 *       {@code saved_at}.</li>
 * </ul>
 *
 * <p>Result shape:
 *
 * <pre>{@code
 * { "total": 12,
 *   "matched": 3,
 *   "shown": 3,
 *   "entries": [
 *     { "id": "...",
 *       "style_label": "Tudor Garden Shed",
 *       "footprint": [4, 3],
 *       "height": 3,
 *       "block_count": 38,
 *       "tags": ["rustic"],
 *       "rating": 5,
 *       "saved_at": "2026-05-28T...",
 *       "saved_by": "Gigantomancer",
 *       "prefab_path": "synthoverseer/..." } ] }
 * }</pre>
 *
 * No spec / no comments returned — those are inspect-on-demand. A future
 * {@code prefab_details}-style tool can return the full entry for one id; for v0 the LLM
 * pulls them via the sidecar's file directly if needed.
 */
public final class ListSavedPrefabsTool implements Tool {

    public static final String NAME = "list_saved_prefabs";

    private static final int DEFAULT_LIMIT = 25;
    private static final int HARD_MAX_LIMIT = 100;

    private static final String DESCRIPTION =
            "List entries from the Overseer's saved prefab catalog — buildings the player "
                    + "has previously saved via save_prefab. Distinct from search_prefabs, "
                    + "which covers the 7,800 Hytale-bundled prefabs. AND-combined filters: "
                    + "style_substring (matches style.label or description), tag (exact "
                    + "case-insensitive match), min_rating (1-5; defaults to 1). Sorted "
                    + "newest-first. Default limit " + DEFAULT_LIMIT + ", max "
                    + HARD_MAX_LIMIT + ".";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"style_substring\":{\"type\":\"string\",\"description\":\"Case-"
                    + "insensitive substring match against style.label or style.description.\"},"
                    + "\"tag\":{\"type\":\"string\",\"description\":\"Case-insensitive exact "
                    + "match against the entry's tags.\"},"
                    + "\"min_rating\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":5,"
                    + "\"description\":\"Only return entries with rating >= this. Default 1.\"},"
                    + "\"limit\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":"
                    + HARD_MAX_LIMIT + ",\"description\":\"Max results. Default "
                    + DEFAULT_LIMIT + ".\"}"
                    + "},"
                    + "\"required\":[]}";

    private final SavedPrefabCatalog catalog;

    public ListSavedPrefabsTool(@Nonnull SavedPrefabCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String styleSub = lower(strArg(args, "style_substring"));
        String tag = lower(strArg(args, "tag"));
        int minRating = clampRating(intArg(args, "min_rating", 1));
        int limit = clamp(intArg(args, "limit", DEFAULT_LIMIT), 1, HARD_MAX_LIMIT);

        List<SavedPrefabCatalog.Entry> all = catalog.all();
        List<SavedPrefabCatalog.Entry> matched = new ArrayList<>();
        for (SavedPrefabCatalog.Entry e : all) {
            if (e.rating() < minRating) continue;
            if (styleSub != null && !matchesStyle(e, styleSub)) continue;
            if (tag != null && !matchesTag(e, tag)) continue;
            matched.add(e);
        }
        // Newest-first by saved_at. ISO-8601 timestamps sort lexicographically.
        matched.sort(Comparator.comparing(SavedPrefabCatalog.Entry::savedAt).reversed());

        int shown = Math.min(matched.size(), limit);
        StringBuilder b = new StringBuilder(256 + shown * 192);
        b.append('{');
        b.append("\"total\":").append(all.size()).append(',');
        b.append("\"matched\":").append(matched.size()).append(',');
        b.append("\"shown\":").append(shown).append(',');
        b.append("\"entries\":[");
        for (int i = 0; i < shown; i++) {
            if (i > 0) b.append(',');
            appendEntrySummary(b, matched.get(i));
        }
        b.append("]}");
        return b.toString();
    }

    private static boolean matchesStyle(@Nonnull SavedPrefabCatalog.Entry e,
                                        @Nonnull String lowerSub) {
        if (e.style().label().toLowerCase(Locale.ROOT).contains(lowerSub)) return true;
        return e.style().description().toLowerCase(Locale.ROOT).contains(lowerSub);
    }

    private static boolean matchesTag(@Nonnull SavedPrefabCatalog.Entry e,
                                      @Nonnull String lowerTag) {
        for (String t : e.tags()) {
            if (t.toLowerCase(Locale.ROOT).equals(lowerTag)) return true;
        }
        return false;
    }

    private static void appendEntrySummary(@Nonnull StringBuilder b,
                                           @Nonnull SavedPrefabCatalog.Entry e) {
        b.append('{');
        b.append("\"id\":\"").append(esc(e.id())).append("\",");
        b.append("\"style_label\":\"").append(esc(e.style().label())).append("\",");
        b.append("\"footprint\":[").append(e.footprintLength()).append(',').append(e.footprintWidth()).append("],");
        b.append("\"height\":").append(e.height()).append(',');
        b.append("\"block_count\":").append(e.blocksUsed()).append(',');
        b.append("\"tags\":[");
        for (int i = 0; i < e.tags().size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(esc(e.tags().get(i))).append('"');
        }
        b.append("],");
        b.append("\"rating\":").append(e.rating()).append(',');
        b.append("\"saved_at\":\"").append(esc(e.savedAt())).append("\",");
        b.append("\"saved_by\":\"").append(esc(e.savedBy())).append("\",");
        b.append("\"prefab_path\":\"").append(esc(e.prefabPath())).append('"');
        b.append('}');
    }

    private static String strArg(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : null;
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

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(v, hi)); }

    private static int clampRating(int r) {
        if (r < 1) return 1;
        if (r > 5) return 5;
        return r;
    }

    @Nonnull
    private static String esc(String s) {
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
