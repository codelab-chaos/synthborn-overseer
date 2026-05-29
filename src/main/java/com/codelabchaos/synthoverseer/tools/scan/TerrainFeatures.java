package com.codelabchaos.synthoverseer.tools.scan;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure extractor that turns a {@link TerrainScanner.RawScan} into the structured features
 * the LLM sees: 8 sectors (cardinal + intercardinal) with per-sector dominant terrain,
 * buildable patches, avoid zones, and a one-sentence summary; plus a global summary.
 *
 * <p>"Pure" because the input is a {@link TerrainScanner.RawScan} record and a
 * {@link #classify(int, String) name-resolved} block id lookup the caller provides — no
 * world, no SDK, fully unit-testable without standing up Hytale.
 *
 * <h2>Sector binning</h2>
 *
 * The grid is binned into 8 sectors using {@code atan2} on the relative offset from
 * centre. {@code 0° = north (-Z)}, then clockwise: NE, E, SE, S, SW, W, NW. The centre
 * cell itself is included in whichever sector its tiebreak lands; not a practical issue.
 *
 * <h2>Material classification</h2>
 *
 * Classifying the top block name into a {@link Material} category drives both
 * buildable-patch eligibility (only {@link Material#SOIL} and {@link Material#ROCK})
 * and avoid-zone tagging ({@link Material#FLUID} → water, {@link Material#STRUCTURE} →
 * existing build). Foliage/snow at the top is a hint about cover, not a blocker —
 * placing a building on it overwrites anyway.
 *
 * <h2>Patch finding</h2>
 *
 * Greedy rectangular grow: for each unclaimed buildable cell, expand a rectangle outward
 * (both dx and dz) as long as every included cell stays buildable AND the height variance
 * within the rectangle is &le; {@link Options#maxSlope}. Claim the cells, repeat up to
 * {@link Options#maxPatchesPerSector}. Patches are reported with the centre world coord,
 * size, dominant material, and a categorical slope label.
 *
 * <p>Greedy isn't optimal but it's predictable, deterministic, and fast — same input
 * always produces the same patches, which matters for the LLM's prompt-cache stability.
 */
public final class TerrainFeatures {

    private TerrainFeatures() {}

    public enum Material { SOIL, ROCK, FLUID, FOLIAGE, SNOW, STRUCTURE, UNKNOWN, AIR }

    public record Options(int minPatchSize, int maxSlope, int maxPatchesPerSector) {
        public static final Options DEFAULT = new Options(4, 1, 3);
    }

    public record Patch(@Nonnull int[] center, @Nonnull int[] size, @Nonnull String material,
                        @Nonnull String slope) {}

    public record AvoidZone(@Nonnull String kind, @Nonnull int[] world, @Nonnull int[] size) {}

    public record Sector(@Nonnull String name, @Nonnull String dominantTerrain,
                         @Nonnull List<Patch> buildablePatches,
                         @Nonnull List<AvoidZone> avoidZones,
                         @Nonnull String summary,
                         int cellsObserved) {}

    public record Features(@Nonnull int[] center, int radius,
                           @Nonnull Map<String, Sector> sectors,
                           @Nonnull String globalSummary,
                           int unloadedColumns,
                           int totalCells) {}

    /** Caller-supplied lookup so we don't pull SDK classes into this pure file. */
    @FunctionalInterface
    public interface BlockNameLookup {
        @Nonnull String nameOf(int blockId);
    }

    /**
     * Extract features. {@code nameLookup} resolves int block ids to string names (typically
     * a {@code BlockNameRegistry}); in tests it can be a {@code Map::get} or a stub.
     */
    @Nonnull
    public static Features extract(@Nonnull TerrainScanner.RawScan scan,
                                   @Nonnull BlockNameLookup nameLookup,
                                   @Nonnull Options options) {
        int radius = scan.radius();
        int size = scan.gridSize();

        // Pre-classify every cell so the patch-finder and sector-aggregator both work on
        // the same view. Sector ids are stored as a parallel array for speed.
        Material[] mats = new Material[size * size];
        String[] names = new String[size * size];
        String[] sectorOf = new String[size * size];
        for (int dx = 0; dx < size; dx++) {
            for (int dz = 0; dz < size; dz++) {
                int idx = dx * size + dz;
                int blockId = scan.topBlockId()[idx];
                String name = nameLookup.nameOf(blockId);
                names[idx] = name;
                if (scan.topY()[idx] == TerrainScanner.UNLOADED) {
                    mats[idx] = Material.UNKNOWN;
                } else {
                    mats[idx] = classify(blockId, name);
                }
                sectorOf[idx] = sectorFor(dx - radius, dz - radius);
            }
        }

        // Find buildable patches sector-by-sector.
        boolean[] claimed = new boolean[size * size];
        Map<String, List<Patch>> patchesBySector = new HashMap<>();
        Map<String, List<AvoidZone>> avoidsBySector = new HashMap<>();
        Map<String, int[]> materialCountsBySector = new HashMap<>(); // [soil, rock, fluid, foliage, snow, structure, other]
        Map<String, Integer> cellsBySector = new HashMap<>();
        for (String s : SECTOR_NAMES) {
            patchesBySector.put(s, new ArrayList<>());
            avoidsBySector.put(s, new ArrayList<>());
            materialCountsBySector.put(s, new int[Material.values().length]);
            cellsBySector.put(s, 0);
        }

        for (int idx = 0; idx < size * size; idx++) {
            if (mats[idx] == Material.UNKNOWN && scan.topY()[idx] == TerrainScanner.UNLOADED) continue;
            String sec = sectorOf[idx];
            cellsBySector.merge(sec, 1, Integer::sum);
            materialCountsBySector.get(sec)[mats[idx].ordinal()]++;
        }

        // Patch grow per sector.
        for (String sectorName : SECTOR_NAMES) {
            List<Patch> patches = patchesBySector.get(sectorName);
            for (int i = 0; i < options.maxPatchesPerSector(); i++) {
                int[] patchRect = findLargestBuildableRectangle(scan, mats, claimed, sectorOf,
                        sectorName, options);
                if (patchRect == null) break;
                int dx0 = patchRect[0], dz0 = patchRect[1], w = patchRect[2], h = patchRect[3];
                // Claim cells so the next iteration finds a different patch.
                for (int dx = dx0; dx < dx0 + w; dx++) {
                    for (int dz = dz0; dz < dz0 + h; dz++) {
                        claimed[dx * size + dz] = true;
                    }
                }
                int worldX = scan.centerX() - radius + dx0 + w / 2;
                int worldZ = scan.centerZ() - radius + dz0 + h / 2;
                int centreY = scan.topY()[(dx0 + w / 2) * size + (dz0 + h / 2)];
                int[] centerWorld = { worldX, centreY, worldZ };
                int[] sizeWorld = { w, h };
                String materialName = dominantMaterialName(scan, mats, names, dx0, dz0, w, h);
                String slope = slopeLabel(scan, dx0, dz0, w, h);
                patches.add(new Patch(centerWorld, sizeWorld, materialName, slope));
            }
        }

        // Avoid zones (fluids, structures): cluster contiguous cells per sector. v0 reports
        // the centre + a coarse size per cluster, capped at 3 zones per sector to keep
        // tokens bounded.
        for (String sectorName : SECTOR_NAMES) {
            extractAvoidZones(scan, mats, sectorOf, sectorName, Material.FLUID, "water",
                    avoidsBySector.get(sectorName));
            extractAvoidZones(scan, mats, sectorOf, sectorName, Material.STRUCTURE, "existing_structure",
                    avoidsBySector.get(sectorName));
        }

        // Assemble per-sector record + summary.
        Map<String, Sector> sectors = new LinkedHashMap<>();
        for (String sectorName : SECTOR_NAMES) {
            int[] counts = materialCountsBySector.get(sectorName);
            String dominant = dominantTerrainLabel(counts);
            List<Patch> patches = patchesBySector.get(sectorName);
            List<AvoidZone> avoids = avoidsBySector.get(sectorName);
            String summary = sectorSummary(sectorName, dominant, patches, avoids,
                    cellsBySector.get(sectorName));
            sectors.put(sectorName, new Sector(sectorName, dominant, patches, avoids,
                    summary, cellsBySector.get(sectorName)));
        }

        int totalPatches = sectors.values().stream().mapToInt(s -> s.buildablePatches().size()).sum();
        String biggestSector = sectors.values().stream()
                .max(Comparator.comparingInt(s -> s.buildablePatches().stream().mapToInt(p -> p.size()[0] * p.size()[1]).sum()))
                .map(Sector::name).orElse("?");
        String globalSummary = "Scanned " + size + "x" + size + " (radius " + radius
                + ") around (" + scan.centerX() + "," + scan.centerY() + "," + scan.centerZ() + "). "
                + totalPatches + " buildable patches across "
                + (int) sectors.values().stream().filter(s -> !s.buildablePatches().isEmpty()).count()
                + " sectors; largest in " + biggestSector + "."
                + (scan.unloadedColumns() > 0
                ? " " + scan.unloadedColumns() + " columns in unloaded chunks (results partial)."
                : "");

        return new Features(
                new int[]{ scan.centerX(), scan.centerY(), scan.centerZ() },
                radius, sectors, globalSummary,
                scan.unloadedColumns(), size * size);
    }

    /**
     * Classify a top block by name prefix. Order matters — STRUCTURE checks before SOIL
     * because some structure names start with material-like prefixes.
     */
    @Nonnull
    public static Material classify(int blockId, @Nonnull String name) {
        if (blockId == 0) return Material.AIR;          // EMPTY_ID is 0 in Hytale
        if ("Air".equals(name)) return Material.AIR;
        if ("Unknown".equalsIgnoreCase(name) || name.startsWith("block_")) return Material.UNKNOWN;
        // Structure first: planks, bricks, roofs, doors, windows, furniture are AUTHORED.
        if (name.contains("_Planks") || name.contains("_Roof") || name.contains("_Brick")
                || name.contains("_Beam") || name.startsWith("Furniture_")
                || name.startsWith("Cloth_Roof") || name.startsWith("Cloth_Block_")) {
            return Material.STRUCTURE;
        }
        if (name.startsWith("Fluid_") || name.startsWith("Water") || name.startsWith("Lava")) {
            return Material.FLUID;
        }
        if (name.startsWith("Plant_") || name.startsWith("Wood_") && name.endsWith("_Trunk")) {
            return Material.FOLIAGE;
        }
        if (name.equals("Soil_Snow") || name.equals("Soil_Snow_Half") || name.startsWith("Snow_")) {
            return Material.SNOW;
        }
        if (name.startsWith("Soil_")) return Material.SOIL;
        if (name.startsWith("Rock_") || name.startsWith("Rubble_")) return Material.ROCK;
        return Material.UNKNOWN;
    }

    // ----- sector + summary helpers -------------------------------------------------------

    static final String[] SECTOR_NAMES = { "N", "NE", "E", "SE", "S", "SW", "W", "NW" };

    /**
     * Map relative offset {@code (dx, dz)} from grid centre to one of 8 sector names.
     * Convention: {@code +X = east}, {@code +Z = south}.
     */
    @Nonnull
    public static String sectorFor(int dx, int dz) {
        if (dx == 0 && dz == 0) return "N"; // centre tie-break
        double angle = Math.atan2(dx, -dz); // 0 at N, π/2 at E, π at S, -π/2 at W
        if (angle < 0) angle += 2 * Math.PI;
        int octant = (int) Math.floor((angle + Math.PI / 8.0) / (Math.PI / 4.0)) % 8;
        return SECTOR_NAMES[octant];
    }

    @Nonnull
    private static String dominantTerrainLabel(int[] counts) {
        // Indexed by Material.ordinal(). Build a label from the top categories.
        int soil = counts[Material.SOIL.ordinal()];
        int rock = counts[Material.ROCK.ordinal()];
        int fluid = counts[Material.FLUID.ordinal()];
        int foliage = counts[Material.FOLIAGE.ordinal()];
        int snow = counts[Material.SNOW.ordinal()];
        int structure = counts[Material.STRUCTURE.ordinal()];
        int total = soil + rock + fluid + foliage + snow + structure;
        if (total == 0) return "unknown";
        if (structure * 100 / Math.max(total, 1) >= 20) return "built";
        // Pick top by count.
        int max = Math.max(Math.max(Math.max(soil, rock), Math.max(fluid, foliage)),
                Math.max(snow, structure));
        if (max == foliage) return "forest";
        if (max == fluid) return "water";
        if (max == snow) return "snow";
        if (max == rock) return "rocky";
        if (max == soil) return "open_ground";
        return "mixed";
    }

    @Nonnull
    private static String sectorSummary(@Nonnull String name, @Nonnull String dominant,
                                        @Nonnull List<Patch> patches, @Nonnull List<AvoidZone> avoids,
                                        int cellsObserved) {
        StringBuilder b = new StringBuilder(96);
        b.append(humanSector(name)).append(": ").append(humanDominant(dominant));
        if (!patches.isEmpty()) {
            Patch biggest = patches.stream()
                    .max(Comparator.comparingInt(p -> p.size()[0] * p.size()[1]))
                    .orElse(patches.get(0));
            b.append(", biggest flat ").append(biggest.size()[0]).append("×").append(biggest.size()[1])
                    .append(" (" + biggest.slope() + ")");
        } else {
            b.append(", no buildable patches");
        }
        if (!avoids.isEmpty()) {
            b.append(", avoid: ");
            for (int i = 0; i < avoids.size(); i++) {
                if (i > 0) b.append(", ");
                b.append(avoids.get(i).kind());
            }
        }
        return b.toString();
    }

    @Nonnull
    private static String humanSector(@Nonnull String s) {
        return switch (s) {
            case "N" -> "North"; case "NE" -> "Northeast";
            case "E" -> "East"; case "SE" -> "Southeast";
            case "S" -> "South"; case "SW" -> "Southwest";
            case "W" -> "West"; case "NW" -> "Northwest";
            default -> s;
        };
    }

    @Nonnull
    private static String humanDominant(@Nonnull String s) {
        return switch (s) {
            case "built" -> "existing buildings";
            case "forest" -> "forest";
            case "water" -> "water";
            case "snow" -> "snow";
            case "rocky" -> "rocky";
            case "open_ground" -> "open ground";
            case "mixed" -> "mixed";
            default -> "unknown";
        };
    }

    // ----- patch finding ------------------------------------------------------------------

    /**
     * Greedy rectangle-grow: find the largest buildable rectangle in {@code sectorName} that
     * doesn't overlap already-claimed cells. Returns {@code [dx0, dz0, width, height]} or
     * {@code null} when no rectangle of at least {@code minPatchSize × minPatchSize} fits.
     */
    @Nullable
    static int[] findLargestBuildableRectangle(@Nonnull TerrainScanner.RawScan scan,
                                               @Nonnull Material[] mats,
                                               @Nonnull boolean[] claimed,
                                               @Nonnull String[] sectorOf,
                                               @Nonnull String sectorName,
                                               @Nonnull Options options) {
        int size = scan.gridSize();
        int[] best = null;
        int bestArea = 0;
        int minSize = options.minPatchSize();

        for (int dx0 = 0; dx0 < size; dx0++) {
            for (int dz0 = 0; dz0 < size; dz0++) {
                if (!isBuildable(scan, mats, claimed, sectorOf, dx0, dz0, sectorName)) continue;

                int maxW = 0;
                // Find max width at this starting point.
                while (dx0 + maxW < size
                        && isBuildable(scan, mats, claimed, sectorOf, dx0 + maxW, dz0, sectorName)) {
                    maxW++;
                }
                // Grow height, narrowing width as needed.
                int curW = maxW;
                for (int h = 1; dz0 + h - 1 < size; h++) {
                    int wAtThisRow = 0;
                    while (wAtThisRow < curW
                            && isBuildable(scan, mats, claimed, sectorOf, dx0 + wAtThisRow, dz0 + h - 1, sectorName)) {
                        wAtThisRow++;
                    }
                    curW = Math.min(curW, wAtThisRow);
                    if (curW < minSize) break;
                    if (!slopeWithin(scan, dx0, dz0, curW, h, options.maxSlope())) continue;
                    int area = curW * h;
                    if (h >= minSize && curW >= minSize && area > bestArea) {
                        bestArea = area;
                        best = new int[]{ dx0, dz0, curW, h };
                    }
                }
            }
        }
        return best;
    }

    private static boolean isBuildable(@Nonnull TerrainScanner.RawScan scan,
                                       @Nonnull Material[] mats,
                                       @Nonnull boolean[] claimed,
                                       @Nonnull String[] sectorOf,
                                       int dx, int dz, @Nonnull String sectorName) {
        int idx = dx * scan.gridSize() + dz;
        if (claimed[idx]) return false;
        if (!sectorName.equals(sectorOf[idx])) return false;
        if (scan.topY()[idx] == TerrainScanner.UNLOADED) return false;
        Material m = mats[idx];
        return m == Material.SOIL || m == Material.ROCK || m == Material.FOLIAGE || m == Material.SNOW;
    }

    private static boolean slopeWithin(@Nonnull TerrainScanner.RawScan scan,
                                       int dx0, int dz0, int w, int h, int maxSlope) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int dx = dx0; dx < dx0 + w; dx++) {
            for (int dz = dz0; dz < dz0 + h; dz++) {
                int y = scan.topY()[dx * scan.gridSize() + dz];
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }
        return (maxY - minY) <= maxSlope;
    }

    @Nonnull
    private static String slopeLabel(@Nonnull TerrainScanner.RawScan scan,
                                     int dx0, int dz0, int w, int h) {
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (int dx = dx0; dx < dx0 + w; dx++) {
            for (int dz = dz0; dz < dz0 + h; dz++) {
                int y = scan.topY()[dx * scan.gridSize() + dz];
                if (y < minY) minY = y;
                if (y > maxY) maxY = y;
            }
        }
        int range = maxY - minY;
        if (range == 0) return "flat";
        if (range == 1) return "gentle";
        return "uneven";
    }

    @Nonnull
    private static String dominantMaterialName(@Nonnull TerrainScanner.RawScan scan,
                                               @Nonnull Material[] mats,
                                               @Nonnull String[] names,
                                               int dx0, int dz0, int w, int h) {
        Map<String, Integer> counts = new HashMap<>();
        for (int dx = dx0; dx < dx0 + w; dx++) {
            for (int dz = dz0; dz < dz0 + h; dz++) {
                int idx = dx * scan.gridSize() + dz;
                Material m = mats[idx];
                if (m == Material.SOIL || m == Material.ROCK) {
                    counts.merge(names[idx], 1, Integer::sum);
                }
            }
        }
        return counts.entrySet().stream()
                .max(Comparator.comparingInt(Map.Entry::getValue))
                .map(Map.Entry::getKey)
                .orElse("Mixed");
    }

    // ----- avoid zone clustering ----------------------------------------------------------

    private static void extractAvoidZones(@Nonnull TerrainScanner.RawScan scan,
                                          @Nonnull Material[] mats,
                                          @Nonnull String[] sectorOf,
                                          @Nonnull String sectorName,
                                          @Nonnull Material targetMaterial,
                                          @Nonnull String kindLabel,
                                          @Nonnull List<AvoidZone> out) {
        int size = scan.gridSize();
        int radius = scan.radius();
        boolean[] visited = new boolean[size * size];
        int maxZones = 3;
        for (int dx = 0; dx < size && out.size() < maxZones; dx++) {
            for (int dz = 0; dz < size && out.size() < maxZones; dz++) {
                int idx = dx * size + dz;
                if (visited[idx]) continue;
                if (mats[idx] != targetMaterial) continue;
                if (!sectorName.equals(sectorOf[idx])) continue;
                // Flood-fill the cluster (4-connected, same material + same sector).
                int minDx = dx, maxDx = dx, minDz = dz, maxDz = dz, cellCount = 0;
                java.util.ArrayDeque<int[]> queue = new java.util.ArrayDeque<>();
                queue.add(new int[]{ dx, dz });
                visited[idx] = true;
                while (!queue.isEmpty()) {
                    int[] cur = queue.poll();
                    int cdx = cur[0], cdz = cur[1];
                    cellCount++;
                    if (cdx < minDx) minDx = cdx;
                    if (cdx > maxDx) maxDx = cdx;
                    if (cdz < minDz) minDz = cdz;
                    if (cdz > maxDz) maxDz = cdz;
                    int[][] neigh = {{cdx + 1, cdz}, {cdx - 1, cdz}, {cdx, cdz + 1}, {cdx, cdz - 1}};
                    for (int[] n : neigh) {
                        int nx = n[0], nz = n[1];
                        if (nx < 0 || nx >= size || nz < 0 || nz >= size) continue;
                        int nidx = nx * size + nz;
                        if (visited[nidx]) continue;
                        if (mats[nidx] != targetMaterial) continue;
                        if (!sectorName.equals(sectorOf[nidx])) continue;
                        visited[nidx] = true;
                        queue.add(new int[]{ nx, nz });
                    }
                }
                // Cluster of >= 2 cells worth reporting.
                if (cellCount >= 2) {
                    int worldX = scan.centerX() - radius + (minDx + maxDx) / 2;
                    int worldZ = scan.centerZ() - radius + (minDz + maxDz) / 2;
                    int worldY = scan.topY()[((minDx + maxDx) / 2) * size + ((minDz + maxDz) / 2)];
                    int[] worldPos = { worldX, worldY, worldZ };
                    int[] sz = { (maxDx - minDx) + 1, (maxDz - minDz) + 1 };
                    out.add(new AvoidZone(kindLabel, worldPos, sz));
                }
            }
        }
    }
}
