package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The Overseer's saved-prefab catalog sidecar (Story 4.8). One JSON file at
 * {@code <save>/mods/synthoverseer/prefab_catalog.json} keyed by stable {@link Entry#id()}.
 *
 * <h2>Why a sidecar instead of embedding metadata in the .prefab.json</h2>
 *
 * Hytale's native {@code .prefab.json} format is a block list + anchor — it has no slot for
 * style interpretation, rating, comments, or the original {@link BuildingSpec}. We could
 * inject custom keys, but that risks the official editor stripping them on save. The
 * sidecar is the safe place: editor-compatible prefabs on one side (Hytale-owned
 * serialisation), Overseer-owned metadata on the other. The link between them is
 * {@link Entry#prefabPath()}.
 *
 * <h2>What lives here</h2>
 *
 * <ul>
 *   <li>The original {@link BuildingSpec} — so future variants can riff on the same intent
 *       without re-deriving from placed blocks.</li>
 *   <li>The {@link BuildingSpec.Style} block (label / description / vibe_tags) — so catalog
 *       search can match by free text and tags.</li>
 *   <li>Operator rating + comments — the Overseer's "learned preferences" via the
 *       catalog-primed generation in Story 4.9.</li>
 *   <li>Footprint, blocks_used, save timestamps — cheap summaries for {@code list_saved_prefabs}.</li>
 *   <li>Source tag ({@code "overseer"} for our outputs, {@code "hytale_builtin"} when 4.11
 *       ingests built-ins).</li>
 * </ul>
 *
 * <h2>Persistence</h2>
 *
 * Read on first access, kept in memory as the source of truth, persisted on every mutation
 * via an atomic temp-write-then-rename. The volume is low (one append per
 * {@code save_prefab}, one update per {@code rate_prefab}); a coarse {@code synchronized}
 * lock is enough.
 *
 * <p>Loading failures degrade gracefully: a missing file means an empty catalog; a corrupt
 * file logs a WARN and leaves the catalog empty so plugin start doesn't fail. The original
 * corrupt file is renamed to {@code prefab_catalog.json.corrupt-<epoch>} so the operator
 * can recover it.
 */
public final class SavedPrefabCatalog {

    private static final Logger LOG = Logger.getLogger(SavedPrefabCatalog.class.getName());

    public static final int CATALOG_VERSION = 1;
    private static final String FILE_NAME = "prefab_catalog.json";

    /** Comment on a catalog entry. The player who left it + when + what. */
    public record Comment(@Nonnull String by, @Nonnull String at, @Nonnull String text) {
        public Comment {
            Objects.requireNonNull(by, "by");
            Objects.requireNonNull(at, "at");
            Objects.requireNonNull(text, "text");
        }
    }

    /** One catalog row — a saved building, its metadata, and the original spec. */
    public record Entry(
            @Nonnull String id,
            @Nonnull BuildingSpec.Style style,
            int footprintLength,
            int footprintWidth,
            int height,
            int blocksUsed,
            @Nonnull List<String> tags,
            int rating,
            @Nonnull List<Comment> comments,
            @Nonnull String savedAt,
            @Nonnull String savedBy,
            @Nonnull String prefabPath,
            @Nonnull String source,
            @Nonnull BuildingSpec spec) {

        public Entry {
            Objects.requireNonNull(id, "id");
            Objects.requireNonNull(style, "style");
            Objects.requireNonNull(tags, "tags");
            Objects.requireNonNull(comments, "comments");
            Objects.requireNonNull(savedAt, "savedAt");
            Objects.requireNonNull(savedBy, "savedBy");
            Objects.requireNonNull(prefabPath, "prefabPath");
            Objects.requireNonNull(source, "source");
            Objects.requireNonNull(spec, "spec");
            tags = List.copyOf(tags);
            comments = List.copyOf(comments);
        }

        /** Convenience: replace the rating, keeping the rest intact. */
        @Nonnull
        public Entry withRating(int newRating) {
            return new Entry(id, style, footprintLength, footprintWidth, height, blocksUsed,
                    tags, newRating, comments, savedAt, savedBy, prefabPath, source, spec);
        }

        /** Convenience: append a comment, keeping the rest intact. */
        @Nonnull
        public Entry withComment(@Nonnull Comment c) {
            List<Comment> next = new ArrayList<>(comments.size() + 1);
            next.addAll(comments);
            next.add(c);
            return new Entry(id, style, footprintLength, footprintWidth, height, blocksUsed,
                    tags, rating, next, savedAt, savedBy, prefabPath, source, spec);
        }
    }

    private final Path file;
    private final Map<String, Entry> byId;

    private SavedPrefabCatalog(@Nonnull Path file, @Nonnull Map<String, Entry> initial) {
        this.file = file;
        this.byId = new LinkedHashMap<>(initial);
    }

    /**
     * Load the catalog from {@code <synthoverseerDir>/prefab_catalog.json}. Missing file =
     * empty catalog. Corrupt file = empty catalog + the original renamed aside for the
     * operator to recover. Never throws on load.
     */
    @Nonnull
    public static SavedPrefabCatalog load(@Nonnull Path synthoverseerDir) {
        Path file = synthoverseerDir.resolve(FILE_NAME);
        if (!Files.isRegularFile(file)) {
            LOG.info("[saved-prefab-catalog] no catalog yet at " + file + " — starting empty");
            return new SavedPrefabCatalog(file, new LinkedHashMap<>());
        }
        try {
            String json = Files.readString(file, StandardCharsets.UTF_8);
            Object root = Json.parse(json);
            if (!(root instanceof Map<?, ?> rootObj)) {
                return loadCorrupt(file, "root is not a JSON object");
            }
            Object listNode = rootObj.get("prefabs");
            if (!(listNode instanceof List<?> rawList)) {
                return loadCorrupt(file, "'prefabs' key missing or not an array");
            }
            Map<String, Entry> out = new LinkedHashMap<>(rawList.size() * 2);
            for (Object raw : rawList) {
                Entry e = entryFromMap(raw);
                if (e != null) out.put(e.id(), e);
            }
            LOG.info("[saved-prefab-catalog] loaded " + out.size() + " entries from " + file);
            return new SavedPrefabCatalog(file, out);
        } catch (IOException | RuntimeException e) {
            return loadCorrupt(file, "parse failed: " + e.getMessage());
        }
    }

    @Nonnull
    private static SavedPrefabCatalog loadCorrupt(@Nonnull Path file, @Nonnull String reason) {
        try {
            Path moved = file.resolveSibling(FILE_NAME + ".corrupt-" + System.currentTimeMillis());
            Files.move(file, moved, StandardCopyOption.REPLACE_EXISTING);
            LOG.warning("[saved-prefab-catalog] " + reason
                    + " — moved corrupt file to " + moved + ", starting empty");
        } catch (IOException ioe) {
            LOG.log(Level.WARNING, "[saved-prefab-catalog] failed to move corrupt file aside", ioe);
        }
        return new SavedPrefabCatalog(file, new LinkedHashMap<>());
    }

    /** Append a new entry, or replace an existing one with the same id. Persists to disk. */
    public synchronized void put(@Nonnull Entry entry) {
        byId.put(entry.id(), entry);
        persist();
    }

    /** Lookup by id; null if not present. */
    @Nullable
    public synchronized Entry get(@Nonnull String id) {
        return byId.get(id);
    }

    /** Snapshot of all entries in insertion order. Immutable. */
    @Nonnull
    public synchronized List<Entry> all() {
        return List.copyOf(byId.values());
    }

    public synchronized int size() {
        return byId.size();
    }

    /** Apply a mutation to an existing entry. Returns the new entry, or null if id missing. */
    @Nullable
    public synchronized Entry update(@Nonnull String id, @Nonnull java.util.function.Function<Entry, Entry> mutator) {
        Entry current = byId.get(id);
        if (current == null) return null;
        Entry next = mutator.apply(current);
        Objects.requireNonNull(next, "mutator must not return null");
        byId.put(id, next);
        persist();
        return next;
    }

    private void persist() {
        try {
            Files.createDirectories(file.getParent());
            Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
            String json = render();
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            LOG.log(Level.WARNING, "[saved-prefab-catalog] persist failed for " + file, e);
        } catch (UnsupportedOperationException atomicUnsupported) {
            // Some filesystems (Windows network shares) don't support ATOMIC_MOVE.
            // Fall back to non-atomic replace.
            try {
                Path tmp = file.resolveSibling(FILE_NAME + ".tmp");
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException e) {
                LOG.log(Level.WARNING, "[saved-prefab-catalog] persist fallback failed for " + file, e);
            }
        }
    }

    /** Render the in-memory state to a stable, human-readable JSON string. */
    @Nonnull
    String render() {
        StringBuilder b = new StringBuilder(512 + byId.size() * 384);
        b.append("{\n");
        b.append("  \"version\": ").append(CATALOG_VERSION).append(",\n");
        b.append("  \"prefabs\": [");
        boolean first = true;
        for (Entry e : byId.values()) {
            if (!first) b.append(',');
            first = false;
            b.append("\n    ").append(entryToJson(e));
        }
        b.append("\n  ]\n}\n");
        return b.toString();
    }

    // ----- serialisation ------------------------------------------------------------------

    @Nonnull
    private static String entryToJson(@Nonnull Entry e) {
        StringBuilder b = new StringBuilder(512);
        b.append('{');
        b.append("\"id\":\"").append(esc(e.id())).append("\",");
        b.append("\"style\":{");
        b.append("\"label\":\"").append(esc(e.style().label())).append("\",");
        b.append("\"description\":\"").append(esc(e.style().description())).append("\",");
        b.append("\"vibe_tags\":[");
        for (int i = 0; i < e.style().vibeTags().size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(esc(e.style().vibeTags().get(i))).append('"');
        }
        b.append("]},");
        b.append("\"footprint\":[").append(e.footprintLength()).append(',').append(e.footprintWidth()).append("],");
        b.append("\"height\":").append(e.height()).append(',');
        b.append("\"blocks_used\":").append(e.blocksUsed()).append(',');
        b.append("\"tags\":[");
        for (int i = 0; i < e.tags().size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(esc(e.tags().get(i))).append('"');
        }
        b.append("],");
        b.append("\"rating\":").append(e.rating()).append(',');
        b.append("\"comments\":[");
        for (int i = 0; i < e.comments().size(); i++) {
            if (i > 0) b.append(',');
            Comment c = e.comments().get(i);
            b.append("{\"by\":\"").append(esc(c.by())).append("\",")
                    .append("\"at\":\"").append(esc(c.at())).append("\",")
                    .append("\"text\":\"").append(esc(c.text())).append("\"}");
        }
        b.append("],");
        b.append("\"saved_at\":\"").append(esc(e.savedAt())).append("\",");
        b.append("\"saved_by\":\"").append(esc(e.savedBy())).append("\",");
        b.append("\"prefab_path\":\"").append(esc(e.prefabPath())).append("\",");
        b.append("\"source\":\"").append(esc(e.source())).append("\",");
        b.append("\"spec\":").append(BuildingSpecJson.toJson(e.spec()));
        b.append('}');
        return b.toString();
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Entry entryFromMap(Object raw) {
        if (!(raw instanceof Map<?, ?> obj)) return null;
        try {
            Map<String, Object> typed = (Map<String, Object>) obj;
            String id = strOrEmpty(typed.get("id"));
            if (id.isEmpty()) return null;
            BuildingSpec.Style style = styleFromMap((Map<String, Object>) typed.get("style"));
            int[] fp = intArr2(typed.get("footprint"));
            int height = intOf(typed.get("height"));
            int blocksUsed = intOf(typed.get("blocks_used"));
            List<String> tags = stringList(typed.get("tags"));
            int rating = intOf(typed.get("rating"));
            List<Comment> comments = commentsFromList(typed.get("comments"));
            String savedAt = strOrEmpty(typed.get("saved_at"));
            String savedBy = strOrEmpty(typed.get("saved_by"));
            String prefabPath = strOrEmpty(typed.get("prefab_path"));
            String source = strOrEmpty(typed.get("source"));
            if (source.isEmpty()) source = "overseer";
            BuildingSpec spec = BuildingSpecJson.fromMap((Map<String, Object>) typed.get("spec"));
            return new Entry(id, style, fp[0], fp[1], height, blocksUsed,
                    tags, rating, comments, savedAt, savedBy, prefabPath, source, spec);
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Nonnull
    @SuppressWarnings("unchecked")
    private static BuildingSpec.Style styleFromMap(@Nullable Map<String, Object> m) {
        if (m == null) return new BuildingSpec.Style("", "", List.of());
        return new BuildingSpec.Style(
                strOrEmpty(m.get("label")),
                strOrEmpty(m.get("description")),
                stringList(m.get("vibe_tags")));
    }

    @Nonnull
    private static List<Comment> commentsFromList(Object node) {
        if (!(node instanceof List<?> raw)) return List.of();
        List<Comment> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (!(item instanceof Map<?, ?> obj)) continue;
            out.add(new Comment(
                    strOrEmpty(obj.get("by")),
                    strOrEmpty(obj.get("at")),
                    strOrEmpty(obj.get("text"))));
        }
        return out;
    }

    @Nonnull
    private static List<String> stringList(Object node) {
        if (!(node instanceof List<?> raw)) return List.of();
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item instanceof String s) out.add(s);
        }
        return out;
    }

    @Nonnull
    private static int[] intArr2(Object node) {
        if (node instanceof List<?> raw && raw.size() == 2) {
            return new int[]{intOf(raw.get(0)), intOf(raw.get(1))};
        }
        return new int[]{0, 0};
    }

    @Nonnull
    private static String strOrEmpty(Object v) {
        return v instanceof String s ? s : "";
    }

    private static int intOf(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return 0; }
        }
        return 0;
    }

    @Nonnull
    private static String esc(@Nullable String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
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

    /** Helper for tools that need the ISO-8601 timestamp shape we use for saved_at + comment.at. */
    @Nonnull
    public static String nowIso() {
        return Instant.now().toString();
    }
}
