package com.codelabchaos.synthoverseer.tools.place;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.ground.GroundSurveyHelpers;
import com.codelabchaos.synthoverseer.tools.place.ground.PrefabFoundationDetector;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.server.core.universe.world.chunk.WorldChunk;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Place a Hytale-shipped or user-saved prefab in the world at (or near) the player. The
 * first M4 / Epic A primitive that lets the LLM choose from the 7,825 built-in prefabs
 * (catalog indexed at {@code docs/hytale-prefabs-index.json} and grouped at
 * {@code docs/hytale-prefabs.md}) and materialise one as a unit.
 *
 * <h2>Lookup order</h2>
 *
 * <ol>
 *   <li>{@code PrefabStore.getAssetPrefab(id)} — covers the 7,825 built-ins (those tagged
 *       {@code [HytaleAssets]} in {@code /prefab list}).</li>
 *   <li>{@code PrefabStore.getServerPrefab(id)} — covers anything saved via {@code /prefab save}
 *       or our future {@code save_prefab} tool.</li>
 * </ol>
 *
 * Whichever returns a non-null {@link BlockSelection} first wins. Failure mode is a clean
 * {@code {"error":"prefab '<id>' not found"}} the LLM can recover from.
 *
 * <h2>Id format</h2>
 *
 * Either of these is accepted (we normalise):
 *
 * <ul>
 *   <li>{@code Trees/Wisteria/Stage_1/Wisteria_Stage1_001.prefab.json}</li>
 *   <li>{@code Trees/Wisteria/Stage_1/Wisteria_Stage1_001}</li>
 *   <li>{@code /Trees/Wisteria/Stage_1/Wisteria_Stage1_001}</li>
 * </ul>
 *
 * The catalog index emits the bare form (no extension); we strip {@code .prefab.json} and
 * leading slashes defensively.
 *
 * <h2>Safety</h2>
 *
 * <ul>
 *   <li>Default-deny via the tool registry.</li>
 *   <li>Player offsets clamped to ±{@link #MAX_OFFSET} blocks from the calling player.</li>
 *   <li>Sender = the calling player. Permissions track real player rights.</li>
 *   <li>Audit log every placement: who, what, where, prefab id.</li>
 *   <li>No rotation in v0 — the LLM should pick a prefab that already faces the right way.
 *       Rotation comes as a follow-up.</li>
 * </ul>
 */
public final class PlacePrefabTool implements Tool {

    private static final Logger LOG = Logger.getLogger(PlacePrefabTool.class.getName());

    public static final String NAME = "place_prefab";

    private static final int MAX_OFFSET = 16;
    private static final long WORLD_HOP_TIMEOUT_MS = 8_000L;

    private final com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog catalog;
    private final PlacementJournal journal;
    /** Local cache for block-id → name resolution used by ground-survey + foundation detect. */
    private final BlockNameRegistry names = new BlockNameRegistry();

    public PlacePrefabTool(@Nonnull com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog catalog,
                           @Nonnull PlacementJournal journal) {
        this.catalog = catalog;
        this.journal = journal;
    }

    private static final String DESCRIPTION =
            "Place a single Hytale prefab in the world. Choose from the 7,825 built-in "
                    + "Hytale prefabs (cave formations, dungeon rooms, trees, rocks, plants, "
                    + "and biome-themed buildings under Monuments/Incidental) or any prefab "
                    + "you saved previously. The id is the path under _Assets/Server/Prefabs/ "
                    + "minus the .prefab.json suffix. By default the prefab is GROUND-SNAPPED "
                    + "to the terrain at the target (x,z): a footprint survey finds the ground "
                    + "Y, foundation depth is auto-detected from the prefab's bottom layers, "
                    + "and the prefab is sunk by that depth so its visible base sits at ground "
                    + "level. Pass place_in_air=true to skip all of this and place at the "
                    + "player's exact Y. Override bury_depth (0..5) when the auto-detect "
                    + "guesses wrong. dx/dz offsets shift the X/Z target from the player "
                    + "(clamped to +/-" + MAX_OFFSET + "); dy is honored only when "
                    + "place_in_air=true. On steep terrain (Y span >= 4 across the footprint) "
                    + "the default 'auto' slope_strategy REFUSES the placement and returns the "
                    + "terrain profile — retry with slope_strategy='min' to cut into the hill "
                    + "or 'max' to float the low side.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"prefab_id\":{\"type\":\"string\",\"description\":\"Path under "
                    + "_Assets/Server/Prefabs/ without the .prefab.json suffix. Example: "
                    + "\\\"Monuments/Incidental/Grasslands/Houses/Plains/Incidental_Grasslands_Plains_001\\\".\"},"
                    + "\"dx\":{\"type\":\"integer\",\"description\":\"X offset from the "
                    + "player's position; capped at +/-" + MAX_OFFSET + ". Default 0.\"},"
                    + "\"dy\":{\"type\":\"integer\",\"description\":\"Y offset from the "
                    + "player's position; capped at +/-" + MAX_OFFSET + ". ONLY honored when "
                    + "place_in_air=true. Default 0.\"},"
                    + "\"dz\":{\"type\":\"integer\",\"description\":\"Z offset from the "
                    + "player's position; capped at +/-" + MAX_OFFSET + ". Default 0.\"},"
                    + "\"place_in_air\":{\"type\":\"boolean\",\"description\":\"Skip ground-snap. "
                    + "Place at the player's exact Y (+dy). Default false.\"},"
                    + "\"ground_snap\":{\"type\":\"boolean\",\"description\":\"Auto-snap the prefab's "
                    + "visible base to the surveyed ground at the target (x,z). Default true. "
                    + "Ignored when place_in_air=true.\"},"
                    + "\"bury_depth\":{\"type\":\"integer\",\"description\":\"Override the "
                    + "auto-detected foundation depth (0..5). Use this when the prefab still "
                    + "looks too high or too sunk after a default placement. -1 = auto-detect "
                    + "(default).\"},"
                    + "\"slope_strategy\":{\"type\":\"string\",\"enum\":[\"auto\",\"flat\",\"min\",\"max\",\"median\"],"
                    + "\"description\":\"How to pick ground Y when the footprint spans uneven "
                    + "terrain. 'auto' (default) refuses steep spots; 'min' cuts into the hill; "
                    + "'max' floats the low side; 'median'/'flat' use the median Y.\"}"
                    + "},"
                    + "\"required\":[\"prefab_id\"]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isToolEnabled(NAME, true);
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) throws Exception {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return "{\"error\":\"no player context — place_prefab requires an in-game caller\"}";
        }

        Object rawId = args.get("prefab_id");
        if (!(rawId instanceof String s) || s.isBlank()) {
            return "{\"error\":\"missing or empty 'prefab_id' argument\"}";
        }
        String prefabId = normaliseId(s);

        int dx = clampOffset(intArg(args, "dx", 0));
        int dy = clampOffset(intArg(args, "dy", 0));
        int dz = clampOffset(intArg(args, "dz", 0));
        boolean placeInAir = boolArg(args, "place_in_air", false);
        boolean groundSnap = boolArg(args, "ground_snap", true);
        int buryOverride = intArg(args, "bury_depth", -1);
        String slopeStrategy = stringArg(args, "slope_strategy", "auto");

        World world = context.world();
        Store<EntityStore> store = context.store();
        final PlacementOptions opts = new PlacementOptions(dx, dy, dz,
                placeInAir, groundSnap, buryOverride, slopeStrategy);

        CompletableFuture<String> result = new CompletableFuture<>();
        world.execute(() -> {
            try {
                result.complete(placeOnWorldThread(playerEntity, store, world, prefabId, opts));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] world-hop failed", t);
            return "{\"error\":\"world-thread hop failed: "
                    + escapeJson(String.valueOf(t.getMessage())) + "\"}";
        }
    }

    /** Runs on the world thread. Reads player pos, looks up prefab, ground-snaps, places. */
    @Nonnull
    private String placeOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      @Nonnull World world,
                                      @Nonnull String prefabId,
                                      @Nonnull PlacementOptions opts) {
        PlayerRef sender = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return "{\"error\":\"caller has no PlayerRef component — cannot place as that sender\"}";
        }
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null) {
            return "{\"error\":\"player has no TransformComponent — cannot determine position\"}";
        }
        Vector3d pos = transform.getPosition();
        int targetX = (int) Math.floor(pos.x) + opts.dx();
        int targetZ = (int) Math.floor(pos.z) + opts.dz();
        int playerFloorY = (int) Math.floor(pos.y);

        BlockSelection selection = resolvePrefab(prefabId);
        if (selection == null) {
            return "{\"error\":\"prefab '" + escapeJson(prefabId) + "' not found in asset store or server-saved catalog\"}";
        }

        // Ground-snap pipeline. Reads the prefab's bbox (from the catalog if indexed, else
        // from the selection itself), surveys the footprint at (targetX, targetZ), picks a
        // ground Y per slope_strategy, auto-detects foundation depth, and lowers the anchor
        // so the visible base sits at ground level.
        //
        // place_in_air=true → skip all of this, use the player's exact Y (legacy behavior).
        // ground_snap=false → also skip; legacy behavior.
        String bareIdForCatalog = prefabId.endsWith(".prefab.json")
                ? prefabId.substring(0, prefabId.length() - ".prefab.json".length())
                : prefabId;
        com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog.Entry catEntry = catalog.get(bareIdForCatalog);

        int targetY;
        // Ground-snap result fields (populated only when ground-snap runs).
        GroundSurveyHelpers.TerrainProfile profile = null;
        int chosenGroundY = Integer.MIN_VALUE;
        String appliedStrategy = "none";
        int appliedBuryDepth = 0;
        int prefabMinY = 0;

        if (opts.placeInAir() || !opts.groundSnap()) {
            targetY = playerFloorY + opts.dy();
        } else {
            int[] prefabMin;
            int[] prefabSize;
            if (catEntry != null && catEntry.footprint() != null
                    && catEntry.footprint().min() != null && catEntry.footprint().size() != null) {
                prefabMin = catEntry.footprint().min();
                prefabSize = catEntry.footprint().size();
            } else if (selection.hasSelectionBounds()) {
                Vector3i mn = selection.getSelectionMin();
                Vector3i mx = selection.getSelectionMax();
                prefabMin = new int[] { mn.x, mn.y, mn.z };
                prefabSize = new int[] { mx.x - mn.x + 1, mx.y - mn.y + 1, mx.z - mn.z + 1 };
            } else {
                return "{\"error\":\"prefab has no bbox metadata — cannot ground-snap. Retry with place_in_air=true.\"}";
            }
            prefabMinY = prefabMin[1];
            int footprintWorldX = targetX + prefabMin[0];
            int footprintWorldZ = targetZ + prefabMin[2];

            profile = GroundSurveyHelpers.surveyFootprint(world,
                    footprintWorldX, footprintWorldZ, prefabSize[0], prefabSize[2], names);
            if (profile == null) {
                return "{\"error\":\"footprint " + prefabSize[0] + "x" + prefabSize[2]
                        + " exceeded survey cap — retry with place_in_air=true or a smaller prefab\"}";
            }
            if (profile.columnsScanned() == 0) {
                return "{\"error\":\"every column in the target footprint is in an unloaded chunk\"}";
            }

            // Pick ground Y per requested strategy. 'auto' falls through the span cascade.
            String requested = opts.slopeStrategy().toLowerCase();
            switch (requested) {
                case "min" -> { chosenGroundY = profile.minY(); appliedStrategy = "min"; }
                case "max" -> { chosenGroundY = profile.maxY(); appliedStrategy = "max"; }
                case "median" -> { chosenGroundY = profile.medianY(); appliedStrategy = "median"; }
                case "flat" -> {
                    if (profile.span() > 1) {
                        return "{\"ok\":false,\"error\":\"slope_strategy='flat' refused: footprint span="
                                + profile.span() + " (Y " + profile.minY() + ".." + profile.maxY()
                                + "). Retry with 'min'/'max'/'median' or pick a flatter spot.\""
                                + ",\"terrain_profile\":" + renderProfile(profile) + "}";
                    }
                    chosenGroundY = profile.medianY();
                    appliedStrategy = "flat";
                }
                default -> {
                    // 'auto' cascade
                    if (profile.span() <= 1) { chosenGroundY = profile.medianY(); appliedStrategy = "auto:flat"; }
                    else if (profile.span() <= 3) { chosenGroundY = profile.minY(); appliedStrategy = "auto:gentle_slope"; }
                    else {
                        return "{\"ok\":false,\"error\":\"steep terrain (span="
                                + profile.span() + ", Y " + profile.minY() + ".." + profile.maxY()
                                + "). Retry with slope_strategy='min' to cut into the hill, "
                                + "'max' to float the low side, or 'median' for a midpoint.\""
                                + ",\"terrain_profile\":" + renderProfile(profile) + "}";
                    }
                }
            }

            // Foundation depth — auto-detect from the prefab's bottom layers unless overridden.
            if (opts.buryDepthOverride() >= 0) {
                appliedBuryDepth = Math.min(opts.buryDepthOverride(), PrefabFoundationDetector.MAX_LAYERS_CHECKED);
            } else {
                try {
                    appliedBuryDepth = PrefabFoundationDetector.detect(selection, names);
                } catch (Throwable t) {
                    LOG.log(Level.FINE, "[place_prefab] foundation detect threw — defaulting to 0", t);
                    appliedBuryDepth = 0;
                }
            }

            // Anchor Y = (ground - bury) - prefab_min_y so the bbox bottom lands exactly at
            // (ground - bury). For prefabs whose anchor sits above the bbox bottom (min_y<0),
            // this lifts the anchor accordingly so the lowest block lands on the ground.
            targetY = chosenGroundY - appliedBuryDepth - prefabMinY;
        }

        // Snapshot the bounding box BEFORE placing so remove_placement can restore arbitrary
        // entries N turns later. The catalog gives us the footprint relative to the prefab's
        // anchor; absolute box = [target + min, target + max]. (bareIdForCatalog + catEntry
        // are already resolved above for ground-snap.)
        int snapMinX = targetX, snapMinY = targetY, snapMinZ = targetZ;
        int snapDimX = 0, snapDimY = 0, snapDimZ = 0;
        int[] snapshotBlocks = null;
        if (catEntry != null && catEntry.footprint() != null) {
            int[] mn = catEntry.footprint().min();
            int[] sz = catEntry.footprint().size();
            snapMinX = targetX + mn[0];
            snapMinY = targetY + mn[1];
            snapMinZ = targetZ + mn[2];
            snapDimX = sz[0];
            snapDimY = sz[1];
            snapDimZ = sz[2];
            int volume = snapDimX * snapDimY * snapDimZ;
            if (snapDimX > 0 && snapDimY > 0 && snapDimZ > 0
                    && volume > 0 && volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                snapshotBlocks = captureSnapshot(world, snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ);
                if (snapshotBlocks == null) {
                    LOG.warning("[place_prefab] snapshot capture returned null for prefab="
                            + prefabId + " volume=" + volume + " — placement will be LIFO-undo-only");
                }
            } else if (volume > PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                LOG.info("[place_prefab] skipping snapshot for prefab=" + prefabId
                        + " volume=" + volume + " (> "
                        + PlacementJournal.MAX_SNAPSHOT_VOLUME + " cap) — LIFO undo only");
            }
        }

        Vector3i origin = new Vector3i(targetX, targetY, targetZ);
        long t0 = System.nanoTime();
        try {
            // BlockMask null = no mask, default overwrite behavior. Same shape as
            // /prefab load does internally.
            selection.place(sender, world, origin, null);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] place threw for id=" + prefabId, t);
            return "{\"error\":\"BlockSelection.place threw: "
                    + escapeJson(String.valueOf(t.getMessage())) + "\"}";
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        String who = safeUsername(sender);
        LOG.info("[place_prefab] by=" + who + " prefab=" + prefabId
                + " origin=(" + targetX + "," + targetY + "," + targetZ + ")"
                + " elapsed=" + elapsedMs + "ms");

        // Record in the per-player journal so list_placements / undo_last_placement /
        // remove_placement can find it. The snapshot (if captured above) was taken pre-place,
        // so it represents the original world state in the prefab's bounding box.
        long journalId = 0L;
        try {
            int[] size = (catEntry != null && catEntry.footprint() != null)
                    ? catEntry.footprint().size() : null;
            java.util.UUID playerUuid = sender.getUuid();
            if (playerUuid != null) {
                journalId = journal.append(playerUuid, bareIdForCatalog,
                        targetX, targetY, targetZ, size,
                        snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ,
                        snapshotBlocks);
            }
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] journal append failed (non-fatal)", t);
        }

        StringBuilder b = new StringBuilder(384);
        b.append("{\"placed\":true");
        b.append(",\"prefab_id\":\"").append(escapeJson(prefabId)).append('"');
        b.append(",\"origin\":[").append(targetX).append(',').append(targetY).append(',').append(targetZ).append(']');
        b.append(",\"elapsed_ms\":").append(elapsedMs);
        if (journalId > 0) b.append(",\"journal_id\":").append(journalId);
        b.append(",\"restorable\":").append(snapshotBlocks != null);
        if (profile != null) {
            b.append(",\"ground_y\":").append(chosenGroundY);
            b.append(",\"applied_strategy\":\"").append(escapeJson(appliedStrategy)).append('"');
            b.append(",\"bury_depth\":").append(appliedBuryDepth);
            b.append(",\"prefab_min_y\":").append(prefabMinY);
            b.append(",\"terrain_profile\":").append(renderProfile(profile));
        }
        b.append('}');
        return b.toString();
    }

    /** Compact JSON envelope for the terrain profile — used both in success + refusal paths. */
    @Nonnull
    private static String renderProfile(@Nonnull GroundSurveyHelpers.TerrainProfile p) {
        StringBuilder b = new StringBuilder(256);
        b.append('{');
        b.append("\"origin\":[").append(p.originX()).append(',').append(p.originZ()).append(']');
        b.append(",\"size\":[").append(p.sizeX()).append(',').append(p.sizeZ()).append(']');
        b.append(",\"min_y\":").append(p.minY());
        b.append(",\"max_y\":").append(p.maxY());
        b.append(",\"median_y\":").append(p.medianY());
        b.append(",\"modal_y\":").append(p.modalY());
        b.append(",\"mean_y\":").append(p.meanY());
        b.append(",\"span\":").append(p.span());
        b.append(",\"variance\":").append(p.yVariance());
        b.append(",\"columns_scanned\":").append(p.columnsScanned());
        b.append(",\"columns_unloaded\":").append(p.columnsUnloaded());
        b.append(",\"suggested_strategy\":\"").append(p.suggestedStrategy()).append('"');
        b.append(",\"elapsed_ms\":").append(p.elapsedMs());
        // Top-block histogram — first 6 entries (already sorted descending).
        b.append(",\"top_blocks\":{");
        int n = 0;
        for (var e : p.topBlockHistogram().entrySet()) {
            if (n >= 6) break;
            if (n > 0) b.append(',');
            b.append('"').append(escapeJson(e.getKey())).append("\":").append(e.getValue());
            n++;
        }
        b.append('}');
        // Corners — SW / SE / NW / NE — labelled.
        b.append(",\"corners\":[");
        String[] labels = { "SW", "SE", "NW", "NE" };
        int ci = 0;
        for (var c : p.corners()) {
            if (ci > 0) b.append(',');
            b.append("{\"label\":\"").append(labels[Math.min(ci, labels.length - 1)]).append('"');
            b.append(",\"x\":").append(c.x()).append(",\"z\":").append(c.z());
            b.append(",\"y\":").append(c.y());
            b.append(",\"top_block\":\"").append(escapeJson(c.topBlock())).append('"');
            b.append('}');
            ci++;
        }
        b.append("]}");
        return b.toString();
    }

    /**
     * Read every block id in {@code [minX, minX+dimX) x [minY, minY+dimY) x [minZ, minZ+dimZ)}
     * into a row-major int array. Must be called on the world thread (uses
     * {@code world.getChunkIfLoaded} + {@code chunk.getBlock}).
     *
     * <p>Returns {@code null} if any chunk in the region isn't loaded — we'd rather skip the
     * snapshot than capture a partial one and silently corrupt the restore later.
     */
    @javax.annotation.Nullable
    private static int[] captureSnapshot(@Nonnull World world,
                                         int minX, int minY, int minZ,
                                         int dimX, int dimY, int dimZ) {
        try {
            int total = dimX * dimY * dimZ;
            int[] out = new int[total];
            for (int dx = 0; dx < dimX; dx++) {
                int wx = minX + dx;
                for (int dz = 0; dz < dimZ; dz++) {
                    int wz = minZ + dz;
                    long chunkKey = ChunkUtil.indexChunkFromBlock(wx, wz);
                    WorldChunk chunk = world.getChunkIfLoaded(chunkKey);
                    if (chunk == null) {
                        LOG.warning("[place_prefab] snapshot abort: chunk not loaded at ("
                                + wx + ",?," + wz + ")");
                        return null;
                    }
                    int lx = wx & 31;
                    int lz = wz & 31;
                    for (int dy = 0; dy < dimY; dy++) {
                        int wy = minY + dy;
                        if (wy < 0 || wy > 255) {
                            out[(dx * dimY + dy) * dimZ + dz] = BlockType.EMPTY_ID;
                            continue;
                        }
                        int blockId;
                        try {
                            blockId = chunk.getBlock(lx, wy, lz);
                        } catch (Throwable t) {
                            blockId = BlockType.EMPTY_ID;
                        }
                        out[(dx * dimY + dy) * dimZ + dz] = blockId;
                    }
                }
            }
            return out;
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] captureSnapshot threw", t);
            return null;
        }
    }

    /**
     * Try the default-pack asset store, then any-pack lookup, then the server-saved catalog.
     * Returns null only if all three miss. Per Hytale docs, {@code getAssetPrefab} and
     * {@code getServerPrefab} are {@code @Nonnull} and throw {@code PrefabLoadException}
     * when the file is missing — so we wrap them with a catching helper. We log the throw
     * reason at WARNING the first time per lookup chain so prefab-not-found becomes a
     * diagnosable signal in the server log, not silent.
     */
    private static BlockSelection resolvePrefab(@Nonnull String id) {
        PrefabStore store;
        try {
            store = PrefabStore.get();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] PrefabStore.get() failed", t);
            return null;
        }
        BlockSelection sel = tryLookup(store::getAssetPrefab, id, "getAssetPrefab");
        if (sel != null) return sel;
        sel = tryLookup(store::getAssetPrefabFromAnyPack, id, "getAssetPrefabFromAnyPack");
        if (sel != null) return sel;
        return tryLookup(store::getServerPrefab, id, "getServerPrefab");
    }

    @javax.annotation.Nullable
    private static BlockSelection tryLookup(@Nonnull java.util.function.Function<String, BlockSelection> lookup,
                                            @Nonnull String id,
                                            @Nonnull String which) {
        try {
            return lookup.apply(id);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[place_prefab] " + which + "('" + id + "') threw: " + t.getMessage());
            return null;
        }
    }

    /**
     * Normalise the LLM-supplied id to the form {@code PrefabStore.getAssetPrefab} accepts:
     * relative path with {@code .prefab.json} suffix. The catalog index emits the bare form
     * (no extension) and the LLM may add a leading slash or drop/include the extension —
     * tolerate all variants and produce the canonical {@code "<path>.prefab.json"}.
     */
    @Nonnull
    private static String normaliseId(@Nonnull String raw) {
        String s = raw.trim();
        if (s.startsWith("/")) s = s.substring(1).trim();
        if (!s.endsWith(".prefab.json")) s = s + ".prefab.json";
        return s;
    }

    private static int clampOffset(int v) {
        if (v > MAX_OFFSET) return MAX_OFFSET;
        if (v < -MAX_OFFSET) return -MAX_OFFSET;
        return v;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v == null) return fallback;
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static boolean boolArg(@Nonnull Map<String, Object> args, @Nonnull String key, boolean fallback) {
        Object v = args.get(key);
        if (v == null) return fallback;
        if (v instanceof Boolean b) return b;
        if (v instanceof String s) {
            String t = s.trim().toLowerCase();
            if (t.equals("true") || t.equals("1") || t.equals("yes")) return true;
            if (t.equals("false") || t.equals("0") || t.equals("no")) return false;
        }
        return fallback;
    }

    @Nonnull
    private static String stringArg(@Nonnull Map<String, Object> args, @Nonnull String key, @Nonnull String fallback) {
        Object v = args.get(key);
        if (v instanceof String s && !s.isBlank()) return s.trim();
        return fallback;
    }

    /** Parsed-and-clamped arg bundle handed to {@link #placeOnWorldThread}. */
    private record PlacementOptions(
            int dx, int dy, int dz,
            boolean placeInAir,
            boolean groundSnap,
            int buryDepthOverride,
            @Nonnull String slopeStrategy) {}

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
    }

    @Nonnull
    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
