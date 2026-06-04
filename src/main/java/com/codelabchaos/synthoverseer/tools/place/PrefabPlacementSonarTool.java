package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.ground.GroundSurveyHelpers;
import com.codelabchaos.synthoverseer.tools.place.ground.PrefabFoundationDetector;
import com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Read-only fit scan for placing a specific prefab near a suggested location.
 *
 * <p>{@code scan_terrain} answers "where is broadly buildable?" This answers "for this
 * prefab footprint, which exact origins around here meet the ground cleanly?" It runs
 * straight-down surface surveys over candidate footprints, estimates bury depth the same
 * way {@link PlacePrefabTool} does, checks conservative bbox collisions, and returns ranked
 * candidate origins for {@code place_prefab}.
 */
public final class PrefabPlacementSonarTool implements Tool {

    private static final Logger LOG = Logger.getLogger(PrefabPlacementSonarTool.class.getName());

    public static final String NAME = "prefab_placement_sonar";

    private static final int DEFAULT_SEARCH_RADIUS = 8;
    private static final int MAX_SEARCH_RADIUS = 24;
    private static final int DEFAULT_MARGIN = 2;
    private static final int MAX_MARGIN = 6;
    private static final int DEFAULT_CANDIDATE_STEP = 2;
    private static final int MAX_CANDIDATES = 12;
    private static final int DEFAULT_MAX_CANDIDATES = 8;
    private static final int DEFAULT_SLOPE_TOLERANCE = 1;
    private static final int MAX_COLLISION_SCAN_CELLS = 16_384;
    private static final long WORLD_HOP_TIMEOUT_MS = 15_000L;

    private static final String DESCRIPTION =
            "Read-only prefab fit scan. Given a prefab id and a suggested center, search nearby "
                    + "candidate origins and report which ones best meet the ground: slope/span, "
                    + "ground_y, bury_depth suggestion, collision count, unloaded columns, surface "
                    + "blocks, warnings, and a best_origin. Use this before place_prefab for "
                    + "anything larger than a trivial placement.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"prefab_id\":{\"type\":\"string\",\"description\":\"Prefab path under _Assets/Server/Prefabs/ without .prefab.json, as returned by search_prefabs.\"},"
                    + "\"center_x\":{\"type\":\"integer\",\"description\":\"World X search center. Defaults to player position.\"},"
                    + "\"center_z\":{\"type\":\"integer\",\"description\":\"World Z search center. Defaults to player position.\"},"
                    + "\"search_radius\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":" + MAX_SEARCH_RADIUS + ",\"description\":\"How far from center to try candidate origins. Default " + DEFAULT_SEARCH_RADIUS + ".\"},"
                    + "\"margin\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":" + MAX_MARGIN + ",\"description\":\"Extra columns around footprint to inspect for approach/obstructions. Default " + DEFAULT_MARGIN + ".\"},"
                    + "\"candidate_step\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":8,\"description\":\"Spacing between candidate origins. Default " + DEFAULT_CANDIDATE_STEP + ".\"},"
                    + "\"max_candidates\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + MAX_CANDIDATES + ",\"description\":\"Ranked candidates to return. Default " + DEFAULT_MAX_CANDIDATES + ".\"},"
                    + "\"slope_tolerance\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":6,\"description\":\"Preferred max Y span in the footprint. Default " + DEFAULT_SLOPE_TOLERANCE + ".\"},"
                    + "\"collision_scan_height\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":64,\"description\":\"Vertical bbox height to collision-scan. Defaults to prefab height.\"}"
                    + "},\"required\":[\"prefab_id\"]}";

    private final PrefabCatalog catalog;
    private final BlockNameRegistry names = new BlockNameRegistry();

    public PrefabPlacementSonarTool(@Nonnull PrefabCatalog catalog) {
        this.catalog = catalog;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Object rawId = args.get("prefab_id");
        if (!(rawId instanceof String s) || s.isBlank()) {
            return error("missing or empty 'prefab_id'");
        }
        String prefabId = normaliseBareId(s);

        Integer overrideX = optionalInt(args, "center_x");
        Integer overrideZ = optionalInt(args, "center_z");
        boolean explicitCenter = overrideX != null && overrideZ != null;
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (!explicitCenter && playerEntity == null) {
            return error("no player context and no center_x/center_z supplied");
        }

        int searchRadius = clamp(intArg(args, "search_radius", DEFAULT_SEARCH_RADIUS), 0, MAX_SEARCH_RADIUS);
        int margin = clamp(intArg(args, "margin", DEFAULT_MARGIN), 0, MAX_MARGIN);
        int candidateStep = clamp(intArg(args, "candidate_step", DEFAULT_CANDIDATE_STEP), 1, 8);
        int maxCandidates = clamp(intArg(args, "max_candidates", DEFAULT_MAX_CANDIDATES), 1, MAX_CANDIDATES);
        int slopeTolerance = clamp(intArg(args, "slope_tolerance", DEFAULT_SLOPE_TOLERANCE), 0, 6);
        Integer collisionHeightOverride = optionalInt(args, "collision_scan_height");

        final int explicitX = overrideX == null ? 0 : overrideX;
        final int explicitZ = overrideZ == null ? 0 : overrideZ;

        CompletableFuture<String> result = new CompletableFuture<>();
        World world = context.world();
        Store<EntityStore> store = context.store();
        world.execute(() -> {
            try {
                int cx, cy, cz;
                if (explicitCenter) {
                    cx = explicitX;
                    cz = explicitZ;
                    cy = playerYOrDefault(store, playerEntity, 64);
                } else {
                    TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
                    if (transform == null) {
                        result.complete(error("player has no TransformComponent; cannot determine search center"));
                        return;
                    }
                    Vector3d pos = transform.getPosition();
                    cx = (int) Math.floor(pos.x);
                    cy = (int) Math.floor(pos.y);
                    cz = (int) Math.floor(pos.z);
                }

                PrefabShape shape = resolveShape(prefabId);
                if (shape == null) {
                    result.complete(error("prefab '" + esc(prefabId) + "' not found or has no bounds"));
                    return;
                }
                int collisionHeight = collisionHeightOverride == null
                        ? shape.sizeY()
                        : clamp(collisionHeightOverride, 1, Math.max(1, shape.sizeY()));

                List<Candidate> candidates = scanCandidates(world, shape, cx, cz, searchRadius,
                        margin, candidateStep, maxCandidates, slopeTolerance, collisionHeight);
                result.complete(render(prefabId, shape, cx, cy, cz, searchRadius, margin,
                        candidateStep, candidates));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[prefab-placement-sonar] world-hop failed", t);
            return error("world-thread hop failed: " + String.valueOf(t.getMessage()));
        }
    }

    @Nonnull
    private List<Candidate> scanCandidates(@Nonnull World world,
                                           @Nonnull PrefabShape shape,
                                           int centerX,
                                           int centerZ,
                                           int searchRadius,
                                           int margin,
                                           int candidateStep,
                                           int maxCandidates,
                                           int slopeTolerance,
                                           int collisionHeight) {
        List<Candidate> out = new ArrayList<>();
        for (int dx = -searchRadius; dx <= searchRadius; dx += candidateStep) {
            for (int dz = -searchRadius; dz <= searchRadius; dz += candidateStep) {
                int originX = centerX + dx;
                int originZ = centerZ + dz;
                Candidate c = evaluate(world, shape, originX, originZ, centerX, centerZ,
                        margin, slopeTolerance, collisionHeight);
                out.add(c);
            }
        }
        out.sort(Comparator.comparingInt(Candidate::score).reversed()
                .thenComparingInt(Candidate::distanceSq));
        return out.size() > maxCandidates ? new ArrayList<>(out.subList(0, maxCandidates)) : out;
    }

    @Nonnull
    private Candidate evaluate(@Nonnull World world,
                               @Nonnull PrefabShape shape,
                               int originX,
                               int originZ,
                               int centerX,
                               int centerZ,
                               int margin,
                               int slopeTolerance,
                               int collisionHeight) {
        int footprintX = originX + shape.minX();
        int footprintZ = originZ + shape.minZ();
        GroundSurveyHelpers.TerrainProfile profile = GroundSurveyHelpers.surveyFootprint(world,
                footprintX, footprintZ, shape.sizeX(), shape.sizeZ(), names);

        List<String> warnings = new ArrayList<>(4);
        int groundY = 0;
        int span = 999;
        int unloaded = shape.sizeX() * shape.sizeZ();
        Map<String, Integer> topBlocks = Map.of();
        String strategy = "unknown";
        if (profile == null || profile.columnsScanned() == 0) {
            warnings.add("no loaded surface columns in footprint");
        } else {
            groundY = chooseGroundY(profile);
            span = profile.span();
            unloaded = profile.columnsUnloaded();
            topBlocks = profile.topBlockHistogram();
            strategy = span <= 1 ? "flat" : (span <= 3 ? "min" : "refuse");
            if (span > slopeTolerance) warnings.add("slope span " + span + " exceeds tolerance " + slopeTolerance);
            if (unloaded > 0) warnings.add(unloaded + " unloaded footprint columns");
            warnSurface(topBlocks, warnings);
        }

        GroundSurveyHelpers.TerrainProfile marginProfile = null;
        if (margin > 0) {
            marginProfile = GroundSurveyHelpers.surveyFootprint(world,
                    footprintX - margin, footprintZ - margin,
                    shape.sizeX() + margin * 2, shape.sizeZ() + margin * 2, names);
            if (marginProfile != null && marginProfile.columnsUnloaded() > 0) {
                warnings.add(marginProfile.columnsUnloaded() + " unloaded margin columns");
            }
        }

        int buryDepth = shape.foundationDepth();
        int originY = groundY - buryDepth - shape.minY();
        int collisions = profile == null || profile.columnsScanned() == 0
                ? 0
                : collisionCount(world, originX + shape.minX(), originY + shape.minY(),
                        originZ + shape.minZ(), shape.sizeX(), collisionHeight, shape.sizeZ());
        if (collisions > 0) warnings.add(collisions + " occupied cells in conservative bbox scan");

        int distanceSq = (originX - centerX) * (originX - centerX) + (originZ - centerZ) * (originZ - centerZ);
        int score = score(span, slopeTolerance, unloaded, collisions, distanceSq,
                marginProfile == null ? 0 : marginProfile.columnsUnloaded());
        String decision = score >= 80 ? "good_fit" : (score >= 55 ? "usable_with_caution" : "poor_fit");
        if (profile == null || profile.columnsScanned() == 0) decision = "no_surface";

        return new Candidate(originX, originY, originZ, score, decision, groundY, span,
                buryDepth, strategy, profile == null ? 0 : profile.columnsScanned(),
                unloaded, collisions, topBlocks, warnings, distanceSq);
    }

    private int collisionCount(@Nonnull World world,
                               int minX, int minY, int minZ,
                               int sizeX, int sizeY, int sizeZ) {
        long cells = (long) sizeX * sizeY * sizeZ;
        if (cells <= 0 || cells > MAX_COLLISION_SCAN_CELLS) return 0;
        int collisions = 0;
        for (int dx = 0; dx < sizeX; dx++) {
            int wx = minX + dx;
            int lx = wx & 31;
            for (int dz = 0; dz < sizeZ; dz++) {
                int wz = minZ + dz;
                int lz = wz & 31;
                WorldChunk chunk = world.getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(wx, wz));
                if (chunk == null) continue;
                for (int dy = 0; dy < sizeY; dy++) {
                    int y = minY + dy;
                    if (y < GroundSurveyHelpers.WORLD_Y_MIN || y > GroundSurveyHelpers.WORLD_Y_MAX) continue;
                    try {
                        int id = chunk.getBlock(lx, y, lz);
                        if (id != BlockType.EMPTY_ID) collisions++;
                    } catch (Throwable ignored) {
                    }
                }
            }
        }
        return collisions;
    }

    @Nullable
    private PrefabShape resolveShape(@Nonnull String bareId) {
        BlockSelection selection = resolveSelection(bareId);
        int foundationDepth = 0;
        if (selection != null) {
            try {
                foundationDepth = PrefabFoundationDetector.detect(selection, names);
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[prefab-placement-sonar] foundation detect failed", t);
            }
        }

        PrefabCatalog.Entry entry = catalog.get(bareId);
        if (entry != null && entry.footprint() != null) {
            int[] mn = entry.footprint().min();
            int[] mx = entry.footprint().max();
            int[] sz = entry.footprint().size();
            int[] anchor = entry.anchor() == null ? new int[] {0, 0, 0} : entry.anchor();
            return new PrefabShape(mn[0], mn[1], mn[2], mx[0], mx[1], mx[2],
                    sz[0], sz[1], sz[2], anchor, foundationDepth);
        }

        if (selection != null && selection.hasSelectionBounds()) {
            Vector3i mn = selection.getSelectionMin();
            Vector3i mx = selection.getSelectionMax();
            if (mn != null && mx != null) {
                return new PrefabShape(mn.x, mn.y, mn.z, mx.x, mx.y, mx.z,
                        mx.x - mn.x + 1, mx.y - mn.y + 1, mx.z - mn.z + 1,
                        new int[] {0, 0, 0}, foundationDepth);
            }
        }
        return null;
    }

    @Nullable
    private static BlockSelection resolveSelection(@Nonnull String bareId) {
        String withSuffix = bareId.endsWith(".prefab.json") ? bareId : bareId + ".prefab.json";
        try {
            PrefabStore store = PrefabStore.get();
            BlockSelection sel = tryLookup(store::getAssetPrefab, withSuffix);
            if (sel != null) return sel;
            sel = tryLookup(store::getAssetPrefabFromAnyPack, withSuffix);
            if (sel != null) return sel;
            return tryLookup(store::getServerPrefab, withSuffix);
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static BlockSelection tryLookup(@Nonnull java.util.function.Function<String, BlockSelection> lookup,
                                            @Nonnull String id) {
        try {
            return lookup.apply(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int chooseGroundY(@Nonnull GroundSurveyHelpers.TerrainProfile profile) {
        if (profile.span() <= 1) return profile.medianY();
        if (profile.span() <= 3) return profile.minY();
        return profile.medianY();
    }

    private static void warnSurface(@Nonnull Map<String, Integer> topBlocks, @Nonnull List<String> warnings) {
        for (String name : topBlocks.keySet()) {
            String lower = name.toLowerCase();
            if (lower.contains("water") || lower.contains("fluid")) {
                warnings.add("fluid surface in footprint");
                return;
            }
            if (name.startsWith("Wood_") || name.startsWith("Furniture_") || name.startsWith("Door_")) {
                warnings.add("structure-like surface in footprint");
                return;
            }
            if (name.startsWith("Foliage_") || name.startsWith("Plant_") || name.startsWith("Tree_")) {
                warnings.add("foliage in footprint");
                return;
            }
        }
    }

    private static int score(int span, int slopeTolerance, int unloaded, int collisions,
                             int distanceSq, int marginUnloaded) {
        int score = 100;
        score -= Math.max(0, span - slopeTolerance) * 16;
        score -= Math.min(span, 6) * 3;
        score -= Math.min(unloaded * 4, 40);
        score -= Math.min(marginUnloaded * 2, 20);
        score -= Math.min(collisions * 2, 45);
        score -= Math.min(distanceSq / 16, 18);
        return Math.max(0, Math.min(100, score));
    }

    @Nonnull
    private static String render(@Nonnull String prefabId,
                                 @Nonnull PrefabShape shape,
                                 int centerX, int centerY, int centerZ,
                                 int searchRadius, int margin, int candidateStep,
                                 @Nonnull List<Candidate> candidates) {
        StringBuilder b = new StringBuilder(1024 + candidates.size() * 256);
        b.append('{');
        b.append("\"prefab_id\":\"").append(esc(prefabId)).append('"');
        b.append(",\"prefab_footprint\":{");
        b.append("\"min\":[").append(shape.minX()).append(',').append(shape.minY()).append(',').append(shape.minZ()).append(']');
        b.append(",\"max\":[").append(shape.maxX()).append(',').append(shape.maxY()).append(',').append(shape.maxZ()).append(']');
        b.append(",\"size\":[").append(shape.sizeX()).append(',').append(shape.sizeY()).append(',').append(shape.sizeZ()).append(']');
        b.append(",\"anchor\":[").append(shape.anchor()[0]).append(',').append(shape.anchor()[1]).append(',').append(shape.anchor()[2]).append(']');
        b.append('}');
        b.append(",\"search\":{\"center\":[").append(centerX).append(',').append(centerY).append(',').append(centerZ)
                .append("],\"radius\":").append(searchRadius)
                .append(",\"margin\":").append(margin)
                .append(",\"candidate_step\":").append(candidateStep).append('}');
        if (!candidates.isEmpty()) {
            Candidate best = candidates.get(0);
            b.append(",\"best_origin\":[").append(best.originX()).append(',').append(best.originY())
                    .append(',').append(best.originZ()).append(']');
            b.append(",\"summary\":\"").append(esc(summary(best, centerX, centerZ))).append('"');
        }
        b.append(",\"candidates\":[");
        for (int i = 0; i < candidates.size(); i++) {
            if (i > 0) b.append(',');
            appendCandidate(b, candidates.get(i));
        }
        b.append("]}");
        return b.toString();
    }

    private static void appendCandidate(@Nonnull StringBuilder b, @Nonnull Candidate c) {
        b.append('{');
        b.append("\"origin\":[").append(c.originX()).append(',').append(c.originY()).append(',').append(c.originZ()).append(']');
        b.append(",\"score\":").append(c.score());
        b.append(",\"decision\":\"").append(c.decision()).append('"');
        b.append(",\"ground_y\":").append(c.groundY());
        b.append(",\"slope_span\":").append(c.slopeSpan());
        b.append(",\"bury_depth_suggestion\":").append(c.buryDepth());
        b.append(",\"slope_strategy_suggestion\":\"").append(c.slopeStrategy()).append('"');
        b.append(",\"columns_scanned\":").append(c.columnsScanned());
        b.append(",\"columns_unloaded\":").append(c.columnsUnloaded());
        b.append(",\"collision_count\":").append(c.collisionCount());
        b.append(",\"surface_top_blocks\":{");
        int n = 0;
        for (Map.Entry<String, Integer> e : c.topBlocks().entrySet()) {
            if (n >= 6) break;
            if (n > 0) b.append(',');
            b.append('"').append(esc(e.getKey())).append("\":").append(e.getValue());
            n++;
        }
        b.append('}');
        b.append(",\"warnings\":[");
        for (int i = 0; i < c.warnings().size(); i++) {
            if (i > 0) b.append(',');
            b.append('"').append(esc(c.warnings().get(i))).append('"');
        }
        b.append("]}");
    }

    @Nonnull
    private static String summary(@Nonnull Candidate best, int centerX, int centerZ) {
        int dx = best.originX() - centerX;
        int dz = best.originZ() - centerZ;
        return "Best fit is origin (" + best.originX() + "," + best.originY() + "," + best.originZ()
                + "), offset (" + dx + "," + dz + "), score " + best.score()
                + ", slope span " + best.slopeSpan()
                + ", collisions " + best.collisionCount()
                + ", bury_depth " + best.buryDepth() + ".";
    }

    @Nonnull
    private static String normaliseBareId(@Nonnull String raw) {
        String s = raw.trim();
        if (s.startsWith("/")) s = s.substring(1).trim();
        if (s.endsWith(".prefab.json")) s = s.substring(0, s.length() - ".prefab.json".length());
        return s;
    }

    private static int playerYOrDefault(@Nonnull Store<EntityStore> store,
                                        @Nullable Ref<EntityStore> playerEntity,
                                        int fallback) {
        if (playerEntity == null) return fallback;
        TransformComponent t = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (t == null) return fallback;
        return (int) Math.floor(t.getPosition().y);
    }

    @Nullable
    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Integer v = optionalInt(args, key);
        return v == null ? fallback : v;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(v, hi));
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + esc(message) + "\"}";
    }

    @Nonnull
    private static String esc(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", " ")
                .replace("\r", " ");
    }

    private record PrefabShape(
            int minX, int minY, int minZ,
            int maxX, int maxY, int maxZ,
            int sizeX, int sizeY, int sizeZ,
            @Nonnull int[] anchor,
            int foundationDepth) {}

    private record Candidate(
            int originX,
            int originY,
            int originZ,
            int score,
            @Nonnull String decision,
            int groundY,
            int slopeSpan,
            int buryDepth,
            @Nonnull String slopeStrategy,
            int columnsScanned,
            int columnsUnloaded,
            int collisionCount,
            @Nonnull Map<String, Integer> topBlocks,
            @Nonnull List<String> warnings,
            int distanceSq) {
        Candidate {
            topBlocks = new LinkedHashMap<>(topBlocks);
            warnings = List.copyOf(warnings);
        }
    }
}
