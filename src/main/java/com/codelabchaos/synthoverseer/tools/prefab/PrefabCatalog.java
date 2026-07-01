package com.codelabchaos.synthoverseer.tools.prefab;

import com.codelabchaos.synthoverseer.llm.Json;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * In-memory index of every Hytale-shipped prefab, loaded once at plugin {@code setup()}
 * from the bundled JSON resource at
 * {@code resources/synthoverseer/tool-data/prefabs/prefabs-index.json}.
 *
 * <p>The JSON file is generated in synthborn-basecamp by
 * {@code tools/refs/prefabs/index-hytale-prefabs.js}. Use its {@code --plugin-json-out}
 * option to refresh this packaged tool-data copy after Hytale ships new prefabs.
 *
 * <p>Each entry has:
 * <ul>
 *   <li>{@code id} — path under {@code _Assets/Server/Prefabs/} without {@code .prefab.json}
 *       (the form {@code PrefabStore.getAssetPrefab(...)} accepts).</li>
 *   <li>{@code category} — top-level dir (Cave, Dungeon, Monuments, …).</li>
 *   <li>{@code subcategory} — remaining path segments.</li>
 *   <li>{@code anchor} — {@code [x, y, z]} from the prefab's anchor fields.</li>
 *   <li>{@code block_count} — number of blocks in the prefab.</li>
 *   <li>{@code footprint} — {@code {min, max, size}} bounding box.</li>
 *   <li>{@code top_blocks} — up to 5 most-used block ids with their counts.</li>
 * </ul>
 *
 * <p>Loading failures are non-fatal: a missing resource logs a warning and the catalog stays
 * empty; the search/details tools return empty results without crashing.
 */
public final class PrefabCatalog {

    private static final Logger LOG = Logger.getLogger(PrefabCatalog.class.getName());
    private static final String RESOURCE_PATH = "/synthoverseer/tool-data/prefabs/prefabs-index.json";

    public record Footprint(int[] min, int[] max, int[] size) {}
    public record TopBlock(@Nonnull String name, int count) {}

    public record Entry(
            @Nonnull String id,
            @Nonnull String category,
            @Nonnull String subcategory,
            int[] anchor,
            int blockCount,
            @Nullable Footprint footprint,
            @Nonnull List<TopBlock> topBlocks) {}

    private final List<Entry> entries;
    private final Map<String, Entry> byId;

    private PrefabCatalog(@Nonnull List<Entry> entries) {
        this.entries = List.copyOf(entries);
        Map<String, Entry> map = new HashMap<>(entries.size() * 2);
        for (Entry e : entries) map.put(e.id(), e);
        this.byId = Collections.unmodifiableMap(map);
    }

    @Nonnull
    public static PrefabCatalog load() {
        try (InputStream in = PrefabCatalog.class.getResourceAsStream(RESOURCE_PATH)) {
            if (in == null) {
                LOG.warning("[prefab-catalog] resource not found at " + RESOURCE_PATH
                        + " — search/details tools will return empty results");
                return new PrefabCatalog(List.of());
            }
            String json = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            Object root = Json.parse(json);
            if (!(root instanceof Map<?, ?> rootObj)) {
                LOG.warning("[prefab-catalog] root is not a JSON object — catalog empty");
                return new PrefabCatalog(List.of());
            }
            Object listNode = rootObj.get("prefabs");
            if (!(listNode instanceof List<?> rawList)) {
                LOG.warning("[prefab-catalog] 'prefabs' key missing or not a list — catalog empty");
                return new PrefabCatalog(List.of());
            }
            List<Entry> out = new ArrayList<>(rawList.size());
            for (Object raw : rawList) {
                Entry e = toEntry(raw);
                if (e != null) out.add(e);
            }
            LOG.info("[prefab-catalog] loaded " + out.size() + " prefab entries");
            return new PrefabCatalog(out);
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.WARNING, "[prefab-catalog] failed to load " + RESOURCE_PATH, e);
            return new PrefabCatalog(List.of());
        }
    }

    @Nullable
    @SuppressWarnings("unchecked")
    private static Entry toEntry(@Nullable Object raw) {
        if (!(raw instanceof Map<?, ?> obj)) return null;
        try {
            String id = strOrEmpty(obj.get("id"));
            String category = strOrEmpty(obj.get("category"));
            String subcategory = strOrEmpty(obj.get("subcategory"));
            int[] anchor = intArr3(obj.get("anchor"));
            int blockCount = intOf(obj.get("block_count"));

            Footprint fp = null;
            Object fpNode = obj.get("footprint");
            if (fpNode instanceof Map<?, ?> fpObj) {
                int[] min = intArr3(fpObj.get("min"));
                int[] max = intArr3(fpObj.get("max"));
                int[] size = intArr3(fpObj.get("size"));
                fp = new Footprint(min, max, size);
            }

            List<TopBlock> top = new ArrayList<>();
            Object topNode = obj.get("top_blocks");
            if (topNode instanceof List<?> topList) {
                for (Object tb : topList) {
                    if (!(tb instanceof Map<?, ?> tbObj)) continue;
                    String name = strOrEmpty(tbObj.get("name"));
                    int count = intOf(tbObj.get("count"));
                    if (!name.isEmpty()) top.add(new TopBlock(name, count));
                }
            }

            return new Entry(id, category, subcategory, anchor, blockCount, fp, List.copyOf(top));
        } catch (RuntimeException ignored) {
            return null;
        }
    }

    @Nonnull
    public List<Entry> all() {
        return entries;
    }

    @Nullable
    public Entry get(@Nonnull String id) {
        return byId.get(id);
    }

    public int size() {
        return entries.size();
    }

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

    private static int[] intArr3(Object v) {
        if (v instanceof List<?> list && list.size() == 3) {
            return new int[]{intOf(list.get(0)), intOf(list.get(1)), intOf(list.get(2))};
        }
        return new int[]{0, 0, 0};
    }
}
