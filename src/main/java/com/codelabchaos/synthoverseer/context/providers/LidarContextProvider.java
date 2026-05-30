package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.lidar.SphereLidar;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Standing context provider that runs a very-sparse full-sphere lidar from the player's
 * eye every prompt and surfaces it as a compact context segment. Lets the LLM answer
 * "what's around me?" / "what's to the north?" / "is there open sky above me?" without
 * needing a tool call.
 *
 * <h2>Why so sparse</h2>
 *
 * The full {@code lidar_sphere} tool can produce 25-120 KB per call. That's too much for
 * the standing context (would dominate every prompt). At 45° resolution we get ~34 rays
 * total — 8 azimuth steps × ~4 elevation bands + 2 poles — which yields ~25 deduped
 * voxels and ~2 KB of payload. The signal is coarse (compass + a few elevation bands)
 * but constantly present.
 *
 * <h2>Config</h2>
 *
 * <ul>
 *   <li>{@code overseer.context.lidar.enabled} — default-on, set to false to suppress</li>
 *   <li>{@code overseer.context.lidar.angular_resolution} — degrees between rays
 *       (default 45). Smaller = denser = more bytes per turn. Don't go below 20° or the
 *       per-turn cost gets meaningful.</li>
 *   <li>{@code overseer.context.lidar.radius} — ray length cap (default 128)</li>
 * </ul>
 */
public final class LidarContextProvider implements ContextProvider {

    private static final Logger LOG = Logger.getLogger(LidarContextProvider.class.getName());

    public static final String NAME = "lidar";

    /** 45° = ~34 rays / ~25 voxels / ~2 KB per turn. Sparse but constant compass awareness. */
    private static final double DEFAULT_ANGULAR_RESOLUTION = 45.0;
    private static final int DEFAULT_RADIUS = 128;
    private static final double EYE_HEIGHT = 1.6;

    /** Block-id → name resolver. Same instance reused across calls (cache hits warm fast). */
    private final BlockNameRegistry names = new BlockNameRegistry();

    @Override @Nonnull public String name() { return NAME; }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        if (playerEntity == null) return null;
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (playerRef == null || transform == null) return null;

        // Values are compile-time constants for now — tweaks require a code redeploy.
        // OverseerConfig doesn't expose a generic typed reader yet; adding one is a
        // follow-up. For a sparse always-on signal that's tuned once, constants are fine.
        double angularRes = DEFAULT_ANGULAR_RESOLUTION;
        int radius = DEFAULT_RADIUS;

        World world = store.getExternalData().getWorld();
        Vector3d pos = transform.getPosition();
        Vector3d eye = new Vector3d(pos.x, pos.y + EYE_HEIGHT, pos.z);

        SphereLidar.Scan scan;
        try {
            scan = SphereLidar.scan(world, eye, radius, angularRes, names);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[lidar-context] scan failed — skipping segment this turn", t);
            return null;
        }

        return new ContextSegment(NAME, renderSegment(scan));
    }

    @Nonnull
    private static String renderSegment(@Nonnull SphereLidar.Scan scan) {
        StringBuilder b = new StringBuilder(512 + scan.voxels().size() * 80);
        b.append("[lidar]\n");
        b.append("Sparse full-sphere lidar from your eye (").append(scan.angularResolutionDeg())
                .append("° resolution, radius ").append(scan.radius()).append(", ")
                .append(scan.raysFired()).append(" rays, ").append(scan.raysHit()).append(" hit, ")
                .append(scan.missCount()).append(" no-target).\n");

        b.append("Visible blocks (unique voxels): ");
        int i = 0;
        for (Map.Entry<String, Integer> e : scan.histogram().entrySet()) {
            if (i > 0) b.append(", ");
            b.append(e.getKey()).append("×").append(e.getValue());
            i++;
        }
        b.append('\n');

        b.append("Hits (az=azimuth 0°=N CW, el=elevation +90°=up, d=distance, rays=angular size):\n");
        for (SphereLidar.Voxel v : scan.voxels()) {
            b.append("  az=").append(formatDeg(v.centerAzimuthDeg()))
                    .append(" el=").append(formatDeg(v.centerElevationDeg()))
                    .append(" d=").append(round1(v.distance()))
                    .append(" rays=").append(v.rayCount())
                    .append(" b=").append(v.blockName())
                    .append(" at (").append(v.x()).append(",").append(v.y()).append(",").append(v.z())
                    .append(")\n");
        }
        return b.toString();
    }

    @Nonnull
    private static String formatDeg(double deg) {
        return String.format(java.util.Locale.ROOT, "%.0f°", deg);
    }

    private static double round1(double v) {
        return Math.round(v * 10.0) / 10.0;
    }
}
