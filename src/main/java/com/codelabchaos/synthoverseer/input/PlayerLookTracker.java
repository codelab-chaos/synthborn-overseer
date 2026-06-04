package com.codelabchaos.synthoverseer.input;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.protocol.Packet;
import com.hypixel.hytale.protocol.packets.player.ClientMovement;
import com.hypixel.hytale.server.core.io.adapter.PacketAdapters;
import com.hypixel.hytale.server.core.io.adapter.PacketFilter;
import com.hypixel.hytale.server.core.io.adapter.PlayerPacketFilter;
import com.hypixel.hytale.server.core.universe.PlayerRef;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Caches the player's true client camera orientation from {@link ClientMovement#lookOrientation}.
 *
 * <p>{@code TransformComponent.getRotation()} tracks the entity/body rotation and, in practice,
 * keeps pitch at 0 while the player looks up/down. The client movement packet carries the
 * camera/head look separately as radians; Overseer gaze context should prefer this fresh value.
 */
public final class PlayerLookTracker {

    private static final long FRESH_MS = 2_000L;

    private final SynthOverseerPlugin plugin;
    private final Map<UUID, Look> latest = new ConcurrentHashMap<>();
    private PacketFilter inboundFilter;

    public PlayerLookTracker(@Nonnull SynthOverseerPlugin plugin) {
        this.plugin = plugin;
    }

    public void register() {
        if (inboundFilter != null) return;
        inboundFilter = PacketAdapters.registerInbound((PlayerPacketFilter) this::onInboundPacket);
        plugin.getLogger().at(Level.INFO).log("[player-look] tracking ClientMovement.lookOrientation");
    }

    public void shutdown() {
        PacketFilter filter = inboundFilter;
        inboundFilter = null;
        if (filter != null) {
            PacketAdapters.deregisterInbound(filter);
        }
        latest.clear();
    }

    @Nullable
    public Rotation3f latestFresh(@Nonnull PlayerRef playerRef) {
        UUID uuid = playerRef.getUuid();
        if (uuid == null) return null;
        Look look = latest.get(uuid);
        if (look == null || System.currentTimeMillis() - look.atMillis() > FRESH_MS) return null;
        return new Rotation3f((float) look.pitchDeg(), (float) look.yawDeg(), (float) look.rollDeg());
    }

    private boolean onInboundPacket(PlayerRef playerRef, Packet packet) {
        if (playerRef == null || !(packet instanceof ClientMovement movement)) {
            return false;
        }
        UUID uuid = playerRef.getUuid();
        Direction look = movement.lookOrientation;
        if (uuid == null || look == null) {
            return false;
        }

        latest.put(uuid, new Look(
                Math.toDegrees(look.yaw),
                Math.toDegrees(look.pitch),
                Math.toDegrees(look.roll),
                System.currentTimeMillis()));
        return false;
    }

    private record Look(double yawDeg, double pitchDeg, double rollDeg, long atMillis) {}
}
