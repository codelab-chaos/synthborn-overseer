package com.codelabchaos.synthoverseer.tools.overseer;

import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.RemoveReason;
import com.hypixel.hytale.math.util.ChunkUtil;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle;
import com.hypixel.hytale.server.core.entity.Entity;
import com.hypixel.hytale.server.core.entity.EntityUtils;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import com.hypixel.hytale.server.core.universe.world.npc.INonPlayerCharacter;
import com.hypixel.hytale.server.npc.NPCPlugin;
import it.unimi.dsi.fastutil.Pair;
import org.joml.Vector3d;
import org.joml.Vector3f;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Per-player "Overseer body" state. The avatar is conceptual first: a stable scan position.
 * When the stock Fox NPC role exists and the chunk is loaded, we also spawn/move a fox to make
 * the Overseer visible as a creature.
 */
public final class OverseerAvatarState {

    private static final Logger LOG = Logger.getLogger(OverseerAvatarState.class.getName());

    public static final String FOX_ROLE = "Fox";
    private static final boolean BEACON_ENABLED = false;
    private static final String BEAM_PARTICLE = "Blue_Beam";
    private static final String BASE_PARTICLE = "Fire_ChargeOrange";
    private static final Color ORANGE = new Color((byte) 127, (byte) 64, (byte) 0);
    private static final long BEACON_PERIOD_MS = 700L;

    private final Map<UUID, Entry> byPlayer = new ConcurrentHashMap<>();

    @Nullable
    public Entry get(@Nullable UUID playerUuid) {
        return playerUuid == null ? null : byPlayer.get(playerUuid);
    }

    @Nullable
    public Entry get(@Nonnull ToolCallContext context) {
        return get(playerUuid(context));
    }

    /** Must be called on the world thread. */
    @Nonnull
    public Entry updateOnWorldThread(@Nonnull ToolCallContext context,
                                     @Nonnull UUID playerUuid,
                                     @Nonnull Vector3d position,
                                     @Nonnull String source) {
        Entry old = byPlayer.get(playerUuid);
        ScheduledFuture<?> oldBeacon = old == null ? null : old.beaconTask();
        boolean visible = old != null && old.visible();
        Ref<EntityStore> foxRef = visible
                ? moveOrSpawnFox(context, old == null ? null : old.foxRef(), position)
                : removeFox(context, old == null ? null : old.foxRef());
        Entry entry = new Entry(playerUuid, new Vector3d(position), source, Instant.now(), visible, foxRef);
        byPlayer.put(playerUuid, entry);
        if (visible) {
            restartBeacon(context, playerUuid, position, oldBeacon);
        } else if (oldBeacon != null) {
            oldBeacon.cancel(false);
        }
        return entry;
    }

    /** Must be called on the world thread. */
    @Nonnull
    public Entry setVisibleOnWorldThread(@Nonnull ToolCallContext context,
                                         @Nonnull UUID playerUuid,
                                         boolean visible) {
        Entry old = byPlayer.get(playerUuid);
        Vector3d position = old == null ? playerPosition(context) : new Vector3d(old.position());
        if (position == null) position = new Vector3d(0, 0, 0);

        ScheduledFuture<?> oldBeacon = old == null ? null : old.beaconTask();
        Ref<EntityStore> foxRef;
        if (visible) {
            foxRef = moveOrSpawnFox(context, old == null ? null : old.foxRef(), position);
            Entry entry = new Entry(playerUuid, new Vector3d(position), "set_overseer_visibility",
                    Instant.now(), true, foxRef);
            byPlayer.put(playerUuid, entry);
            restartBeacon(context, playerUuid, position, oldBeacon);
            return byPlayer.get(playerUuid);
        }

        if (oldBeacon != null) oldBeacon.cancel(false);
        foxRef = removeFox(context, old == null ? null : old.foxRef());
        Entry entry = new Entry(playerUuid, new Vector3d(position), "set_overseer_visibility",
                Instant.now(), false, foxRef);
        byPlayer.put(playerUuid, entry);
        return entry;
    }

    @Nullable
    public static UUID playerUuid(@Nonnull ToolCallContext context) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null || !playerEntity.isValid()) return null;
        try {
            PlayerRef player = context.store().getComponent(playerEntity, PlayerRef.getComponentType());
            return player == null ? null : player.getUuid();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    public static Vector3d playerPosition(@Nonnull ToolCallContext context) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null || !playerEntity.isValid()) return null;
        try {
            TransformComponent t = context.store().getComponent(playerEntity, TransformComponent.getComponentType());
            return t == null ? null : new Vector3d(t.getPosition());
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void restartBeacon(@Nonnull ToolCallContext context,
                               @Nonnull UUID playerUuid,
                               @Nonnull Vector3d position,
                               @Nullable ScheduledFuture<?> oldBeacon) {
        if (oldBeacon != null) {
            oldBeacon.cancel(false);
        }
        if (!BEACON_ENABLED) return;

        Ref<EntityStore> audience = context.playerEntity();
        if (audience == null) return;
        Vector3d anchor = new Vector3d(position);
        Runnable pulse = () -> context.world().execute(() -> emitBeacon(context, audience, anchor));
        try {
            ScheduledFuture<?> handle = context.plugin().executor()
                    .scheduleAtFixedRate(pulse, 0, BEACON_PERIOD_MS, TimeUnit.MILLISECONDS);
            byPlayer.computeIfPresent(playerUuid, (id, e) -> e.withBeaconTask(handle));
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer_avatar] beacon schedule failed", t);
        }
    }

    private static void emitBeacon(@Nonnull ToolCallContext context,
                                   @Nonnull Ref<EntityStore> audience,
                                   @Nonnull Vector3d p) {
        try {
            spawn(context, audience, BEAM_PARTICLE, ORANGE, 4.0f, p.x + 0.5, p.y + 3.0, p.z + 0.5);
            spawn(context, audience, BEAM_PARTICLE, ORANGE, 4.0f, p.x + 0.5, p.y + 7.0, p.z + 0.5);
            spawn(context, audience, BASE_PARTICLE, ORANGE, 2.0f, p.x + 0.5, p.y + 1.0, p.z + 0.5);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer_avatar] beacon emit failed", t);
        }
    }

    private static void spawn(@Nonnull ToolCallContext context,
                              @Nonnull Ref<EntityStore> audience,
                              @Nonnull String particleId,
                              @Nonnull Color color,
                              float scale,
                              double x, double y, double z) {
        WorldParticle particle = new WorldParticle(
                particleId, color, scale, new Vector3f(0, 0, 0), new Direction(0f, 0f, 0f));
        ParticleUtil.spawnParticleEffect(particle, new Vector3d(x, y, z),
                java.util.List.of(audience), context.store());
    }

    @Nullable
    private static Ref<EntityStore> moveOrSpawnFox(@Nonnull ToolCallContext context,
                                                   @Nullable Ref<EntityStore> existing,
                                                   @Nonnull Vector3d position) {
        try {
            if (existing != null && existing.isValid()) {
                Entity entity = EntityUtils.getEntity(existing, context.store());
                if (entity != null) {
                    entity.moveTo(existing, position.x, position.y, position.z, context.store());
                    return existing;
                }
            }
            if (context.world().getChunkIfLoaded(ChunkUtil.indexChunkFromBlock(position.x, position.z)) == null) {
                return null;
            }
            if (!NPCPlugin.get().hasRoleName(FOX_ROLE)) return null;
            Pair<Ref<EntityStore>, INonPlayerCharacter> spawned =
                    NPCPlugin.get().spawnNPC(context.store(), FOX_ROLE, null, position, new Rotation3f(0f, 0f, 0f));
            return spawned == null ? null : spawned.first();
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer_avatar] fox move/spawn failed", t);
            return null;
        }
    }

    @Nullable
    private static Ref<EntityStore> removeFox(@Nonnull ToolCallContext context,
                                              @Nullable Ref<EntityStore> existing) {
        if (existing == null) return null;
        try {
            if (existing.isValid()) {
                context.store().removeEntity(existing, RemoveReason.REMOVE);
            }
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[overseer_avatar] fox remove failed", t);
        }
        return null;
    }

    public record Entry(@Nonnull UUID playerUuid,
                        @Nonnull Vector3d position,
                        @Nonnull String source,
                        @Nonnull Instant updatedAt,
                        boolean visible,
                        @Nullable Ref<EntityStore> foxRef,
                        @Nullable ScheduledFuture<?> beaconTask) {
        public Entry(@Nonnull UUID playerUuid,
                     @Nonnull Vector3d position,
                     @Nonnull String source,
                     @Nonnull Instant updatedAt,
                     boolean visible,
                     @Nullable Ref<EntityStore> foxRef) {
            this(playerUuid, position, source, updatedAt, visible, foxRef, null);
        }

        @Nonnull
        Entry withBeaconTask(@Nonnull ScheduledFuture<?> task) {
            return new Entry(playerUuid, position, source, updatedAt, visible, foxRef, task);
        }
    }
}
