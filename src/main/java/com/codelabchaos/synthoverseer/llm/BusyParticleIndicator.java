package com.codelabchaos.synthoverseer.llm;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.input.PlayerLookTracker;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;
import org.joml.Vector3f;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Player-local animated ellipsis while the async LLM pipeline is busy.
 *
 * <p>This intentionally does not use {@link SynthOverseerPlugin#executor()}: the pipeline's
 * HTTP call occupies that single thread, so a scheduled pulse there would not tick until the
 * model returned. Instead a tiny daemon sleeper enqueues world-thread particle spawns.
 */
final class BusyParticleIndicator implements AutoCloseable {

    private static final Logger LOG = Logger.getLogger(BusyParticleIndicator.class.getName());

    private static final boolean ENABLED = false;
    private static final long PULSE_INTERVAL_MS = 360L;
    private static final String PARTICLE_ID = "Dust_Sparkles_Fine";
    private static final float ACTIVE_PARTICLE_SCALE = 0.45f;
    private static final float IDLE_PARTICLE_SCALE = 0.22f;
    private static final double FORWARD_BLOCKS = 14.0;
    private static final double LEFT_BLOCKS = 8.0;
    private static final double DOT_SPACING_BLOCKS = 1.35;
    private static final double HEIGHT_OFFSET = 2.2;

    private static final Color[] COLORS = new Color[] {
            new Color((byte) 0, (byte) 64, (byte) 127),   // blue
            new Color((byte) 127, (byte) 64, (byte) 0),   // orange
            new Color((byte) 0, (byte) 127, (byte) 0),    // green
    };

    private final SynthOverseerPlugin plugin;
    private final Ref<EntityStore> playerEntity;
    private final Store<EntityStore> store;
    private final World world;
    private final long callId;
    private final AtomicBoolean running = new AtomicBoolean(true);
    private final Thread thread;

    private BusyParticleIndicator(@Nonnull SynthOverseerPlugin plugin,
                                  @Nonnull Ref<EntityStore> playerEntity,
                                  @Nonnull Store<EntityStore> store,
                                  @Nonnull World world,
                                  long callId) {
        this.plugin = plugin;
        this.playerEntity = playerEntity;
        this.store = store;
        this.world = world;
        this.callId = callId;
        this.thread = new Thread(this::run, "Overseer-Busy-Indicator-" + callId);
        this.thread.setDaemon(true);
    }

    @Nullable
    static BusyParticleIndicator start(@Nonnull SynthOverseerPlugin plugin,
                                       @Nullable Ref<EntityStore> playerEntity,
                                       @Nonnull Store<EntityStore> store,
                                       @Nonnull World world,
                                       long callId) {
        if (!ENABLED) return null;
        if (playerEntity == null || !playerEntity.isValid()) return null;
        BusyParticleIndicator indicator = new BusyParticleIndicator(plugin, playerEntity, store, world, callId);
        indicator.thread.start();
        return indicator;
    }

    private void run() {
        int step = 0;
        while (running.get() && !Thread.currentThread().isInterrupted()) {
            final int phase = step % COLORS.length;
            try {
                world.execute(() -> spawnEllipsis(phase));
                Thread.sleep(PULSE_INTERVAL_MS);
                step++;
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[busy-indicator #" + callId + "] pulse failed", t);
            }
        }
    }

    private void spawnEllipsis(int phase) {
        if (!running.get() || !playerEntity.isValid()) return;

        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (transform == null || transform.getPosition() == null || transform.getRotation() == null) return;

        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        Rotation3f rotation = transform.getRotation();
        if (playerRef != null) {
            PlayerLookTracker.Snapshot snapshot = plugin.playerLookTracker().snapshot(playerRef, rotation);
            if (snapshot != null) rotation = snapshot.rotation();
        }

        double yawRad = Math.toRadians(rotation.yaw());
        double forwardX = -Math.sin(yawRad);
        double forwardZ = -Math.cos(yawRad);
        double rightX = Math.cos(yawRad);
        double rightZ = -Math.sin(yawRad);
        double leftX = -rightX;
        double leftZ = -rightZ;

        Vector3d pos = transform.getPosition();
        for (int dot = 0; dot < COLORS.length; dot++) {
            double x = pos.x + forwardX * FORWARD_BLOCKS + leftX * LEFT_BLOCKS + rightX * DOT_SPACING_BLOCKS * dot;
            double y = pos.y + HEIGHT_OFFSET;
            double z = pos.z + forwardZ * FORWARD_BLOCKS + leftZ * LEFT_BLOCKS + rightZ * DOT_SPACING_BLOCKS * dot;

            WorldParticle particle = new WorldParticle(
                    PARTICLE_ID,
                    COLORS[dot],
                    dot == phase ? ACTIVE_PARTICLE_SCALE : IDLE_PARTICLE_SCALE,
                    new Vector3f(0, 0, 0),
                    new Direction(0f, 0f, 0f));
            ParticleUtil.spawnParticleEffect(particle,
                    new Vector3d(x, y, z),
                    List.of(playerEntity),
                    store);
        }
    }

    @Override
    public void close() {
        if (running.compareAndSet(true, false)) {
            thread.interrupt();
        }
    }
}
