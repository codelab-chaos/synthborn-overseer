package com.codelabchaos.synthoverseer.input;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.ui.OverseerPromptPage;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.Packet;
import com.hypixel.hytale.protocol.packets.interaction.CancelInteractionChain;
import com.hypixel.hytale.protocol.packets.interaction.SyncInteractionChain;
import com.hypixel.hytale.protocol.packets.interaction.SyncInteractionChains;
import com.hypixel.hytale.protocol.packets.inventory.SetActiveSlot;
import com.hypixel.hytale.server.core.Message;
import com.hypixel.hytale.server.core.entity.entities.Player;
import com.hypixel.hytale.server.core.entity.entities.player.pages.CustomUIPage;
import com.hypixel.hytale.server.core.entity.entities.player.pages.PageManager;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.io.adapter.PacketAdapters;
import com.hypixel.hytale.server.core.io.adapter.PacketFilter;
import com.hypixel.hytale.server.core.io.adapter.PlayerPacketFilter;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.awt.Color;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;

/**
 * Opens/closes the Overseer prompt drawer when the player presses hotbar slot 9.
 *
 * <p>Hytale servers do not receive raw keyboard input. The client maps keys to interaction
 * actions and sends {@link SyncInteractionChains}; this listener hijacks the proven-visible
 * {@code SwapFrom targetSlot=8} chain, cancels it, and restores the player's prior hotbar slot.
 */
public final class OverseerKeybindListener {

    /** 0-based hotbar slot index. Slot 8 = keyboard "9". */
    private static final int OVERSEER_HOTBAR_SLOT = 8;
    private static final long TOGGLE_COOLDOWN_MS = 500;
    private static final long DEBUG_LOG_COOLDOWN_MS = 250;

    private final SynthOverseerPlugin plugin;
    private final Map<UUID, Long> lastToggleAt = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDebugLogAt = new ConcurrentHashMap<>();
    private PacketFilter inboundFilter;

    public OverseerKeybindListener(@Nonnull SynthOverseerPlugin plugin) {
        this.plugin = plugin;
    }

    public void register() {
        if (inboundFilter != null) return;
        inboundFilter = PacketAdapters.registerInbound((PlayerPacketFilter) this::onInboundPacket);
        plugin.getLogger().at(Level.INFO).log("[overseer-keybind] hijacking hotbar slot 9 (SwapFrom targetSlot=8)");
    }

    public void shutdown() {
        PacketFilter filter = inboundFilter;
        inboundFilter = null;
        if (filter != null) {
            PacketAdapters.deregisterInbound(filter);
        }
        lastToggleAt.clear();
    }

    private boolean onInboundPacket(PlayerRef playerRef, Packet packet) {
        if (playerRef == null || !(packet instanceof SyncInteractionChains chains)) {
            return false;
        }
        logChains(playerRef, chains);

        SyncInteractionChain trigger = null;
        java.util.List<SyncInteractionChain> keep = new java.util.ArrayList<>();
        SyncInteractionChain[] updates = chains.updates;
        if (updates == null) {
            return false;
        }
        for (SyncInteractionChain chain : updates) {
            if (trigger == null && isOverseerHotbarTrigger(chain)) {
                trigger = chain;
            } else {
                keep.add(chain);
            }
        }
        if (trigger == null) return false;

        UUID uuid = playerRef.getUuid();
        if (uuid == null || !passesCooldown(uuid)) {
            return false;
        }

        World world = Universe.get().getWorld(playerRef.getWorldUuid());
        if (world == null) {
            return false;
        }
        SyncInteractionChain selected = trigger;
        world.execute(() -> {
            resyncHotbar(playerRef, selected);
            togglePromptPage(playerRef);
        });

        if (!keep.isEmpty()) {
            chains.updates = keep.toArray(new SyncInteractionChain[0]);
            return false;
        }
        return true;
    }

    private static boolean isOverseerHotbarTrigger(SyncInteractionChain chain) {
        return chain != null
                && chain.interactionType == InteractionType.SwapFrom
                && chain.initial
                && chain.data != null
                && chain.data.targetSlot == OVERSEER_HOTBAR_SLOT;
    }

    private boolean passesCooldown(@Nonnull UUID uuid) {
        long now = System.currentTimeMillis();
        Long previous = lastToggleAt.put(uuid, now);
        return previous == null || now - previous >= TOGGLE_COOLDOWN_MS;
    }

    private void resyncHotbar(@Nonnull PlayerRef playerRef, @Nonnull SyncInteractionChain trigger) {
        try {
            Ref<EntityStore> ref = playerRef.getReference();
            if (ref == null || !ref.isValid()) return;
            Store<EntityStore> store = ref.getStore();
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null || player.getInventory() == null) return;

            playerRef.getPacketHandler().writeNoCache(
                    new CancelInteractionChain(trigger.chainId, trigger.forkedId));
            player.getInventory().setActiveHotbarSlot(ref, (byte) trigger.activeHotbarSlot, store);
            playerRef.getPacketHandler().writeNoCache(
                    new SetActiveSlot(InventoryComponent.HOTBAR_SECTION_ID, trigger.activeHotbarSlot));
        } catch (Throwable t) {
            plugin.getLogger().at(Level.WARNING).withCause(t).log("[overseer-keybind] hotbar resync failed");
        }
    }

    private void togglePromptPage(@Nonnull PlayerRef playerRef) {
        try {
            Ref<EntityStore> ref = playerRef.getReference();
            if (ref == null || !ref.isValid()) return;

            Store<EntityStore> store = ref.getStore();
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null || player.getPageManager() == null) {
                playerRef.sendMessage(Message.raw("[overseer] UI unavailable for this player.").color(Color.YELLOW));
                return;
            }

            PageManager pages = player.getPageManager();
            CustomUIPage current = pages.getCustomPage();
            if (current instanceof OverseerPromptPage overseerPage) {
                overseerPage.closeFromKeybind();
                return;
            }

            pages.openCustomPage(ref, store, new OverseerPromptPage(playerRef, plugin));
        } catch (Throwable t) {
            plugin.getLogger().at(Level.WARNING).withCause(t).log("[overseer-keybind] toggle failed");
        }
    }

    private void logChains(@Nonnull PlayerRef playerRef, @Nonnull SyncInteractionChains chains) {
        UUID uuid = playerRef.getUuid();
        if (uuid == null) return;

        long now = System.currentTimeMillis();
        Long previous = lastDebugLogAt.put(uuid, now);
        if (previous != null && now - previous < DEBUG_LOG_COOLDOWN_MS) {
            return;
        }

        SyncInteractionChain[] updates = chains.updates;
        if (updates == null || updates.length == 0) return;

        StringBuilder b = new StringBuilder(160);
        b.append("[overseer-keybind] inbound interactions player=")
                .append(playerRef.getUsername())
                .append(" chains=");
        for (int i = 0; i < updates.length; i++) {
            SyncInteractionChain chain = updates[i];
            if (i > 0) b.append(';');
            if (chain == null) {
                b.append("<null>");
                continue;
            }
            b.append(chain.interactionType)
                    .append("(initial=").append(chain.initial)
                    .append(",active=").append(chain.activeHotbarSlot);
            if (chain.data != null) {
                b.append(",target=").append(chain.data.targetSlot)
                        .append(",entity=").append(chain.data.entityId);
            }
            b.append(')');
        }
        plugin.getLogger().at(Level.INFO).log(b.toString());
    }
}
