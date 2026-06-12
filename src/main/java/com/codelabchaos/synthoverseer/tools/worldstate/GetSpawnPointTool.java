package com.codelabchaos.synthoverseer.tools.worldstate;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.WorldConfig;
import com.hypixel.hytale.server.core.universe.world.spawn.ISpawnProvider;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Read the active world's configured spawn point without teleporting the player. */
public final class GetSpawnPointTool implements Tool {

    public static final String NAME = "get_spawn_point";

    private static final Logger LOG = Logger.getLogger(GetSpawnPointTool.class.getName());
    private static final UUID FALLBACK_UUID = new UUID(0L, 0L);

    @Override
    @Nonnull
    public String name() {
        return NAME;
    }

    @Override
    @Nonnull
    public String description() {
        return "Return the active world's spawn position and configured spawn points. Use before building around spawn.";
    }

    @Override
    @Nonnull
    public String parameterSchemaJson() {
        return "{\"type\":\"object\",\"properties\":{}}";
    }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        CompletableFuture<String> result = new CompletableFuture<>();
        context.world().execute(() -> {
            try {
                result.complete(readSpawn(context));
            } catch (Throwable t) {
                result.completeExceptionally(t);
            }
        });
        try {
            return result.get(5, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[get_spawn_point] world-thread read failed", t);
            return "{\"ok\":false,\"error\":\"spawn read failed: " + escape(t.getClass().getSimpleName()) + "\"}";
        }
    }

    @Nonnull
    private static String readSpawn(@Nonnull ToolCallContext context) {
        WorldConfig config = context.world().getWorldConfig();
        if (config == null) return "{\"ok\":false,\"error\":\"world has no config\"}";
        ISpawnProvider provider = config.getSpawnProvider();
        if (provider == null) return "{\"ok\":false,\"error\":\"world has no spawn provider\"}";

        UUID uuid = FALLBACK_UUID;
        if (context.playerEntity() != null) {
            PlayerRef player = context.store().getComponent(context.playerEntity(), PlayerRef.getComponentType());
            if (player != null && player.getUuid() != null) uuid = player.getUuid();
        }

        Transform selected = provider.getSpawnPoint(context.world(), uuid);
        Transform[] all = provider.getSpawnPoints();
        StringBuilder b = new StringBuilder(256);
        b.append("{\"ok\":true");
        b.append(",\"provider\":\"").append(escape(provider.getClass().getSimpleName())).append('"');
        b.append(",\"selected\":").append(transformJson(selected));
        b.append(",\"spawn_points\":[");
        if (all != null) {
            for (int i = 0; i < all.length; i++) {
                if (i > 0) b.append(',');
                b.append(transformJson(all[i]));
            }
        }
        b.append("]}");
        return b.toString();
    }

    @Nonnull
    private static String transformJson(Transform transform) {
        if (transform == null || transform.getPosition() == null) return "null";
        Vector3d p = transform.getPosition();
        StringBuilder b = new StringBuilder(96);
        b.append("{\"position\":[").append(fmt(p.x)).append(',').append(fmt(p.y)).append(',').append(fmt(p.z)).append(']');
        if (transform.getRotation() != null) {
            b.append(",\"yaw\":").append(fmt(transform.getRotation().yaw()));
            b.append(",\"pitch\":").append(fmt(transform.getRotation().pitch()));
        }
        b.append('}');
        return b.toString();
    }

    @Nonnull
    private static String fmt(double v) {
        if (Double.isNaN(v) || Double.isInfinite(v)) return "0";
        return String.format(java.util.Locale.ROOT, "%.2f", v);
    }

    @Nonnull
    private static String escape(@Nonnull String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
