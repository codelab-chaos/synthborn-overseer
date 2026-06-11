package com.codelabchaos.synthoverseer.tools.lidar;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code lidar_sphere} — full-sphere voxel lidar from the player's eye. Casts rays in every
 * direction at a configurable angular resolution out to a configurable radius (default
 * 128) and reports first-hit per ray. Complements {@code query_surroundings} (BFS sonar):
 * BFS densely samples nearby reachable surfaces; lidar uniformly samples every direction
 * out to the horizon.
 *
 * <h2>When the LLM should pick this over query_surroundings</h2>
 *
 * <ul>
 *   <li>"Where's the {nearest, X} from me?" — lidar gives directional distance for every
 *       compass heading + elevation.</li>
 *   <li>"What's beyond the wall in front of me?" — lidar catches things BFS doesn't (BFS
 *       stops at the wall; lidar walks through to the next surface beyond at any range).</li>
 *   <li>"Describe the whole skyline around me." — lidar is uniform over the sphere.</li>
 * </ul>
 *
 * <h2>Cost guide</h2>
 *
 * angular_resolution=5 (default) → ~2,700 rays, ~35ms, ~50KB payload.
 * angular_resolution=3 → ~7,200 rays, ~95ms, ~140KB payload.
 * Below 3° will likely hitch the server until async raycasting lands.
 */
public final class LidarSphereTool implements Tool {

    private static final Logger LOG = Logger.getLogger(LidarSphereTool.class.getName());

    public static final String NAME = "lidar_sphere";

    private static final int DEFAULT_RADIUS = 128;
    private static final int MIN_RADIUS = 8;
    private static final int MAX_RADIUS = 256;

    /**
     * Default angular resolution = 10° (matches density 2). Range capped at MIN=10° so even
     * explicit angular_resolution overrides can't blow past the density-2 cap.
     */
    private static final double DEFAULT_ANGULAR_RESOLUTION = 10.0;
    private static final double MIN_ANGULAR_RESOLUTION = 10.0;
    private static final double MAX_ANGULAR_RESOLUTION = 30.0;

    /**
     * Density preset → angular_resolution mapping. Capped at MAX_DENSITY=2 because density
     * 4+ in open terrain produces 120KB+ payloads that stall the LLM for 90-160 seconds.
     * If the LLM truly needs denser sampling, it can fall back to explicit
     * angular_resolution and accept the cost.
     */
    private static final double[] DENSITY_TO_RESOLUTION = {
            15.0,   // density 1 — ~288 rays, ~4ms, ~12KB
            10.0    // density 2 — ~648 rays, ~8ms, ~25KB (default + cap)
    };
    private static final int MIN_DENSITY = 1;
    private static final int MAX_DENSITY = DENSITY_TO_RESOLUTION.length;  // = 2
    private static final int DEFAULT_DENSITY = 2;

    /** Generous because 2° resolution can spend ~200ms on world thread today. */
    private static final long WORLD_HOP_TIMEOUT_MS = 30_000L;

    /** Eye-height offset above the player's foot position. Matches SurroundingsTool. */
    private static final double EYE_HEIGHT = 1.6;

    private static final String DESCRIPTION =
            "PREFER THIS over query_surroundings for any 'what's around me at a distance?', "
                    + "'where's the nearest X?', 'describe the area / skyline / horizon', "
                    + "'what's to the north/east/south/west?' question. Full-sphere voxel "
                    + "raycast from the player's eye out to " + DEFAULT_RADIUS + " blocks "
                    + "(360° azimuth × 180° elevation). Returns a histogram of every block "
                    + "type visible + a flat list of per-ray hits with azimuth, elevation, "
                    + "distance, world coords, and block id. Uniform directional sampling "
                    + "= great for narrating 'looking north there's a cliff, looking east "
                    + "there's a tree line, above you it's clear sky'. Use "
                    + "query_surroundings when you specifically need a stitched, dense "
                    + "surface/boundary outline, building-material counts, room/cave shape, "
                    + "or 'can I fit a building here' structural evidence. "
                    + "Args: radius (8-" + MAX_RADIUS + ", default " + DEFAULT_RADIUS + "), "
                    + "density (1 or 2 only; 2=default+max). Optional eye_x/eye_y/eye_z "
                    + "to scan from arbitrary coords (e.g. to check what's around a point "
                    + "the player isn't standing at). All three must be supplied together "
                    + "or all omitted (defaults to player's eye position). "
                    + "Coordinate convention: azimuth 0° = north (-z), increasing clockwise "
                    + "looking down; elevation +90° = straight up, -90° = down.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"radius\":{\"type\":\"integer\",\"minimum\":" + MIN_RADIUS
                    + ",\"maximum\":" + MAX_RADIUS
                    + ",\"description\":\"Ray length cap in blocks. Default " + DEFAULT_RADIUS + ".\"},"
                    + "\"density\":{\"type\":\"integer\",\"minimum\":" + MIN_DENSITY
                    + ",\"maximum\":" + MAX_DENSITY
                    + ",\"description\":\"Sample density. ONLY 1 or 2. "
                    + "1=sparse (~288 rays, ~12KB), 2=default+max (~648 rays, ~25KB). "
                    + "Higher density would produce 120KB+ payloads that stall the LLM.\"},"
                    + "\"angular_resolution\":{\"type\":\"number\",\"minimum\":" + MIN_ANGULAR_RESOLUTION
                    + ",\"maximum\":" + MAX_ANGULAR_RESOLUTION
                    + ",\"description\":\"Advanced override (degrees between rays, smaller=denser). "
                    + "Capped at " + MIN_ANGULAR_RESOLUTION + "° to match the density-2 ceiling.\"},"
                    + "\"eye_x\":{\"type\":\"number\",\"description\":\"Scan origin X. All three "
                    + "eye coords must be set together; omit all to use the player's eye.\"},"
                    + "\"eye_y\":{\"type\":\"number\",\"description\":\"Scan origin Y.\"},"
                    + "\"eye_z\":{\"type\":\"number\",\"description\":\"Scan origin Z.\"}"
                    + "},\"required\":[]}";

    private final BlockNameRegistry names = new BlockNameRegistry();

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return error("no player context — lidar_sphere requires an in-game caller");
        }

        int radius = clampInt(intArg(args, "radius", DEFAULT_RADIUS), MIN_RADIUS, MAX_RADIUS);
        // Resolve angular_resolution: explicit value wins, else density preset, else default.
        double angularRes;
        if (args.get("angular_resolution") != null) {
            angularRes = clampDouble(doubleArg(args, "angular_resolution", DEFAULT_ANGULAR_RESOLUTION),
                    MIN_ANGULAR_RESOLUTION, MAX_ANGULAR_RESOLUTION);
        } else if (args.get("density") != null) {
            int density = clampInt(intArg(args, "density", DEFAULT_DENSITY), MIN_DENSITY, MAX_DENSITY);
            angularRes = DENSITY_TO_RESOLUTION[density - 1];
        } else {
            angularRes = DEFAULT_ANGULAR_RESOLUTION;
        }
        // eye_x/y/z: all-or-nothing override. Partial is treated as absent so a half-set
        // override can't combine with the player's transform in confusing ways.
        Double overrideX = doubleArgOrNull(args, "eye_x");
        Double overrideY = doubleArgOrNull(args, "eye_y");
        Double overrideZ = doubleArgOrNull(args, "eye_z");
        boolean eyeOverride = overrideX != null && overrideY != null && overrideZ != null;
        final int finalRadius = radius;
        final double finalAngularRes = angularRes;
        final boolean finalEyeOverride = eyeOverride;
        final double finalEyeX = eyeOverride ? overrideX : 0;
        final double finalEyeY = eyeOverride ? overrideY : 0;
        final double finalEyeZ = eyeOverride ? overrideZ : 0;

        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                Vector3d eye;
                if (finalEyeOverride) {
                    eye = new Vector3d(finalEyeX, finalEyeY, finalEyeZ);
                } else {
                    TransformComponent transform = context.store().getComponent(
                            playerEntity, TransformComponent.getComponentType());
                    if (transform == null) {
                        result.complete(error("player has no TransformComponent"));
                        return;
                    }
                    Vector3d pos = transform.getPosition();
                    eye = new Vector3d(pos.x, pos.y + EYE_HEIGHT, pos.z);
                }
                SphereLidar.Scan scan = SphereLidar.scan(context.world(), eye,
                        finalRadius, finalAngularRes, names);
                LOG.info("[lidar_sphere] eye=(" + String.format("%.1f", eye.x) + ","
                        + String.format("%.1f", eye.y) + "," + String.format("%.1f", eye.z) + ")"
                        + " r=" + finalRadius + " res=" + finalAngularRes + "°"
                        + " rays=" + scan.raysFired() + " hits=" + scan.raysHit()
                        + " misses=" + scan.missCount() + " unloaded=" + scan.unloadedSeenCount()
                        + " elapsed=" + scan.elapsedMs() + "ms");
                result.complete(renderScan(scan, eye));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });

        try {
            return result.get(WORLD_HOP_TIMEOUT_MS, TimeUnit.MILLISECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[lidar_sphere] world-hop failed", t);
            return error("lidar scan failed: " + t.getClass().getSimpleName());
        }
    }

    @Nonnull
    private static String renderScan(@Nonnull SphereLidar.Scan scan, @Nonnull Vector3d eye) {
        StringBuilder b = new StringBuilder(64 + scan.voxels().size() * 80);
        b.append("{\"ok\":true");
        b.append(",\"eye\":[").append(round1(eye.x)).append(',').append(round1(eye.y))
                .append(',').append(round1(eye.z)).append(']');
        b.append(",\"radius\":").append(scan.radius());
        b.append(",\"angular_resolution_deg\":").append(scan.angularResolutionDeg());
        b.append(",\"rays_fired\":").append(scan.raysFired());
        b.append(",\"rays_hit\":").append(scan.raysHit());
        b.append(",\"misses\":").append(scan.missCount());
        b.append(",\"unique_voxels\":").append(scan.uniqueVoxels());
        b.append(",\"unloaded_chunks_seen\":").append(scan.unloadedSeenCount());
        b.append(",\"elapsed_ms\":").append(scan.elapsedMs());

        // histogram = distinct visible blocks (one count per unique voxel, not per ray) so
        // a wall hit by 50 rays counts once. The LLM reads this as "what types of blocks
        // are visible around me, by distinct cell count."
        b.append(",\"histogram\":{");
        boolean first = true;
        for (Map.Entry<String, Integer> e : scan.histogram().entrySet()) {
            if (!first) b.append(',');
            first = false;
            b.append('"').append(escape(e.getKey())).append("\":").append(e.getValue());
        }
        b.append('}');

        // voxels = deduped per (x,y,z). `rays` is the angular size signal (how many lidar
        // rays converged on this voxel — close walls fill many rays, distant rocks fill
        // one). `d` is the closest ray's distance. `az/el` are the MEAN direction of the
        // rays that hit this voxel so the LLM can describe location without re-derivation.
        b.append(",\"voxels\":[");
        first = true;
        for (SphereLidar.Voxel v : scan.voxels()) {
            if (!first) b.append(',');
            first = false;
            b.append("{\"x\":").append(v.x());
            b.append(",\"y\":").append(v.y());
            b.append(",\"z\":").append(v.z());
            b.append(",\"b\":\"").append(escape(v.blockName())).append('"');
            b.append(",\"d\":").append(round1(v.distance()));
            b.append(",\"rays\":").append(v.rayCount());
            b.append(",\"az\":").append(round1(v.centerAzimuthDeg()));
            b.append(",\"el\":").append(round1(v.centerElevationDeg()));
            b.append('}');
        }
        b.append("]}");
        return b.toString();
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }

    private static int intArg(@Nonnull Map<String, Object> args, @Nonnull String key, int fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try { return Integer.parseInt(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static Double doubleArgOrNull(@Nonnull Map<String, Object> args, @Nonnull String key) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { return null; }
        }
        return null;
    }

    private static double doubleArg(@Nonnull Map<String, Object> args, @Nonnull String key, double fallback) {
        Object v = args.get(key);
        if (v instanceof Number n) return n.doubleValue();
        if (v instanceof String s) {
            try { return Double.parseDouble(s.trim()); } catch (NumberFormatException ignored) { return fallback; }
        }
        return fallback;
    }

    private static int clampInt(int v, int lo, int hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    private static double clampDouble(double v, double lo, double hi) {
        return v < lo ? lo : (v > hi ? hi : v);
    }

    @Nonnull
    private static String error(@Nonnull String msg) {
        return "{\"ok\":false,\"error\":\"" + escape(msg) + "\"}";
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
