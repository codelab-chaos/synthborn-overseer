package com.codelabchaos.synthoverseer.tools.scan;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * LLM-facing terrain scanner tool (Story M5.1). Bins the world around a centre into 8
 * compass sectors (N, NE, E, SE, S, SW, W, NW), runs {@link TerrainScanner} for raw
 * heightmap data, then {@link TerrainFeatures} for buildable patches + avoid zones + a
 * per-sector summary the LLM can quote back to the player.
 *
 * <h2>What the LLM uses this for</h2>
 *
 * <ul>
 *   <li>Answering "where's a good spot to build my house?" — pick highest-rated patch.</li>
 *   <li>Answering "what's around me?" at scales beyond {@code query_surroundings}'s 7-15
 *       block sonar.</li>
 *   <li>Resolving "build it over there" — pick sector matching the player's intent.</li>
 *   <li>Plot selection for {@code materialize_building} — flat ground near the player.</li>
 *   <li>Future Epic D village compiler — feeds buildable_patches into plot planning.</li>
 * </ul>
 *
 * <h2>Parameters</h2>
 *
 * <ul>
 *   <li>{@code center_x}, {@code center_z} — optional; defaults to the player's position.
 *       Y is read from the player's transform when defaulting; not used to bound the scan.</li>
 *   <li>{@code radius} — half-side of the square scan, 1 to {@link #MAX_RADIUS}. Default
 *       {@link #DEFAULT_RADIUS}.</li>
 *   <li>{@code max_patches_per_sector} — bound on patches reported per sector. Defaults to 3.</li>
 *   <li>{@code min_patch_size} — minimum buildable patch side. Default 4.</li>
 *   <li>{@code max_slope} — max Y variance within a patch. Default 1 (very flat).</li>
 * </ul>
 *
 * <h2>Result shape</h2>
 *
 * <pre>{@code
 * { "center": [x, y, z],
 *   "radius": 24,
 *   "elapsed_ms": 47,
 *   "scanned_cells": 2401,
 *   "unloaded_columns": 0,
 *   "global_summary": "Mixed forest/grass; largest flat area NE; water S",
 *   "sectors": {
 *     "N":  { "dominant": "forest", "summary": "North: forest, biggest flat 12×8 (flat)",
 *             "buildable_patches": [{"center":[5,64,-20], "size":[12,8], "material":"Soil_Grass", "slope":"flat"}],
 *             "avoid_zones": [],
 *             "cells_observed": 300 },
 *     ...
 *   } }
 * }</pre>
 */
public final class ScanTerrainTool implements Tool {

    private static final Logger LOG = Logger.getLogger(ScanTerrainTool.class.getName());

    public static final String NAME = "scan_terrain";

    public static final int DEFAULT_RADIUS = 24;
    public static final int MAX_RADIUS = 96;
    private static final long WORLD_HOP_TIMEOUT_MS = 15_000L;

    private static final String DESCRIPTION =
            "Scan terrain around a point and return 8 compass sectors (N, NE, E, SE, S, SW, "
                    + "W, NW) with per-sector summaries — dominant terrain (forest, water, "
                    + "open ground, rocky, snow, built), buildable patches (flat ground "
                    + "suitable for placing structures), avoid zones (water, existing builds). "
                    + "Single-coordinate input, sector-grained output. Defaults to scanning "
                    + "around the calling player; supply center_x/center_z to scan elsewhere. "
                    + "Use this for 'where should I build my house?', 'what's to the north?', "
                    + "'is there water nearby?', or as the input to village layout. Bounded "
                    + "radius keeps the scan under ~200ms even at max.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"center_x\":{\"type\":\"integer\",\"description\":\"World X for scan "
                    + "centre. Defaults to player position.\"},"
                    + "\"center_z\":{\"type\":\"integer\",\"description\":\"World Z for scan "
                    + "centre. Defaults to player position.\"},"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":" + MAX_RADIUS
                    + ",\"description\":\"Half-side of the square scan. Default "
                    + DEFAULT_RADIUS + ".\"},"
                    + "\"max_patches_per_sector\":{\"type\":\"integer\",\"minimum\":1,\"maximum\":10,"
                    + "\"description\":\"Cap on patches reported per sector. Default 3.\"},"
                    + "\"min_patch_size\":{\"type\":\"integer\",\"minimum\":2,\"maximum\":12,"
                    + "\"description\":\"Smallest reportable patch side. Default 4.\"},"
                    + "\"max_slope\":{\"type\":\"integer\",\"minimum\":0,\"maximum\":6,"
                    + "\"description\":\"Maximum Y variance within a buildable patch. "
                    + "Default 1 (very flat).\"}"
                    + "},"
                    + "\"required\":[]}";

    private final BlockNameRegistry nameRegistry = new BlockNameRegistry();

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();

        Integer overrideX = optionalInt(args, "center_x");
        Integer overrideZ = optionalInt(args, "center_z");
        int radius = clamp(intArg(args, "radius", DEFAULT_RADIUS), 1, MAX_RADIUS);
        int minPatch = clamp(intArg(args, "min_patch_size", 4), 2, 12);
        int maxPatchesPerSector = clamp(intArg(args, "max_patches_per_sector", 3), 1, 10);
        int maxSlope = clamp(intArg(args, "max_slope", 1), 0, 6);

        boolean originProvided = overrideX != null && overrideZ != null;
        if (!originProvided && playerEntity == null) {
            return error("no player context AND no center_x/center_z supplied — "
                    + "scan_terrain needs a position");
        }

        TerrainFeatures.Options options = new TerrainFeatures.Options(minPatch, maxSlope, maxPatchesPerSector);

        World world = context.world();
        Store<EntityStore> store = context.store();

        // Capture origin / player ref as primitives + a non-null flag BEFORE the lambda so
        // the world-thread closure doesn't need JDT to prove non-nullness across the boundary.
        final int explicitX = overrideX != null ? overrideX.intValue() : 0;
        final int explicitZ = overrideZ != null ? overrideZ.intValue() : 0;
        final boolean useExplicit = originProvided;
        final Ref<EntityStore> playerRef = playerEntity;

        CompletableFuture<String> resultFuture = new CompletableFuture<>();
        world.execute(() -> {
            try {
                int cx, cy, cz;
                if (useExplicit) {
                    cx = explicitX;
                    cz = explicitZ;
                    cy = 64; // Y is informational in the result; not used for the scan
                    if (playerRef != null) {
                        TransformComponent t = store.getComponent(playerRef, TransformComponent.getComponentType());
                        if (t != null) cy = (int) Math.floor(t.getPosition().y);
                    }
                } else {
                    // playerRef must be non-null here — the upstream guard refused the call
                    // when neither origin nor player was available.
                    if (playerRef == null) {
                        resultFuture.complete(error("no player ref for default-origin scan"));
                        return;
                    }
                    TransformComponent t = store.getComponent(playerRef, TransformComponent.getComponentType());
                    if (t == null) {
                        resultFuture.complete(error("player has no TransformComponent — "
                                + "cannot determine scan centre"));
                        return;
                    }
                    Vector3d pos = t.getPosition();
                    cx = (int) Math.floor(pos.x);
                    cy = (int) Math.floor(pos.y);
                    cz = (int) Math.floor(pos.z);
                }

                TerrainScanner.RawScan raw = TerrainScanner.scan(world, cx, cy, cz, radius);
                TerrainFeatures.Features features = TerrainFeatures.extract(raw, nameRegistry::name, options);
                LOG.info("[scan_terrain] centre=(" + cx + "," + cy + "," + cz + ") radius=" + radius
                        + " elapsed=" + raw.elapsedMs() + "ms unloaded=" + raw.unloadedColumns());
                resultFuture.complete(renderResponse(raw, features));
            } catch (Throwable t) {
                resultFuture.completeExceptionally(t);
            }
        });

        try {
            return resultFuture.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[scan_terrain] world-hop failed", t);
            return error("world-thread hop failed: " + String.valueOf(t.getMessage()));
        }
    }

    @Nonnull
    private static String renderResponse(@Nonnull TerrainScanner.RawScan raw,
                                         @Nonnull TerrainFeatures.Features features) {
        StringBuilder b = new StringBuilder(1024);
        b.append('{');
        b.append("\"center\":[").append(features.center()[0]).append(',')
                .append(features.center()[1]).append(',').append(features.center()[2]).append("],");
        b.append("\"radius\":").append(features.radius()).append(',');
        b.append("\"elapsed_ms\":").append(raw.elapsedMs()).append(',');
        b.append("\"scanned_cells\":").append(features.totalCells()).append(',');
        b.append("\"unloaded_columns\":").append(features.unloadedColumns()).append(',');
        b.append("\"global_summary\":\"").append(esc(features.globalSummary())).append("\",");
        b.append("\"sectors\":{");
        boolean firstSector = true;
        for (Map.Entry<String, TerrainFeatures.Sector> e : features.sectors().entrySet()) {
            if (!firstSector) b.append(',');
            firstSector = false;
            appendSector(b, e.getKey(), e.getValue());
        }
        b.append("}}");
        return b.toString();
    }

    private static void appendSector(@Nonnull StringBuilder b, @Nonnull String name,
                                     @Nonnull TerrainFeatures.Sector sector) {
        b.append('"').append(name).append("\":{");
        b.append("\"dominant\":\"").append(esc(sector.dominantTerrain())).append("\",");
        b.append("\"summary\":\"").append(esc(sector.summary())).append("\",");
        b.append("\"cells_observed\":").append(sector.cellsObserved()).append(',');
        b.append("\"buildable_patches\":[");
        appendPatches(b, sector.buildablePatches());
        b.append("],\"avoid_zones\":[");
        appendZones(b, sector.avoidZones());
        b.append("]}");
    }

    private static void appendPatches(@Nonnull StringBuilder b, @Nonnull List<TerrainFeatures.Patch> patches) {
        for (int i = 0; i < patches.size(); i++) {
            if (i > 0) b.append(',');
            TerrainFeatures.Patch p = patches.get(i);
            b.append("{\"center\":[").append(p.center()[0]).append(',')
                    .append(p.center()[1]).append(',').append(p.center()[2]).append("],");
            b.append("\"size\":[").append(p.size()[0]).append(',').append(p.size()[1]).append("],");
            b.append("\"material\":\"").append(esc(p.material())).append("\",");
            b.append("\"slope\":\"").append(esc(p.slope())).append("\"}");
        }
    }

    private static void appendZones(@Nonnull StringBuilder b, @Nonnull List<TerrainFeatures.AvoidZone> zones) {
        for (int i = 0; i < zones.size(); i++) {
            if (i > 0) b.append(',');
            TerrainFeatures.AvoidZone z = zones.get(i);
            b.append("{\"kind\":\"").append(esc(z.kind())).append("\",");
            b.append("\"world\":[").append(z.world()[0]).append(',')
                    .append(z.world()[1]).append(',').append(z.world()[2]).append("],");
            b.append("\"size\":[").append(z.size()[0]).append(',').append(z.size()[1]).append("]}");
        }
    }

    private static Integer optionalInt(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(v, hi)); }

    @Nonnull
    private static String error(@Nonnull String message) {
        return "{\"error\":\"" + esc(message) + "\"}";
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
