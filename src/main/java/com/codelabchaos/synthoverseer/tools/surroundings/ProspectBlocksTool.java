package com.codelabchaos.synthoverseer.tools.surroundings;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Deep voxel scan — exhaustively reads every block in a cube around the player, then filters
 * down to only the {@link NotableBlockClassifier notable} categories before returning. The
 * complement to {@code query_surroundings} (sonar): sonar finds what's visible at the
 * surface of the player's open space; this tool finds what's <b>buried</b> behind walls,
 * underground, or otherwise out of line-of-sight reach.
 *
 * <p>Use cases the LLM would reach for this over sonar:
 * <ul>
 *   <li>"Is there copper ore nearby?" — copper is usually inside rock, sonar can't see it.</li>
 *   <li>"What's underground at my feet?" — sonar paint-fills a room; prospect drills.</li>
 *   <li>"Are there any chests in this area?" — even ones behind walls.</li>
 *   <li>"Where's the nearest water?" — fluids reachable or not.</li>
 * </ul>
 *
 * <h2>Output</h2>
 *
 * Per notable block id: count + a capped list of relative-coord positions (the closest
 * {@link #MAX_POSITIONS_PER_ID} to the player by Chebyshev distance). Generic terrain
 * (Rock_*, Dirt_*, Grass_*, Sand_*, Air, etc.) is dropped entirely. For a r=10 cube of
 * mostly stone with three copper veins, payload is a handful of entries — not 9261 voxels.
 *
 * <pre>{@code
 * {
 *   "center": [-145, 121, 157],
 *   "radius": 10,
 *   "voxels_scanned": 9261,
 *   "unloaded_chunks": 0,
 *   "categories_requested": null,        // or ["ore","furniture_chest"]
 *   "notable_blocks": [
 *     { "id": "Ore_Copper",      "category": "ore",             "count": 7,
 *       "positions": [[2,-3,4],[2,-3,5],...] },
 *     { "id": "Furniture_Chest_Crude_Small", "category": "furniture_chest", "count": 1,
 *       "positions": [[8,-1,2]] }
 *   ]
 * }
 * }</pre>
 *
 * <h2>Bounds & safety</h2>
 *
 * <ul>
 *   <li>Radius capped at {@link #HARD_MAX_RADIUS} = 12 (cube = 25³ = 15,625 voxels). Bigger
 *       than this is rarely useful and burns world-thread time.</li>
 *   <li>Read-only. Default-deny via the tool registry like every other tool.</li>
 *   <li>Runs on the world thread via the usual {@code world.execute(...)} hop.</li>
 *   <li>Per-voxel reads are O(1) hashmap lookups; r=10 scan completes in &lt; 10 ms.</li>
 *   <li>Optional {@code categories} filter lets the LLM ask for just one category
 *       ({@code "ore"}) when it's confident — saves output bytes when the player asked
 *       a focused question.</li>
 * </ul>
 */
public final class ProspectBlocksTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ProspectBlocksTool.class.getName());

    public static final String NAME = "prospect_blocks";

    private static final int HARD_MAX_RADIUS = 12;
    private static final int DEFAULT_RADIUS = 8;
    private static final int MAX_POSITIONS_PER_ID = 8;
    private static final long WORLD_HOP_TIMEOUT_MS = 6_000L;

    private static final String DESCRIPTION =
            "Deep voxel scan around the player — finds NOTABLE blocks (ore, wood trunks, "
                    + "chests, benches, doors, plants, fluids) even when they're buried behind "
                    + "walls, underground, or out of line-of-sight reach. Complements "
                    + "query_surroundings: that one finds what's visible at the surface of the "
                    + "open space (sonar); this one drills through everything. Generic terrain "
                    + "(stone, dirt, grass, sand, air) is filtered out before returning, so the "
                    + "payload stays small even for r=10 scans. Use when the player asks about "
                    + "ore deposits, hidden chests, what's underground, where to dig.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + HARD_MAX_RADIUS
                    + ",\"description\":\"Cube half-extent in blocks (default " + DEFAULT_RADIUS
                    + ", max " + HARD_MAX_RADIUS + "). Cube volume = (2r+1)³.\"},"
                    + "\"categories\":{\"type\":\"array\",\"items\":{\"type\":\"string\","
                    + "\"enum\":[\"ore\",\"wood_trunk\",\"furniture_chest\",\"bench\",\"door\","
                    + "\"plant_fruit\",\"plant\",\"fluid\"]},\"description\":\"Restrict the scan "
                    + "to a subset of notable categories. Omit for all categories. Use this "
                    + "when the player asked a focused question (e.g. 'find me copper' → "
                    + "categories=['ore']) to save tokens.\"}"
                    + "},"
                    + "\"required\":[]}";

    private final BlockNameRegistry names = new BlockNameRegistry();

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, false);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — prospect_blocks requires an in-game caller\"}";
        }

        int requestedRadius = parseIntArg(args.get("radius"), DEFAULT_RADIUS);
        int radius = Math.max(1, Math.min(requestedRadius, HARD_MAX_RADIUS));

        Set<String> categoryFilter = parseCategoryFilter(args.get("categories"));

        World world = context.world();
        Store<EntityStore> store = context.store();

        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(scanOnWorldThread(playerEntity, store, world, radius, categoryFilter));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[prospect_blocks] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: " + escape(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    /** Runs on the world thread. Cube scan with notable-only filter. */
    @Nonnull
    private String scanOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull Store<EntityStore> store,
                                     @Nonnull World world,
                                     int radius,
                                     @Nonnull Set<String> categoryFilter) {
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null) {
            return "{\"error\":\"player has no TransformComponent — cannot determine position\"}";
        }
        Vector3d pos = transform.getPosition();
        int cx = (int) Math.floor(pos.x);
        int cy = (int) Math.floor(pos.y);
        int cz = (int) Math.floor(pos.z);

        Map<Long, WorldChunk> chunkCache = new HashMap<>(32);
        Set<Long> unloadedSeen = new HashSet<>(8);

        // name → bucket aggregating count + positions
        Map<String, Bucket> hits = new HashMap<>();
        int voxelsScanned = 0;
        long t0 = System.nanoTime();

        for (int dy = -radius; dy <= radius; dy++) {
            int wy = cy + dy;
            if (wy < 0 || wy > 255) continue;
            for (int dx = -radius; dx <= radius; dx++) {
                int wx = cx + dx;
                for (int dz = -radius; dz <= radius; dz++) {
                    int wz = cz + dz;
                    long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                    WorldChunk chunk = chunkCache.get(chunkKey);
                    if (chunk == null) {
                        if (unloadedSeen.contains(chunkKey)) continue;
                        chunk = world.getChunkIfLoaded(chunkKey);
                        if (chunk == null) {
                            unloadedSeen.add(chunkKey);
                            continue;
                        }
                        chunkCache.put(chunkKey, chunk);
                    }
                    int blockId;
                    try {
                        blockId = chunk.getBlock(wx & 31, wy, wz & 31);
                    } catch (Throwable t) {
                        continue;
                    }
                    voxelsScanned++;
                    String name = names.name(blockId);
                    String category = NotableBlockClassifier.categoryOf(name);
                    if (category == null) continue;
                    if (!categoryFilter.isEmpty() && !categoryFilter.contains(category)) continue;
                    Bucket bucket = hits.computeIfAbsent(name, k -> new Bucket(category));
                    bucket.add(dx, dy, dz);
                }
            }
        }

        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;
        LOG.info("[prospect_blocks] r=" + radius + " cx,cy,cz=" + cx + "," + cy + "," + cz
                + " voxels=" + voxelsScanned + " distinct_notables=" + hits.size()
                + " chunks=" + (chunkCache.size() + unloadedSeen.size())
                + " unloaded=" + unloadedSeen.size()
                + " filter=" + (categoryFilter.isEmpty() ? "all" : categoryFilter)
                + " elapsed=" + elapsedMs + "ms");

        return buildResponse(cx, cy, cz, radius, voxelsScanned, unloadedSeen.size(),
                categoryFilter, hits);
    }

    @Nonnull
    private static String buildResponse(int cx, int cy, int cz, int radius,
                                        int voxelsScanned, int unloadedChunks,
                                        @Nonnull Set<String> categoryFilter,
                                        @Nonnull Map<String, Bucket> hits) {
        // Sort buckets by count desc, then name asc, for stable LLM-readable output.
        List<Map.Entry<String, Bucket>> sorted = new ArrayList<>(hits.entrySet());
        sorted.sort((a, b) -> {
            int byCount = Integer.compare(b.getValue().count, a.getValue().count);
            return byCount != 0 ? byCount : a.getKey().compareTo(b.getKey());
        });

        StringBuilder b = new StringBuilder(512 + hits.size() * 200);
        b.append('{');
        b.append("\"center\":[").append(cx).append(',').append(cy).append(',').append(cz).append("],");
        b.append("\"radius\":").append(radius).append(',');
        b.append("\"voxels_scanned\":").append(voxelsScanned).append(',');
        b.append("\"unloaded_chunks\":").append(unloadedChunks).append(',');

        b.append("\"categories_requested\":");
        if (categoryFilter.isEmpty()) {
            b.append("null");
        } else {
            b.append('[');
            int i = 0;
            for (String cat : categoryFilter) {
                if (i++ > 0) b.append(',');
                b.append('"').append(escape(cat)).append('"');
            }
            b.append(']');
        }
        b.append(',');

        b.append("\"notable_blocks\":[");
        for (int i = 0; i < sorted.size(); i++) {
            if (i > 0) b.append(',');
            Map.Entry<String, Bucket> e = sorted.get(i);
            Bucket bucket = e.getValue();
            b.append("{\"id\":\"").append(escape(e.getKey())).append('"');
            b.append(",\"category\":\"").append(escape(bucket.category)).append('"');
            b.append(",\"count\":").append(bucket.count);
            b.append(",\"positions\":[");
            // Truncate to MAX_POSITIONS_PER_ID closest entries (by Chebyshev distance).
            List<int[]> shown = bucket.closest(MAX_POSITIONS_PER_ID);
            for (int j = 0; j < shown.size(); j++) {
                if (j > 0) b.append(',');
                int[] p = shown.get(j);
                b.append('[').append(p[0]).append(',').append(p[1]).append(',').append(p[2]).append(']');
            }
            b.append(']');
            if (bucket.count > shown.size()) {
                b.append(",\"positions_truncated\":true");
            }
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    /** Per-block-name aggregator with capped position list. */
    private static final class Bucket {
        final String category;
        int count = 0;
        final List<int[]> positions = new ArrayList<>();

        Bucket(@Nonnull String category) {
            this.category = category;
        }

        void add(int dx, int dy, int dz) {
            count++;
            positions.add(new int[]{dx, dy, dz});
        }

        /** Return the N positions closest to the origin by Chebyshev (max-axis) distance. */
        @Nonnull
        List<int[]> closest(int n) {
            if (positions.size() <= n) {
                return positions;
            }
            List<int[]> copy = new ArrayList<>(positions);
            copy.sort((a, b) -> Integer.compare(chebyshev(a), chebyshev(b)));
            return new ArrayList<>(copy.subList(0, n));
        }

        private static int chebyshev(int[] p) {
            return Math.max(Math.max(Math.abs(p[0]), Math.abs(p[1])), Math.abs(p[2]));
        }
    }

    @Nonnull
    private static Set<String> parseCategoryFilter(Object raw) {
        if (raw == null) return Collections.emptySet();
        Set<String> out = new HashSet<>();
        if (raw instanceof Collection<?> coll) {
            for (Object o : coll) {
                if (o instanceof String s && !s.isBlank()) out.add(s.trim().toLowerCase());
            }
        } else if (raw instanceof String s && !s.isBlank()) {
            for (String part : s.split(",")) {
                String t = part.trim().toLowerCase();
                if (!t.isEmpty()) out.add(t);
            }
        }
        return out;
    }

    private static int parseIntArg(Object raw, int fallback) {
        if (raw == null) return fallback;
        if (raw instanceof Number n) return n.intValue();
        if (raw instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    @Nonnull
    private static String escape(String s) {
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
