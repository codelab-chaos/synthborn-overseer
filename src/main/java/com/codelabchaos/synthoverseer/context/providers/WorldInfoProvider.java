package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Transform;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.WorldConfig;
import com.hypixel.hytale.server.core.universe.world.spawn.ISpawnProvider;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/** Compact static-ish world facts that should be available without a tool call. */
public final class WorldInfoProvider implements ContextProvider {

    public static final String NAME = "world-info";

    private static final Logger LOG = Logger.getLogger(WorldInfoProvider.class.getName());
    private static final UUID FALLBACK_UUID = new UUID(0L, 0L);

    @Override
    @Nonnull
    public String name() {
        return NAME;
    }

    @Override
    public boolean enabled(@Nonnull OverseerConfig config) {
        return config.isContextProviderEnabled(NAME, true);
    }

    @Override
    @Nullable
    public ContextSegment gather(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        World world = store.getExternalData().getWorld();
        WorldConfig config = world.getWorldConfig();
        if (config == null) return null;

        StringBuilder b = new StringBuilder(420);
        b.append("[world-info]\n");
        b.append("World: name=\"").append(safe(world.getName())).append('"');
        appendIfPresent(b, "display", config.getDisplayName());
        if (config.getUuid() != null) b.append(" uuid=").append(config.getUuid());
        b.append(" seed=").append(config.getSeed());

        String spawn = spawnSummary(world, config, playerUuid(playerEntity, store));
        if (spawn != null) b.append(". Spawn: ").append(spawn);

        b.append(". Settings: pvp=").append(config.isPvpEnabled());
        b.append(", game_mode=").append(config.getGameMode());
        b.append(", npc_spawning=").append(config.isSpawningNPC());
        b.append(", spawn_markers=").append(config.isSpawnMarkersEnabled());
        b.append(", weather=").append(config.getForcedWeather() == null ? "dynamic" : safe(config.getForcedWeather()));
        b.append('.');
        return new ContextSegment(NAME, b.toString());
    }

    @Nullable
    private static UUID playerUuid(@Nullable Ref<EntityStore> playerEntity, @Nonnull Store<EntityStore> store) {
        if (playerEntity == null) return null;
        try {
            PlayerRef player = store.getComponent(playerEntity, PlayerRef.getComponentType());
            return player == null ? null : player.getUuid();
        } catch (Throwable t) {
            return null;
        }
    }

    @Nullable
    private static String spawnSummary(@Nonnull World world, @Nonnull WorldConfig config, @Nullable UUID playerUuid) {
        try {
            ISpawnProvider provider = config.getSpawnProvider();
            if (provider == null) return null;
            Transform selected = provider.getSpawnPoint(world, playerUuid == null ? FALLBACK_UUID : playerUuid);
            Transform[] all = provider.getSpawnPoints();
            StringBuilder b = new StringBuilder(120);
            b.append("provider=").append(provider.getClass().getSimpleName());
            b.append(", selected=").append(position(selected));
            if (all != null && all.length > 0) {
                b.append(", configured_count=").append(all.length);
            }
            return b.toString();
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[world-info] spawn read failed", t);
            return null;
        }
    }

    @Nonnull
    private static String position(@Nullable Transform transform) {
        if (transform == null || transform.getPosition() == null) return "unavailable";
        Vector3d p = transform.getPosition();
        return "[" + fmt(p.x) + "," + fmt(p.y) + "," + fmt(p.z) + "]";
    }

    private static void appendIfPresent(@Nonnull StringBuilder b, @Nonnull String label, @Nullable String value) {
        if (value != null && !value.isBlank()) b.append(' ').append(label).append("=\"").append(safe(value)).append('"');
    }

    @Nonnull
    private static String fmt(double value) {
        if (Double.isNaN(value) || Double.isInfinite(value)) return "0";
        return String.format(java.util.Locale.ROOT, "%.1f", value);
    }

    @Nonnull
    private static String safe(@Nullable String value) {
        if (value == null) return "";
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
