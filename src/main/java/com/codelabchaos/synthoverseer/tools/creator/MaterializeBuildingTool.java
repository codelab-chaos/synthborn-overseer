package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.BlockSnapshots;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.place.ground.GroundSurveyHelpers;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3i;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Materialise the calling player's active {@link BuildingSpec} into real world blocks — the
 * design loop's closing step (Story 4.6). The first M4 Creator-tier tool that actually
 * touches the world.
 *
 * <h2>Flow</h2>
 *
 * <ol>
 *   <li>Resolve the calling player's UUID (world-thread hop reads {@code PlayerRef}).</li>
 *   <li>Look up the active spec from {@link CurrentSpecStore} — abort with a structured
 *       error if there isn't one ({@code propose_building} hasn't run, or the 30-minute TTL
 *       expired).</li>
 *   <li>Pick an origin: explicit {@code origin_x/y/z} args if all three were supplied,
 *       otherwise the player's current floor-rounded position.</li>
 *   <li>Compile the spec via {@link SpecCompiler#compile} at the chosen origin.</li>
 *   <li>Build a {@link BlockSelection} via {@link PrefabHelper#toBlockSelection} — surfaces
 *       any unresolved block ids as a structured error so the LLM can swap one and retry.</li>
 *   <li>Call {@code BlockSelection.place(sender, world, origin, null)} which writes the
 *       blocks and registers them in Hytale's native {@code /undo} stack. The journal entry
 *       (no per-block snapshot in v1 — see "Undo" below) gives
 *       {@code undo_last_placement} and {@code list_placements} a handle.</li>
 * </ol>
 *
 * <h2>Origin and rotation</h2>
 *
 * <ul>
 *   <li><b>Origin</b>: explicit args win; missing or partial defaults to player position.
 *       This sidesteps the LLM's facing-blindness (see Spike 3.11 in this board) — the
 *       player's transform is the source of truth, the LLM doesn't have to compute it.</li>
 *   <li><b>Rotation</b>: not exposed in v1. {@code BlockSelection.rotate(Axis.Y, degrees)}
 *       is straightforward to add, but rotating a spec with cardinal-named openings
 *       (north/south/east/west) means the LLM's "south door" semantics drift. Defer until
 *       we have a clean answer; the player can re-propose for a different facing.</li>
 * </ul>
 *
 * <h2>Caps</h2>
 *
 * The {@link SpecCompiler} already enforces v1's hard caps (footprint 2..7 per axis, height
 * 2..6, ≤ 200 cells, world-Y 255). This tool re-checks nothing — duplicating those bounds
 * would just mean two places to remember to bump together.
 *
 * <h2>Undo</h2>
 *
 * Placements go through {@code BlockSelection.place} which registers the LIFO entry in
 * Hytale's native {@code BuilderTools} stack — {@code undo_last_placement} pops that.
 * Per-cell snapshot for selective {@code remove_placement} N-back is deferred; the average
 * building is &lt; 200 cells and the journal accepts snapshot-free entries.
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "ok": true,
 *   "summary": "Materialised 'tudor_garden_shed' at (-145,121,158) — 38 blocks. Native /undo or undo_last_placement reverts.",
 *   "name": "tudor_garden_shed",
 *   "origin": [-145, 121, 158],
 *   "block_count": 38,
 *   "skipped": 0,
 *   "elapsed_ms": 14,
 *   "journal_id": 12 }
 * }</pre>
 *
 * Errors return {@code {"ok": false, "error": "<message>"}}. Common error keys are
 * "no active spec", "block id resolution failed for ...", "BlockSelection.place threw".
 */
public final class MaterializeBuildingTool implements Tool {

    private static final Logger LOG = Logger.getLogger(MaterializeBuildingTool.class.getName());

    public static final String NAME = "materialize_building";

    private static final long WORLD_HOP_TIMEOUT_MS = 12_000L;

    private static final String DESCRIPTION =
            "Place the player's active BuildingSpec into the world. This is step 2 of the "
                    + "build loop: call propose_building (and optionally revise_spec) FIRST to "
                    + "author + let the player review the design, then materialize_building to "
                    + "commit it. Default placement: the SW corner of the floor lands at the "
                    + "player's position (x,z), and Y is GROUND-SNAPPED — a "
                    + "footprint survey finds the ground and sets origin_y so the floor sits "
                    + "exactly on the terrain. On uneven ground the 'auto' slope_strategy "
                    + "REFUSES steep spots (Y span >= 4) and returns the terrain profile; "
                    + "retry with slope_strategy='min' to cut into the hill, 'max' to float "
                    + "the low side, or 'median' for a midpoint. Pass place_in_air=true OR "
                    + "an explicit origin_x/y/z triple to skip ground-snap. The placement is "
                    + "undoable via undo_last_placement or Hytale's native /undo. Only runs "
                    + "if there's an active spec for the caller (TTL: 30 min).";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"origin_x\":{\"type\":\"integer\",\"description\":\"World X for the "
                    + "SW corner of the floor. If any of origin_x/y/z is set, all three must "
                    + "be — otherwise the player's X/Z is used and Y is ground-snapped.\"},"
                    + "\"origin_y\":{\"type\":\"integer\",\"description\":\"World Y for the "
                    + "floor surface. The floor occupies this Y; walls rise above. Only "
                    + "honored when all three origin_x/y/z are supplied.\"},"
                    + "\"origin_z\":{\"type\":\"integer\",\"description\":\"World Z for the "
                    + "SW corner of the floor.\"},"
                    + "\"place_in_air\":{\"type\":\"boolean\",\"description\":\"Skip ground-snap "
                    + "and use the player's exact Y. Default false.\"},"
                    + "\"ground_snap\":{\"type\":\"boolean\",\"description\":\"Auto-snap the "
                    + "floor to surveyed ground at (x,z). Default true. Ignored when "
                    + "place_in_air=true or an explicit origin triple is supplied.\"},"
                    + "\"slope_strategy\":{\"type\":\"string\",\"enum\":[\"auto\",\"flat\",\"min\",\"max\",\"median\"],"
                    + "\"description\":\"How to pick ground Y when the footprint spans uneven "
                    + "terrain. 'auto' (default) refuses span>=4; 'min' cuts into the hill; "
                    + "'max' floats the low side; 'median' uses the midpoint.\"}"
                    + "},"
                    + "\"required\":[]}";

    private final CurrentSpecStore specStore;
    private final PlacementJournal journal;
    private final BlockNameRegistry names = new BlockNameRegistry();

    public MaterializeBuildingTool(@Nonnull CurrentSpecStore specStore,
                                   @Nonnull PlacementJournal journal) {
        this.specStore = specStore;
        this.journal = journal;
    }

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — materialize_building requires an in-game caller");
        }

        // origin: all-or-nothing override. Partial is treated as absent to avoid the LLM
        // accidentally placing at (12, defaultY, 14) when it only meant to set X.
        Integer ox = optionalInt(args, "origin_x");
        Integer oy = optionalInt(args, "origin_y");
        Integer oz = optionalInt(args, "origin_z");
        boolean originProvided = ox != null && oy != null && oz != null;
        boolean placeInAir = boolArg(args, "place_in_air", false);
        boolean groundSnap = boolArg(args, "ground_snap", true);
        String slopeStrategy = stringArg(args, "slope_strategy", "auto");

        World world = context.world();
        Store<EntityStore> store = context.store();
        final BuildOptions opts = new BuildOptions(placeInAir, groundSnap, slopeStrategy);

        CompletableFuture<String> resultFuture = new CompletableFuture<>();
        world.execute(() -> {
            try {
                resultFuture.complete(placeOnWorldThread(
                        playerEntity, store, world,
                        originProvided ? ox : null,
                        originProvided ? oy : null,
                        originProvided ? oz : null,
                        opts));
            } catch (Throwable t) {
                resultFuture.completeExceptionally(t);
            }
        });

        try {
            return resultFuture.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[materialize_building] world-hop failed", t);
            return error("world-thread hop failed: " + String.valueOf(t.getMessage()));
        }
    }

    @Nonnull
    private String placeOnWorldThread(@Nonnull Ref<EntityStore> playerEntity,
                                      @Nonnull Store<EntityStore> store,
                                      @Nonnull World world,
                                      Integer overrideX, Integer overrideY, Integer overrideZ,
                                      @Nonnull BuildOptions opts) {
        PlayerRef sender = store.getComponent(playerEntity, PlayerRef.getComponentType());
        if (sender == null) {
            return error("caller has no PlayerRef component — cannot place as that sender");
        }
        UUID playerUuid = sender.getUuid();
        if (playerUuid == null) {
            return error("caller has no UUID — cannot look up active spec");
        }

        BuildingSpec spec = specStore.get(playerUuid);
        if (spec == null) {
            return error("no active spec for player — call propose_building first "
                    + "(or the 30-minute TTL expired)");
        }

        int originX, originY, originZ;
        // Track for the result envelope so the LLM can see what happened.
        GroundSurveyHelpers.TerrainProfile profile = null;
        String appliedStrategy = "none";

        if (overrideX != null && overrideY != null && overrideZ != null) {
            originX = overrideX;
            originY = overrideY;
            originZ = overrideZ;
        } else {
            TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
            if (transform == null) {
                return error("player has no TransformComponent — cannot determine default origin");
            }
            Vector3d pos = transform.getPosition();
            originX = (int) Math.floor(pos.x);
            originZ = (int) Math.floor(pos.z);
            int playerFloorY = (int) Math.floor(pos.y);

            if (opts.placeInAir() || !opts.groundSnap()) {
                originY = playerFloorY;
            } else {
                // Survey the spec's footprint at (originX, originZ). BuildingSpec footprint:
                // length = X-axis size, width = Z-axis size, SW corner at origin.
                int sizeX = spec.footprint().length();
                int sizeZ = spec.footprint().width();
                profile = GroundSurveyHelpers.surveyFootprint(world, originX, originZ, sizeX, sizeZ, names);
                if (profile == null) {
                    return error("footprint " + sizeX + "x" + sizeZ
                            + " exceeded survey cap — retry with place_in_air=true");
                }
                if (profile.columnsScanned() == 0) {
                    return error("every column in the target footprint is in an unloaded chunk");
                }
                String requested = opts.slopeStrategy().toLowerCase();
                int chosenY;
                switch (requested) {
                    case "min" -> { chosenY = profile.minY(); appliedStrategy = "min"; }
                    case "max" -> { chosenY = profile.maxY(); appliedStrategy = "max"; }
                    case "median" -> { chosenY = profile.medianY(); appliedStrategy = "median"; }
                    case "flat" -> {
                        if (profile.span() > 1) {
                            return "{\"ok\":false,\"error\":\"slope_strategy='flat' refused: footprint span="
                                    + profile.span() + " (Y " + profile.minY() + ".." + profile.maxY()
                                    + "). Retry with 'min'/'max'/'median' or pick a flatter spot.\""
                                    + ",\"terrain_profile\":" + renderProfile(profile) + "}";
                        }
                        chosenY = profile.medianY();
                        appliedStrategy = "flat";
                    }
                    default -> {
                        if (profile.span() <= 1) { chosenY = profile.medianY(); appliedStrategy = "auto:flat"; }
                        else if (profile.span() <= 3) { chosenY = profile.minY(); appliedStrategy = "auto:gentle_slope"; }
                        else {
                            return "{\"ok\":false,\"error\":\"steep terrain (span="
                                    + profile.span() + ", Y " + profile.minY() + ".." + profile.maxY()
                                    + "). Retry with slope_strategy='min' to cut into the hill, "
                                    + "'max' to float the low side, or 'median' for a midpoint.\""
                                    + ",\"terrain_profile\":" + renderProfile(profile) + "}";
                        }
                    }
                }
                // SpecCompiler convention: floor occupies originY, walls rise above. So we
                // want the floor sitting at the chosen ground Y → originY = chosenY.
                originY = chosenY;
            }
        }
        // Capture for the result envelope.
        final GroundSurveyHelpers.TerrainProfile profileFinal = profile;
        final String appliedStrategyFinal = appliedStrategy;

        // Compile — SpecCompiler enforces footprint/height/world-Y/block-count caps.
        List<BlockPlacement> placements;
        try {
            placements = SpecCompiler.compile(spec, originX, originY, originZ);
        } catch (IllegalArgumentException e) {
            return error(e.getMessage());
        }

        // Build the BlockSelection — resolves each id to int via BlockType.
        PrefabHelper.BuildResult build = PrefabHelper.toBlockSelection(placements, originX, originY, originZ);
        if (build.placedCount() == 0) {
            return error("no blocks resolved (unknown_ids=" + joinIds(build.unknownIds())
                    + ") — pick from list_block_roles and retry");
        }

        // Place. BlockSelection.place registers the LIFO entry on Hytale's BuilderTools
        // undo stack — undo_last_placement (which wraps /undo) reverts it. v1 does not
        // capture a per-cell snapshot here; remove_placement N-back is a polish item.
        int snapMinX = Integer.MAX_VALUE, snapMinY = Integer.MAX_VALUE, snapMinZ = Integer.MAX_VALUE;
        int snapMaxX = Integer.MIN_VALUE, snapMaxY = Integer.MIN_VALUE, snapMaxZ = Integer.MIN_VALUE;
        for (BlockPlacement p : placements) {
            if (p.x() < snapMinX) snapMinX = p.x();
            if (p.x() > snapMaxX) snapMaxX = p.x();
            if (p.y() < snapMinY) snapMinY = p.y();
            if (p.y() > snapMaxY) snapMaxY = p.y();
            if (p.z() < snapMinZ) snapMinZ = p.z();
            if (p.z() > snapMaxZ) snapMaxZ = p.z();
        }
        int snapDimX = 0, snapDimY = 0, snapDimZ = 0;
        int[] snapshot = null;
        if (snapMinX <= snapMaxX) {
            snapDimX = snapMaxX - snapMinX + 1;
            snapDimY = snapMaxY - snapMinY + 1;
            snapDimZ = snapMaxZ - snapMinZ + 1;
            int volume = snapDimX * snapDimY * snapDimZ;
            if (volume > 0 && volume <= PlacementJournal.MAX_SNAPSHOT_VOLUME) {
                snapshot = BlockSnapshots.capture(world, snapMinX, snapMinY, snapMinZ,
                        snapDimX, snapDimY, snapDimZ);
            }
        }

        long t0 = System.nanoTime();
        Vector3i origin = new Vector3i(originX, originY, originZ);
        try {
            build.selection().place(sender, world, origin, null);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[materialize_building] BlockSelection.place threw "
                    + "name=" + spec.name() + " origin=(" + originX + "," + originY + "," + originZ + ")", t);
            return error("BlockSelection.place threw: " + String.valueOf(t.getMessage()));
        }
        long elapsedMs = (System.nanoTime() - t0) / 1_000_000;

        // Journal entry so list_placements / undo_last_placement see this in the player's
        // stack. kind="building" distinguishes Overseer-designed buildings (not yet through
        // save_prefab) from catalog prefab placements. No snapshot: building footprints are
        // large and we lean on Hytale's native /undo for these — LIFO-undo-only.
        long journalId = 0L;
        int[] size = new int[]{ snapDimX, snapDimY, snapDimZ };
        try {
            journalId = journal.append(
                    playerUuid,
                    "building",
                    spec.name(),
                    originX, originY, originZ,
                    size,
                    snapMinX, snapMinY, snapMinZ,
                    snapDimX, snapDimY, snapDimZ,
                    snapshot);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[materialize_building] journal append failed (non-fatal)", t);
        }

        String who = safeUsername(sender);
        LOG.info("[materialize_building] by=" + who + " spec=" + spec.name()
                + " origin=(" + originX + "," + originY + "," + originZ + ")"
                + " blocks=" + build.placedCount()
                + (build.skippedCount() > 0 ? " skipped=" + build.skippedCount() : "")
                + " elapsed=" + elapsedMs + "ms");

        return buildOkResponse(spec, originX, originY, originZ, build, elapsedMs, journalId,
                journalId > 0 && snapshot != null,
                profileFinal, appliedStrategyFinal);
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
        b.append(",\"top_blocks\":{");
        int n = 0;
        for (var e : p.topBlockHistogram().entrySet()) {
            if (n >= 6) break;
            if (n > 0) b.append(',');
            b.append('"').append(esc(e.getKey())).append("\":").append(e.getValue());
            n++;
        }
        b.append('}');
        b.append(",\"corners\":[");
        String[] labels = { "SW", "SE", "NW", "NE" };
        int ci = 0;
        for (var c : p.corners()) {
            if (ci > 0) b.append(',');
            b.append("{\"label\":\"").append(labels[Math.min(ci, labels.length - 1)]).append('"');
            b.append(",\"x\":").append(c.x()).append(",\"z\":").append(c.z());
            b.append(",\"y\":").append(c.y());
            b.append(",\"top_block\":\"").append(esc(c.topBlock())).append('"');
            b.append('}');
            ci++;
        }
        b.append("]}");
        return b.toString();
    }

    @Nonnull
    private static String buildOkResponse(@Nonnull BuildingSpec spec,
                                          int originX, int originY, int originZ,
                                          @Nonnull PrefabHelper.BuildResult build,
                                          long elapsedMs, long journalId,
                                          boolean restorable,
                                          GroundSurveyHelpers.TerrainProfile profile,
                                          @Nonnull String appliedStrategy) {
        String summary = "Materialised '" + spec.name() + "' at ("
                + originX + "," + originY + "," + originZ + ") — "
                + build.placedCount() + " blocks"
                + (build.skippedCount() > 0 ? " (" + build.skippedCount() + " skipped)" : "")
                + ". /undo or undo_last_placement reverts.";

        StringBuilder b = new StringBuilder(384);
        b.append('{');
        b.append("\"ok\":true,");
        b.append("\"summary\":\"").append(esc(summary)).append("\",");
        b.append("\"name\":\"").append(esc(spec.name())).append("\",");
        b.append("\"origin\":[").append(originX).append(',').append(originY).append(',').append(originZ).append("],");
        b.append("\"block_count\":").append(build.placedCount()).append(',');
        b.append("\"skipped\":").append(build.skippedCount()).append(',');
        b.append("\"elapsed_ms\":").append(elapsedMs);
        if (journalId > 0) b.append(",\"journal_id\":").append(journalId);
        b.append(",\"restorable\":").append(restorable);
        if (!build.unknownIds().isEmpty()) {
            b.append(",\"unknown_ids\":[");
            for (int i = 0; i < build.unknownIds().size(); i++) {
                if (i > 0) b.append(',');
                b.append('"').append(esc(build.unknownIds().get(i))).append('"');
            }
            b.append(']');
        }
        if (profile != null) {
            b.append(",\"applied_strategy\":\"").append(esc(appliedStrategy)).append('"');
            b.append(",\"terrain_profile\":").append(renderProfile(profile));
        }
        b.append('}');
        return b.toString();
    }

    /**
     * Approximate Y extent of the roof above the wall top — just enough for the journal
     * bounding box to span the whole building. SpecCompiler is authoritative; this is
     * cosmetic data for list_placements.
     */
    private static int roofYOffset(@Nonnull BuildingSpec spec) {
        return spec.roof().shape() == BuildingSpec.Shape.FLAT
                ? 1
                : Math.max(1, spec.roof().pitchBlocks());
    }

    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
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
    private record BuildOptions(boolean placeInAir, boolean groundSnap, @Nonnull String slopeStrategy) {}

    @Nonnull
    private static String joinIds(@Nonnull List<String> ids) {
        if (ids.isEmpty()) return "[]";
        StringBuilder b = new StringBuilder("[");
        for (int i = 0; i < ids.size(); i++) {
            if (i > 0) b.append(',');
            b.append(ids.get(i));
        }
        return b.append(']').toString();
    }

    @Nonnull
    private static String safeUsername(@Nonnull PlayerRef pr) {
        try { return pr.getUsername(); } catch (Throwable t) { return "<unknown>"; }
    }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + esc(message) + "\"}";
    }

    @Nonnull
    private static String esc(@Nonnull String s) {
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
