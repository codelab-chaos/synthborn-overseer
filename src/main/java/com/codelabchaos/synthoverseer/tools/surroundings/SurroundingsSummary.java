package com.codelabchaos.synthoverseer.tools.surroundings;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Pure value object the tool builds while scanning the voxel sphere; serialises to the JSON
 * shape documented in Story 2.7. Kept separate from the SDK-touching scan code so the
 * compression logic stays unit-testable without a running server.
 *
 * <h2>Output shape</h2>
 *
 * <pre>{@code
 * {
 *   "center": [cx, cy, cz],
 *   "radius": 4,
 *   "voxels_scanned": 268,
 *   "unloaded_chunks": 0,
 *   "histogram": { "Air": 245, "Grass": 15, "block_92": 3, ... },
 *   "notable": [
 *     { "id": "Wood_Trunk_Oak", "count": 3, "near": "N 3-5" },
 *     { "id": "Ore_Copper",    "count": 2, "near": "below -2 to -3" }
 *   ],
 *   "y_profile": "+2:Air | +1:Air | 0:Air[player] | -1:Grass | -2:Dirt+Stone | -3:Stone+Ore_Copper"
 * }
 * }</pre>
 *
 * Histograms and per-layer counts use the human-readable name from {@link BlockNameRegistry}
 * (falls back to {@code block_<id>} for ids we can't resolve yet). LLM still reasons about
 * counts even without names — but names make the prompt budget cheaper because they re-use
 * tokens the model already knows from the lore primer.
 */
public final class SurroundingsSummary {

    /** Compass octant + relative-y bucket entry. */
    public record Notable(@Nonnull String id, int count, @Nonnull String near) {}

    private final int cx;
    private final int cy;
    private final int cz;
    private final int radius;

    /** name → total count across the whole sphere. */
    private final Map<String, Integer> histogram = new HashMap<>();
    /** (name, octant) → count + min/max dy and min/max range. */
    private final Map<String, OctantStats> nonAirByOctant = new HashMap<>();
    /** Per-y-layer name → count, keyed by relative y. */
    private final TreeMap<Integer, Map<String, Integer>> perYLayer = new TreeMap<>();

    private int voxelsScanned = 0;
    private int unloadedChunks = 0;

    public SurroundingsSummary(int cx, int cy, int cz, int radius) {
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        this.radius = radius;
    }

    public void addVoxel(int wx, int wy, int wz, @Nonnull String name, boolean isAir) {
        voxelsScanned++;
        histogram.merge(name, 1, Integer::sum);

        int dy = wy - cy;
        perYLayer
                .computeIfAbsent(dy, k -> new HashMap<>())
                .merge(name, 1, Integer::sum);

        if (!isAir) {
            String octant = octantOf(wx - cx, wz - cz, dy);
            String key = name + "|" + octant;
            OctantStats stats = nonAirByOctant.computeIfAbsent(key, k -> new OctantStats(name, octant));
            stats.count++;
            int range = (int) Math.round(Math.sqrt((wx - cx) * (wx - cx) + (wz - cz) * (wz - cz) + dy * dy));
            if (range < stats.minRange) stats.minRange = range;
            if (range > stats.maxRange) stats.maxRange = range;
            if (dy < stats.minDy) stats.minDy = dy;
            if (dy > stats.maxDy) stats.maxDy = dy;
        }
    }

    public void noteUnloadedChunk() {
        unloadedChunks++;
    }

    /**
     * Serialise to the JSON the tool returns. Hand-built (no library) to match the rest of
     * the codebase's style and avoid pulling Jackson into the LLM hot path.
     */
    @Nonnull
    public String toJson() {
        StringBuilder b = new StringBuilder(512);
        b.append('{');
        b.append("\"center\":[").append(cx).append(',').append(cy).append(',').append(cz).append("],");
        b.append("\"radius\":").append(radius).append(',');
        b.append("\"voxels_scanned\":").append(voxelsScanned).append(',');
        b.append("\"unloaded_chunks\":").append(unloadedChunks).append(',');

        b.append("\"histogram\":{");
        boolean first = true;
        // Sort entries by count desc, then by name asc, for stable LLM-friendly output.
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(histogram.entrySet());
        sorted.sort((a, c) -> {
            int byCount = Integer.compare(c.getValue(), a.getValue());
            return byCount != 0 ? byCount : a.getKey().compareTo(c.getKey());
        });
        for (Map.Entry<String, Integer> e : sorted) {
            if (!first) b.append(',');
            first = false;
            b.append('"').append(escape(e.getKey())).append("\":").append(e.getValue());
        }
        b.append("},");

        b.append("\"notable\":[");
        List<Notable> notables = topNotable(8);
        for (int i = 0; i < notables.size(); i++) {
            if (i > 0) b.append(',');
            Notable n = notables.get(i);
            b.append("{\"id\":\"").append(escape(n.id())).append('"');
            b.append(",\"count\":").append(n.count());
            b.append(",\"near\":\"").append(escape(n.near())).append("\"}");
        }
        b.append("],");

        b.append("\"y_profile\":\"").append(escape(buildYProfile())).append('"');
        b.append('}');
        return b.toString();
    }

    @Nonnull
    private List<Notable> topNotable(int limit) {
        // Sum counts per (name, octant), pick top by count.
        List<OctantStats> all = new ArrayList<>(nonAirByOctant.values());
        all.sort((a, c) -> Integer.compare(c.count, a.count));
        List<Notable> out = new ArrayList<>(Math.min(limit, all.size()));
        for (int i = 0; i < all.size() && out.size() < limit; i++) {
            OctantStats s = all.get(i);
            out.add(new Notable(s.name, s.count, formatNear(s)));
        }
        return out;
    }

    @Nonnull
    private String buildYProfile() {
        if (perYLayer.isEmpty()) return "(empty)";
        // Iterate from highest dy to lowest so the LLM reads top-down naturally.
        StringBuilder line = new StringBuilder();
        boolean first = true;
        for (Integer dy : perYLayer.descendingKeySet()) {
            if (!first) line.append(" | ");
            first = false;
            line.append(dy >= 0 ? "+" : "").append(dy);
            if (dy == 0) line.append("[player]");
            line.append(':');
            // Top 2 names at this layer.
            List<Map.Entry<String, Integer>> layer = new ArrayList<>(perYLayer.get(dy).entrySet());
            layer.sort((a, c) -> Integer.compare(c.getValue(), a.getValue()));
            for (int i = 0; i < layer.size() && i < 2; i++) {
                if (i > 0) line.append('+');
                line.append(layer.get(i).getKey());
            }
            if (layer.size() > 2) line.append("…");
        }
        return line.toString();
    }

    @Nonnull
    private static String octantOf(int dx, int dz, int dy) {
        // Strong vertical bias when dy dominates — "below"/"above" is clearer than "NE" for
        // a vertical column of ore. Otherwise pick a compass-octant from dx/dz.
        if (Math.abs(dy) > Math.max(Math.abs(dx), Math.abs(dz))) {
            return dy < 0 ? "below" : "above";
        }
        // 8-wind compass from (dx, dz). +x = E, +z = S (Hytale convention used elsewhere in
        // this codebase; if convention turns out flipped we can rotate the labels).
        double angle = Math.toDegrees(Math.atan2(dz, dx));
        if (angle < 0) angle += 360.0;
        // Octants: E (0), SE (45), S (90), SW (135), W (180), NW (225), N (270), NE (315).
        String[] labels = {"E", "SE", "S", "SW", "W", "NW", "N", "NE"};
        int idx = ((int) Math.round(angle / 45.0)) % 8;
        return labels[idx];
    }

    @Nonnull
    private static String formatNear(@Nonnull OctantStats s) {
        if ("above".equals(s.octant) || "below".equals(s.octant)) {
            // Use the dy bucket for vertical hits ("below -2 to -4").
            if (s.minDy == s.maxDy) return s.octant + " " + s.minDy;
            return s.octant + " " + s.minDy + " to " + s.maxDy;
        }
        if (s.minRange == s.maxRange) return s.octant + " " + s.minRange;
        return s.octant + " " + s.minRange + "-" + s.maxRange;
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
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

    private static final class OctantStats {
        final String name;
        final String octant;
        int count = 0;
        int minRange = Integer.MAX_VALUE;
        int maxRange = Integer.MIN_VALUE;
        int minDy = Integer.MAX_VALUE;
        int maxDy = Integer.MIN_VALUE;

        OctantStats(@Nonnull String name, @Nonnull String octant) {
            this.name = name;
            this.octant = octant;
        }
    }
}
