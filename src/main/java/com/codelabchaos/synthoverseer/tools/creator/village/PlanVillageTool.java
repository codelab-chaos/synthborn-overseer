package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.input.PlayerLookTracker;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.place.ground.GazeRaycast;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Tool-facing version of the village marker-net planner. It resolves a marker layout from
 * the player's look target, places visible glowing marker stacks, and returns the marker
 * coordinates so the Overseer can build from the same plan it showed the player.
 */
public final class PlanVillageTool implements Tool {

    public static final String NAME = "plan_village";

    private static final long WORLD_HOP_TIMEOUT_MS = 10_000L;
    private static final int MAX_LOOK_DISTANCE = 128;
    private static final int MAX_BUILDINGS = 16;
    private static final int MAX_RADIUS = 96;
    private static final int MARKER_HEIGHT = 3;
    private static final int BUILDING_FOOTPRINT = 9;
    private static final int PATH_FOOTPRINT = 3;
    private static final int MIN_BUILDING_CENTER_SPACING = 14;

    private static final String DESCRIPTION =
            "Plan a village marker net at the player's look target. Use before placing "
                    + "village prefabs/blocks. layout=tree or rect; density=close/normal/spread. "
                    + "Places undoable glowing markers and returns marker positions/types plus exact "
                    + "next-step tool guidance for materializing buildings at those markers.";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{"
                    + "\"layout\":{\"type\":\"string\",\"enum\":[\"tree\",\"rect\"],\"description\":\"Default tree. tree=organic branches; rect=grid.\"},"
                    + "\"buildings\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":16,\"description\":\"Building plots. Default 6.\"},"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":12,\"maximum\":96,\"description\":\"Planning radius in blocks. Default 48.\"},"
                    + "\"density\":{\"type\":\"string\",\"enum\":[\"close\",\"normal\",\"spread\"],\"description\":\"Spacing. Default normal.\"}"
                    + "}}";

    private final PlacementJournal journal;
    private final BlockNameRegistry names = new BlockNameRegistry();

    public PlanVillageTool(@Nonnull PlacementJournal journal) {
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"ok\":false,\"error\":\"plan_village requires an in-game player context\"}";
        }
        CompletableFuture<String> f = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                f.complete(planOnWorldThread(context, playerEntity, args));
            } catch (Throwable t) {
                f.completeExceptionally(t);
            }
        });
        return f.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
    }

    @Nonnull
    private String planOnWorldThread(@Nonnull ToolCallContext context,
                                     @Nonnull Ref<EntityStore> playerEntity,
                                     @Nonnull Map<String, Object> args) {
        PlayerRef player = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
        UUID uuid = player == null ? null : player.getUuid();
        if (uuid == null) return "{\"ok\":false,\"error\":\"caller has no PlayerRef uuid\"}";

        VillageArgs parsed;
        try {
            parsed = parse(args);
        } catch (BadArgs e) {
            return "{\"ok\":false,\"error\":\"" + escape(e.getMessage()) + "\"}";
        }

        Ground center = lookGround(context, playerEntity, player);
        if (center == null) {
            return "{\"ok\":false,\"error\":\"no solid look target within " + MAX_LOOK_DISTANCE
                    + " blocks; look at the intended village ground and retry\"}";
        }

        PlanResult plan = planMarkers(context.world(), parsed, center);
        List<PlacedMarker> placed = new ArrayList<>();
        Map<String, Integer> markerCounts = new HashMap<>();
        int failed = 0;
        int buildingMarkersPlaced = 0;
        int supportMarkersPlaced = 0;
        for (Marker marker : plan.markers()) {
            String markerId = markerId(marker.label(), markerCounts);
            PlacedMarker r = placeMarker(context.world(), uuid, marker, markerId);
            if (r != null) {
                placed.add(r);
                if ("building".equals(r.category())) buildingMarkersPlaced++;
                else supportMarkersPlaced++;
            } else {
                failed++;
            }
        }

        StringBuilder b = new StringBuilder(2048);
        b.append("{\"ok\":true,\"layout\":\"").append(parsed.layout()).append("\",")
                .append("\"density\":\"").append(parsed.density()).append("\",")
                .append("\"buildings_requested\":").append(parsed.buildings()).append(',')
                .append("\"radius\":").append(parsed.radius()).append(',')
                .append("\"center\":{\"x\":").append(center.x()).append(",\"y\":").append(center.y())
                .append(",\"z\":").append(center.z()).append("},")
                .append("\"markers_placed\":").append(placed.size()).append(',')
                .append("\"building_markers_placed\":").append(buildingMarkersPlaced).append(',')
                .append("\"support_markers_placed\":").append(supportMarkersPlaced).append(',')
                .append("\"failed\":").append(failed).append(',')
                .append("\"marker_color_legend\":").append(markerColorLegendJson()).append(',')
                .append("\"rejections\":").append(plan.stats().json()).append(',')
                .append("\"markers\":[");
        for (int i = 0; i < placed.size(); i++) {
            if (i > 0) b.append(',');
            PlacedMarker m = placed.get(i);
            b.append("{\"marker_id\":\"").append(escape(m.markerId())).append("\",")
                    .append("\"category\":\"").append(escape(m.category())).append("\",")
                    .append("\"type\":\"").append(escape(m.type())).append("\",")
                    .append("\"color\":\"").append(escape(m.color())).append("\",")
                    .append("\"x\":").append(m.x()).append(",\"y\":").append(m.y())
                    .append(",\"z\":").append(m.z()).append(',')
                    .append("\"block\":\"").append(escape(m.block())).append("\",")
                    .append("\"height\":").append(m.height()).append(',')
                    .append("\"footprint\":").append(m.footprint()).append(',')
                    .append("\"journal_id\":").append(m.journalId()).append('}');
        }
        b.append("],\"next_tools\":[")
                .append("\"search_prefabs\",")
                .append("\"prefab_placement_sonar\",")
                .append("\"place_prefab\",")
                .append("\"propose_building\",")
                .append("\"materialize_building\",")
                .append("\"place_blocks\",")
                .append("\"undo_village_plan\"")
                .append("],\"materialization_guide\":\"Use markers as target coordinates. ")
                .append("Do not invent prefab ids. For prefab placement, call search_prefabs first, ")
                .append("then prefab_placement_sonar if clearance matters, then place_prefab with an actual id. ")
                .append("For authored structures, call propose_building and materialize_building at the marker coordinates. ")
                .append("If prefab search fails, say so before falling back to simple place_blocks placeholders.\",")
                .append("\"undo\":\"undo_village_plan\"}");
        return b.toString();
    }

    @Nonnull
    private static VillageArgs parse(@Nonnull Map<String, Object> args) throws BadArgs {
        String layout = stringArg(args, "layout", "tree").toLowerCase(Locale.ROOT);
        if (layout.equals("rectangle") || layout.equals("rectangular")) layout = "rect";
        if (!layout.equals("tree") && !layout.equals("rect")) {
            throw new BadArgs("Unknown layout '" + layout + "'. Try tree or rect.");
        }
        int buildings = clamp(intArg(args, "buildings", 6), 1, MAX_BUILDINGS);
        int radius = clamp(intArg(args, "radius", 48), 12, MAX_RADIUS);
        Density density = parseDensity(stringArg(args, "density", "normal"));
        return new VillageArgs(layout, buildings, radius,
                density.name().toLowerCase(Locale.ROOT), density.spacingFactor());
    }

    @Nonnull
    private PlanResult planMarkers(@Nonnull World world, @Nonnull VillageArgs args, @Nonnull Ground center) {
        List<Marker> desired = new ArrayList<>();
        desired.add(new Marker(center.x(), center.z(), VillageMarkerStyles.CENTER, MARKER_HEIGHT, 1));
        Random random = new Random((((long) center.x()) << 32) ^ center.z()
                ^ args.layout().hashCode() ^ args.buildings() * 31L ^ Math.round(args.densityFactor() * 100));
        if (args.layout().equals("rect")) {
            planRect(args, center, random, desired);
        } else {
            planTree(args, center, random, desired);
        }
        return resolveMarkers(world, args, desired);
    }

    private static void planTree(@Nonnull VillageArgs args, @Nonnull Ground center,
                                 @Nonnull Random random, @Nonnull List<Marker> out) {
        int spacing = spacing(args, 4);
        for (int i = -2; i <= 2; i++) {
            out.add(new Marker(center.x() + i * spacing / 2, center.z(), VillageMarkerStyles.PATH,
                    Math.max(1, MARKER_HEIGHT - 1), PATH_FOOTPRINT));
        }
        for (int i = 0; i < args.buildings(); i++) {
            int lane = (i / 2) + 1;
            int side = (i % 2 == 0) ? -1 : 1;
            int jitter = Math.max(1, spacing / 5);
            int x = center.x() + (lane - 2) * spacing + random.nextInt(jitter * 2 + 1) - jitter;
            int z = center.z() + side * spacing + random.nextInt(jitter * 2 + 1) - jitter;
            BuildingKind kind = BuildingKind.byIndex(i);
            out.add(new Marker(x, z, kind.style(), MARKER_HEIGHT, BUILDING_FOOTPRINT));
            if (i % 2 == 0) {
                out.add(new Marker(x + spacing / 2, center.z() + side * spacing / 2,
                        VillageMarkerStyles.LIGHTPOST, Math.max(1, MARKER_HEIGHT - 1), 1));
            }
        }
    }

    private static void planRect(@Nonnull VillageArgs args, @Nonnull Ground center,
                                 @Nonnull Random random, @Nonnull List<Marker> out) {
        int cols = Math.max(2, (int) Math.ceil(Math.sqrt(args.buildings())));
        int spacing = spacing(args, Math.max(2, cols));
        for (int i = 0; i < args.buildings(); i++) {
            int row = i / cols;
            int col = i % cols;
            int jitter = Math.max(1, spacing / 6);
            int x = center.x() + (col - (cols - 1) / 2) * spacing + random.nextInt(jitter * 2 + 1) - jitter;
            int z = center.z() + (row - 1) * spacing + random.nextInt(jitter * 2 + 1) - jitter;
            BuildingKind kind = BuildingKind.byIndex(i);
            out.add(new Marker(x, z, kind.style(), MARKER_HEIGHT, BUILDING_FOOTPRINT));
        }
        for (int c = -cols / 2; c <= cols / 2; c++) {
            out.add(new Marker(center.x() + c * spacing, center.z() - spacing / 2, VillageMarkerStyles.PATH,
                    Math.max(1, MARKER_HEIGHT - 1), PATH_FOOTPRINT));
        }
    }

    @Nonnull
    private PlanResult resolveMarkers(@Nonnull World world, @Nonnull VillageArgs args,
                                      @Nonnull List<Marker> desired) {
        List<Marker> resolved = new ArrayList<>(desired.size());
        ResolverStats stats = new ResolverStats();
        for (Marker marker : desired) {
            Marker r = marker.footprint() <= 1 ? marker : resolveMarker(world, args, marker, stats);
            if (r != null) resolved.add(r);
            else stats.skipped++;
        }
        return new PlanResult(List.copyOf(resolved), stats);
    }

    @Nullable
    private Marker resolveMarker(@Nonnull World world, @Nonnull VillageArgs args,
                                 @Nonnull Marker marker, @Nonnull ResolverStats stats) {
        int maxOffset = Math.max(10, Math.min(28, args.radius() / 2));
        FootprintCheck bestRejected = null;
        for (int r = 0; r <= maxOffset; r += 2) {
            for (int dx = -r; dx <= r; dx += 2) {
                for (int dz = -r; dz <= r; dz += 2) {
                    if (r > 0 && Math.abs(dx) != r && Math.abs(dz) != r) continue;
                    FootprintCheck check = checkFootprint(world, marker.x() + dx, marker.z() + dz,
                            marker.footprint());
                    if (check.ok()) return marker.at(marker.x() + dx, marker.z() + dz);
                    if (bestRejected == null || check.reason().ordinal() < bestRejected.reason().ordinal()) {
                        bestRejected = check;
                    }
                }
            }
        }
        stats.reject(bestRejected == null ? RejectReason.UNKNOWN : bestRejected.reason());
        return null;
    }

    @Nonnull
    private FootprintCheck checkFootprint(@Nonnull World world, int centerX, int centerZ, int footprint) {
        int half = footprint / 2;
        int minY = Integer.MAX_VALUE;
        int maxY = Integer.MIN_VALUE;
        for (int x = centerX - half; x <= centerX + half; x++) {
            for (int z = centerZ - half; z <= centerZ + half; z++) {
                int y = groundY(world, x, z);
                if (y < 0) return new FootprintCheck(false, RejectReason.UNLOADED);
                WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
                if (chunk == null) return new FootprintCheck(false, RejectReason.UNLOADED);
                int id = chunk.getBlock(x & 31, y, z & 31);
                String name = names.name(id);
                if (isFoliage(name)) return new FootprintCheck(false, RejectReason.FOLIAGE);
                var mat = com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures.classify(id, name);
                if (mat == com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures.Material.FLUID) {
                    return new FootprintCheck(false, RejectReason.FLUID);
                }
                if (mat == com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures.Material.STRUCTURE) {
                    return new FootprintCheck(false, RejectReason.STRUCTURE);
                }
                if (mat != com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures.Material.SOIL
                        && mat != com.codelabchaos.synthoverseer.tools.scan.TerrainFeatures.Material.ROCK) {
                    return new FootprintCheck(false, RejectReason.UNKNOWN);
                }
                minY = Math.min(minY, y);
                maxY = Math.max(maxY, y);
                if (maxY - minY > 2) return new FootprintCheck(false, RejectReason.SLOPE);
            }
        }
        return new FootprintCheck(true, RejectReason.NONE);
    }

    @Nullable
    private Ground lookGround(@Nonnull ToolCallContext context,
                              @Nonnull Ref<EntityStore> playerEntity,
                              @Nonnull PlayerRef player) {
        TransformComponent transform = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null || transform.getPosition() == null) return null;
        PlayerLookTracker.Snapshot look = context.plugin().playerLookTracker().snapshot(player, transform.getRotation());
        Rotation3f rotation = look == null ? transform.getRotation() : look.rotation();
        if (rotation == null) return null;
        Vector3d pos = transform.getPosition();
        Vector3d eye = new Vector3d(pos.x, pos.y + 1.6D, pos.z);
        GazeRaycast.Hit hit = GazeRaycast.firstHit(context.world(), eye, rotation, MAX_LOOK_DISTANCE, names);
        if (hit == null) return null;
        int y = groundY(context.world(), hit.x(), hit.z());
        return y < 0 ? null : new Ground(hit.x(), y + 1, hit.z());
    }

    @Nullable
    private PlacedMarker placeMarker(@Nonnull World world,
                                     @Nonnull UUID uuid,
                                     @Nonnull Marker marker,
                                     @Nonnull String markerId) {
        BlockType blockType = BlockType.fromString(marker.block());
        int rawId = BlockType.getBlockIdOrUnknown(marker.block(), "plan_village", new Object[0]);
        if (blockType == null || blockType.isUnknown() || rawId == BlockType.UNKNOWN_ID) return null;
        int y = groundY(world, marker.x(), marker.z()) + 1;
        if (y <= 0 || y + marker.height() - 1 > 255) return null;
        int[] snapshot = BlockSnapshots.capture(world, marker.x(), y, marker.z(), 1, marker.height(), 1);
        for (int dy = 0; dy < marker.height(); dy++) {
            WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(marker.x(), marker.z()));
            if (chunk == null) return null;
            chunk.setBlock(marker.x() & 31, y + dy, marker.z() & 31, rawId, blockType, 0, 0, 0);
            chunk.markNeedsSaving();
        }
        long id = journal.append(uuid, "village_marker", markerId + " " + marker.color() + " " + marker.block(),
                marker.x(), y, marker.z(), new int[]{1, marker.height(), 1},
                marker.x(), y, marker.z(), 1, marker.height(), 1, snapshot);
        return new PlacedMarker(markerId, marker.label(), marker.x(), y, marker.z(), marker.block(),
                marker.category(), marker.color(), marker.height(), marker.footprint(), id);
    }

    private static int groundY(@Nonnull World world, int x, int z) {
        WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(x, z));
        if (chunk == null) return -1;
        int lx = x & 31;
        int lz = z & 31;
        for (int y = 255; y >= 0; y--) {
            int id = chunk.getBlock(lx, y, lz);
            if (id != BlockType.EMPTY_ID) return y;
        }
        return -1;
    }

    private static boolean isFoliage(@Nonnull String name) {
        String lower = name.toLowerCase(Locale.ROOT);
        return name.startsWith("Plant_")
                || name.startsWith("Flora_")
                || name.startsWith("Ingredient_")
                || name.startsWith("Tree_")
                || lower.contains("leaf")
                || lower.contains("leaves")
                || lower.contains("foliage")
                || (name.startsWith("Wood_") && name.endsWith("_Trunk"));
    }

    @Nonnull
    private static Density parseDensity(@Nonnull String value) throws BadArgs {
        return switch (value.toLowerCase(Locale.ROOT)) {
            case "close", "dense", "tight" -> Density.CLOSE;
            case "normal", "default", "medium" -> Density.NORMAL;
            case "spread", "sparse", "wide" -> Density.SPREAD;
            default -> throw new BadArgs("Invalid density '" + value + "'. Try close, normal, or spread.");
        };
    }

    private static int spacing(@Nonnull VillageArgs args, int divisor) {
        return Math.max(MIN_BUILDING_CENTER_SPACING,
                (int) Math.round((args.radius() / (double) divisor) * args.densityFactor()));
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) {}
        }
        return fallback;
    }

    @Nonnull
    private static String stringArg(@Nonnull Map<String, Object> args,
                                    @Nonnull String key,
                                    @Nonnull String fallback) {
        Object v = args.get(key);
        return v instanceof String s && !s.isBlank() ? s.trim() : fallback;
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    @Nonnull
    private static String markerId(@Nonnull String label, @Nonnull Map<String, Integer> counts) {
        String base = label.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_");
        base = base.replaceAll("^_+|_+$", "");
        if (base.isBlank()) base = "marker";
        int next = counts.getOrDefault(base, 0) + 1;
        counts.put(base, next);
        return base + "_" + next;
    }

    @Nonnull
    private static String markerColorLegendJson() {
        return "{\"village_center\":\"white\","
                + "\"main_path\":\"yellow_light\","
                + "\"lightpost\":\"yellow\","
                + "\"cottage\":\"cyan\","
                + "\"workshop\":\"orange\","
                + "\"storehouse\":\"blue\","
                + "\"watchtower\":\"pink\","
                + "\"shrine\":\"white\"}";
    }

    private enum Density {
        CLOSE(0.72D),
        NORMAL(1.0D),
        SPREAD(1.45D);

        private final double spacingFactor;
        Density(double spacingFactor) { this.spacingFactor = spacingFactor; }
        double spacingFactor() { return spacingFactor; }
    }

    private enum BuildingKind {
        COTTAGE(VillageMarkerStyles.COTTAGE),
        WORKSHOP(VillageMarkerStyles.WORKSHOP),
        STOREHOUSE(VillageMarkerStyles.STOREHOUSE),
        WATCHTOWER(VillageMarkerStyles.WATCHTOWER),
        SHRINE(VillageMarkerStyles.SHRINE);

        private final VillageMarkerStyles.Style style;
        BuildingKind(@Nonnull VillageMarkerStyles.Style style) { this.style = style; }
        @Nonnull String label() { return style.type(); }
        @Nonnull VillageMarkerStyles.Style style() { return style; }
        @Nonnull static BuildingKind byIndex(int i) {
            BuildingKind[] values = values();
            return values[Math.floorMod(i, values.length)];
        }
    }

    private enum RejectReason { NONE, SLOPE, FOLIAGE, STRUCTURE, FLUID, UNLOADED, UNKNOWN }

    private static final class ResolverStats {
        int skipped;
        int slope;
        int foliage;
        int structure;
        int fluid;
        int unloaded;
        int unknown;

        void reject(@Nonnull RejectReason reason) {
            switch (reason) {
                case SLOPE -> slope++;
                case FOLIAGE -> foliage++;
                case STRUCTURE -> structure++;
                case FLUID -> fluid++;
                case UNLOADED -> unloaded++;
                case UNKNOWN -> unknown++;
                case NONE -> {}
            }
        }

        @Nonnull
        String json() {
            return "{\"skipped\":" + skipped + ",\"slope\":" + slope + ",\"foliage\":" + foliage
                    + ",\"structure\":" + structure + ",\"water\":" + fluid
                    + ",\"unloaded\":" + unloaded + ",\"unknown\":" + unknown + "}";
        }
    }

    private static final class BadArgs extends Exception {
        BadArgs(@Nonnull String message) { super(message); }
    }

    private record VillageArgs(@Nonnull String layout, int buildings, int radius,
                               @Nonnull String density, double densityFactor) {}
    private record Ground(int x, int y, int z) {}
    private record Marker(int x, int z, @Nonnull VillageMarkerStyles.Style style,
                          int height, int footprint) {
        @Nonnull Marker at(int x, int z) {
            return new Marker(x, z, style, height, footprint);
        }
        @Nonnull String category() { return style.category(); }
        @Nonnull String label() { return style.type(); }
        @Nonnull String color() { return style.color(); }
        @Nonnull String block() { return style.block(); }
    }
    private record PlacedMarker(@Nonnull String markerId, @Nonnull String type, int x, int y, int z,
                                @Nonnull String block, @Nonnull String category, @Nonnull String color,
                                int height, int footprint, long journalId) {}
    private record FootprintCheck(boolean ok, @Nonnull RejectReason reason) {}
    private record PlanResult(@Nonnull List<Marker> markers, @Nonnull ResolverStats stats) {}
}
