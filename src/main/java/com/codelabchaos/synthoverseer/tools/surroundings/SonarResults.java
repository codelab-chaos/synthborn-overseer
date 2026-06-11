package com.codelabchaos.synthoverseer.tools.surroundings;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Sonar-style structural snapshot of the air space around the player. The scan bounces off
 * the first hard object in every direction and returns a 3D "image" of the visible blocks.
 * Replaces the prior histogram-based summary (Story 2.7).
 *
 * <h2>Algorithm intuition</h2>
 *
 * <ul>
 *   <li>BFS starts at the player's voxel and expands through <b>air only</b> in 6 directions —
 *       like sound propagating through gas until it hits a wall.</li>
 *   <li>Every <b>solid</b> voxel adjacent to explored air is recorded once in the boundary —
 *       the "echo" returning from a surface. BFS never expands <i>through</i> solid; that's
 *       the "stop at the first hard object" semantics. We never describe blocks the player
 *       couldn't see or reach without mining.</li>
 *   <li>Boundary voxels with names matching notable prefixes (ore, wood-trunk, chest, bench,
 *       door, plant, fluid) get their full id emitted; everything else is just position.</li>
 * </ul>
 *
 * <h2>Why it's compact</h2>
 *
 * In a cave, payload size = surface area of the cave (~few hundred entries). In an open field,
 * BFS fills the radius cap but the boundary is just the ground disk underfoot — still small.
 * Worst case is a "shell room" with surfaces in every direction, capped by the radius. A
 * 50³ scan that would be ~125k voxels in a dense list becomes hundreds or low thousands in a
 * boundary list.
 *
 * <h2>Output shape (compact JSON; LLM consumes structured data, not ASCII art)</h2>
 *
 * <pre>{@code
 * {
 *   "center": [cx, cy, cz],
 *   "scan_radius": 16,
 *   "open_voxels": 247,
 *   "open_bbox": {"min": [-5,-1,-3], "max": [5,2,4]},
 *   "boundary": [
 *     [3, 0, 0],
 *     [3, 1, 0],
 *     {"at": [5, -2, 3], "id": "Ore_Copper"},
 *     [3, 2, 0],
 *     {"at": [0, 0, 4], "id": "Wood_Trunk_Oak"},
 *     ...
 *   ],
 *   "notable_count": 2,
 *   "hit_radius_cap": false,
 *   "unloaded_chunks": 0
 * }
 * }</pre>
 *
 * <p>{@code boundary} is a mixed array: non-notable cells emit as compact {@code [dx,dy,dz]}
 * triples (the common case — anonymous wall/floor/ceiling cells) and notable cells emit as
 * {@code {"at":[dx,dy,dz],"id":"..."}} objects (ore, wood-trunk, chest, bench, door, plant,
 * fluid). Single array, no cross-referencing, dense in the common case. {@code notable_count}
 * surfaces the named-cell count up-front so the LLM can scan-summarise without iterating.
 */
public final class SonarResults {

    /**
     * Per-ray hit record for the camera-view grid. {@code d} is the Euclidean ray distance
     * at which the ray first hit a non-air block; {@code id} is that block's name. A "no hit"
     * within {@code max_distance} is represented by a {@code null} cell in the grid.
     */
    public record RayHit(double d, @Nonnull String id) {}

    /** Camera view bundle attached to the surroundings response. */
    public record CameraView(double yawDeg, double pitchDeg,
                             @Nonnull String source, long ageMillis,
                             int fovDeg, int cols, int rows, int maxDistance,
                             @Nonnull RayHit[][] grid) {}

    /**
     * Nearby entity record. Entities live in the {@code EntityChunk} subsystem (separate
     * from the {@code BlockChunk} voxel grid), so they don't show up in BFS boundary or
     * camera-view raycasts — those only sample the block grid. Candles, torches, dropped
     * items, NPCs, and animals all live here.
     */
    public record NearbyEntity(int dx, int dy, int dz, @Nonnull String kind) {}

    private final int cx;
    private final int cy;
    private final int cz;
    private final int scanRadius;

    private int openVoxels = 0;
    private int unloadedChunks = 0;
    private boolean hitRadiusCap = false;
    private boolean stitched = false;
    private int tilesScanned = 1;
    private int tilesCapped = 0;
    private long elapsedMs = -1;

    // Open-space bounding box (initialized to "no points yet").
    private int openMinX = Integer.MAX_VALUE, openMinY = Integer.MAX_VALUE, openMinZ = Integer.MAX_VALUE;
    private int openMaxX = Integer.MIN_VALUE, openMaxY = Integer.MIN_VALUE, openMaxZ = Integer.MIN_VALUE;

    // Boundary cells (one entry per solid voxel adjacent to explored air). Notable cells
    // (ore / wood-trunk / chest / bench / door / plant / fluid) carry their id inline;
    // non-notable cells emit as compact [dx,dy,dz] triples in the JSON output to keep
    // the common case cheap.
    private final List<int[]> boundary = new ArrayList<>(256);
    private final List<String> boundaryIds = new ArrayList<>(256); // parallel; null for non-notable
    private final Map<String, Integer> boundaryBlockCounts = new LinkedHashMap<>();
    private final Map<String, Integer> boundaryCategoryCounts = new LinkedHashMap<>();
    private int notableCount = 0;

    // Optional camera-view bundle.
    private CameraView camera;

    // Nearby entities (candles, torches, dropped items, NPCs, …) — not in the voxel grid.
    private final List<NearbyEntity> nearbyEntities = new ArrayList<>(16);

    public SonarResults(int cx, int cy, int cz, int scanRadius) {
        this.cx = cx;
        this.cy = cy;
        this.cz = cz;
        this.scanRadius = scanRadius;
    }

    /** Called for each AIR voxel the BFS reaches. Updates open count + bbox. */
    public void recordOpen(int dx, int dy, int dz) {
        openVoxels++;
        if (dx < openMinX) openMinX = dx; if (dx > openMaxX) openMaxX = dx;
        if (dy < openMinY) openMinY = dy; if (dy > openMaxY) openMaxY = dy;
        if (dz < openMinZ) openMinZ = dz; if (dz > openMaxZ) openMaxZ = dz;
    }

    /** Called once per SOLID voxel adjacent to explored air (deduped by caller). */
    public void recordBoundary(int dx, int dy, int dz, @Nonnull String blockName) {
        boundary.add(new int[]{dx, dy, dz});
        boundaryBlockCounts.merge(blockName, 1, Integer::sum);
        String category = boundaryCategory(blockName);
        if (category != null) boundaryCategoryCounts.merge(category, 1, Integer::sum);
        if (isNotable(blockName)) {
            boundaryIds.add(blockName);
            notableCount++;
        } else {
            boundaryIds.add(null);
        }
    }

    public void noteUnloadedChunk() { unloadedChunks++; }
    public void noteHitRadiusCap() { hitRadiusCap = true; }

    public void markStitched(int tilesScanned, int tilesCapped) {
        this.stitched = tilesScanned > 1;
        this.tilesScanned = Math.max(1, tilesScanned);
        this.tilesCapped = Math.max(0, tilesCapped);
        if (tilesCapped > 0) this.hitRadiusCap = true;
    }

    public void setElapsedMs(long elapsedMs) {
        this.elapsedMs = Math.max(0, elapsedMs);
    }

    /** Visible to the tool for budget checks + diagnostic logging. */
    public int openVoxelsScannedRaw() { return openVoxels; }
    public int boundarySize() { return boundary.size(); }

    public void setCameraView(@Nonnull CameraView camera) {
        this.camera = camera;
    }

    public void recordEntity(int dx, int dy, int dz, @Nonnull String kind) {
        nearbyEntities.add(new NearbyEntity(dx, dy, dz, kind));
    }

    public int entityCount() {
        return nearbyEntities.size();
    }

    @Nonnull
    public String toJson() {
        StringBuilder b = new StringBuilder(2048);
        b.append('{');
        b.append("\"center\":[").append(cx).append(',').append(cy).append(',').append(cz).append("],");
        b.append("\"scan_radius\":").append(scanRadius).append(',');
        b.append("\"stitched\":").append(stitched).append(',');
        b.append("\"tiles_scanned\":").append(tilesScanned).append(',');
        b.append("\"tiles_capped\":").append(tilesCapped).append(',');
        b.append("\"elapsed_ms\":").append(elapsedMs).append(',');
        b.append("\"open_voxels\":").append(openVoxels).append(',');

        b.append("\"open_bbox\":");
        if (openVoxels == 0) {
            b.append("null,");
        } else {
            b.append("{\"min\":[")
                    .append(cx + openMinX).append(',').append(cy + openMinY).append(',').append(cz + openMinZ)
                    .append("],");
            b.append("\"max\":[")
                    .append(cx + openMaxX).append(',').append(cy + openMaxY).append(',').append(cz + openMaxZ)
                    .append("]},");
        }
        b.append("\"open_bbox_offset\":");
        if (openVoxels == 0) {
            b.append("null,");
        } else {
            b.append("{\"min\":[").append(openMinX).append(',').append(openMinY).append(',').append(openMinZ).append("],");
            b.append("\"max\":[").append(openMaxX).append(',').append(openMaxY).append(',').append(openMaxZ).append("]},");
        }

        // Boundary uses absolute world coords in "at"; "offset" preserves scan-relative
        // coordinates for spatial reasoning.
        b.append("\"boundary\":[");
        for (int i = 0; i < boundary.size(); i++) {
            if (i > 0) b.append(',');
            int[] c = boundary.get(i);
            String id = boundaryIds.get(i);
            b.append("{\"at\":[")
                    .append(cx + c[0]).append(',').append(cy + c[1]).append(',').append(cz + c[2])
                    .append(']');
            b.append(",\"offset\":[").append(c[0]).append(',').append(c[1]).append(',').append(c[2]).append(']');
            if (id != null) {
                b.append(",\"id\":\"").append(escape(id)).append("\"");
            }
            b.append('}');
        }
        b.append("],");
        b.append("\"notable_count\":").append(notableCount).append(',');
        b.append("\"boundary_block_counts_top\":");
        appendTopCounts(b, boundaryBlockCounts, 24);
        b.append(',');
        b.append("\"boundary_category_counts\":");
        appendCounts(b, boundaryCategoryCounts);
        b.append(',');

        b.append("\"hit_radius_cap\":").append(hitRadiusCap).append(',');
        b.append("\"unloaded_chunks\":").append(unloadedChunks);

        b.append(",\"nearby_entities\":[");
        for (int i = 0; i < nearbyEntities.size(); i++) {
            if (i > 0) b.append(',');
            NearbyEntity e = nearbyEntities.get(i);
            b.append("{\"at\":[")
                    .append(cx + e.dx()).append(',').append(cy + e.dy()).append(',').append(cz + e.dz())
                    .append(']');
            b.append(",\"offset\":[").append(e.dx()).append(',').append(e.dy()).append(',').append(e.dz()).append(']');
            b.append(",\"kind\":\"").append(escape(e.kind())).append("\"}");
        }
        b.append(']');

        if (camera != null) {
            b.append(",\"camera_view\":");
            appendCamera(b, camera);
        }

        b.append('}');
        return b.toString();
    }

    private static void appendCamera(@Nonnull StringBuilder b, @Nonnull CameraView c) {
        b.append('{');
        b.append("\"yaw_deg\":").append(formatDeg(c.yawDeg())).append(',');
        b.append("\"pitch_deg\":").append(formatDeg(c.pitchDeg())).append(',');
        b.append("\"source\":\"").append(escape(c.source())).append("\",");
        b.append("\"age_ms\":").append(c.ageMillis()).append(',');
        b.append("\"fov_deg\":").append(c.fovDeg()).append(',');
        b.append("\"cols\":").append(c.cols()).append(',');
        b.append("\"rows\":").append(c.rows()).append(',');
        b.append("\"max_distance\":").append(c.maxDistance()).append(',');
        b.append("\"axes\":\"row=screen-y (top→bottom), col=screen-x (left→right)\",");
        b.append("\"grid\":[");
        RayHit[][] grid = c.grid();
        for (int r = 0; r < grid.length; r++) {
            if (r > 0) b.append(',');
            b.append('[');
            for (int col = 0; col < grid[r].length; col++) {
                if (col > 0) b.append(',');
                RayHit hit = grid[r][col];
                if (hit == null) {
                    b.append("null");
                } else {
                    b.append("{\"d\":").append(formatDist(hit.d()));
                    b.append(",\"id\":\"").append(escape(hit.id())).append("\"}");
                }
            }
            b.append(']');
        }
        b.append("]}");
    }

    @Nonnull
    private static String formatDeg(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    @Nonnull
    private static String formatDist(double v) {
        return String.format(java.util.Locale.ROOT, "%.1f", v);
    }

    /** Classify whether a boundary block deserves its full id in the output. */
    private static boolean isNotable(@Nonnull String name) {
        return NotableBlockClassifier.isNotable(name);
    }

    private static String boundaryCategory(@Nonnull String name) {
        String notable = NotableBlockClassifier.categoryOf(name);
        if (notable != null) return notable;
        if (name.startsWith("Rock_")) return "rock";
        if (name.startsWith("Soil_")) return "soil";
        if (name.startsWith("Wood_")) return "wood";
        if (name.startsWith("Furniture_")) return "furniture";
        if (name.startsWith("Glass_")) return "glass";
        if (name.startsWith("Roof_")) return "roof";
        if (name.startsWith("Deco_")) return "deco";
        if (name.startsWith("Light_")) return "light";
        if (name.startsWith("BlockEntity")) return "block_entity";
        if (name.contains("Brick") || name.contains("Plank") || name.contains("Tile")
                || name.contains("Wall") || name.contains("Column")) return "built_material";
        return "other";
    }

    private static void appendTopCounts(@Nonnull StringBuilder b,
                                        @Nonnull Map<String, Integer> counts,
                                        int limit) {
        List<Map.Entry<String, Integer>> entries = new ArrayList<>(counts.entrySet());
        entries.sort(Map.Entry.<String, Integer>comparingByValue(Comparator.reverseOrder())
                .thenComparing(Map.Entry.comparingByKey()));
        b.append('[');
        int n = Math.min(limit, entries.size());
        for (int i = 0; i < n; i++) {
            if (i > 0) b.append(',');
            Map.Entry<String, Integer> e = entries.get(i);
            b.append("{\"id\":\"").append(escape(e.getKey())).append("\",\"count\":").append(e.getValue()).append('}');
        }
        b.append(']');
    }

    private static void appendCounts(@Nonnull StringBuilder b, @Nonnull Map<String, Integer> counts) {
        b.append('{');
        int i = 0;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (i++ > 0) b.append(',');
            b.append('"').append(escape(e.getKey())).append("\":").append(e.getValue());
        }
        b.append('}');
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
}
