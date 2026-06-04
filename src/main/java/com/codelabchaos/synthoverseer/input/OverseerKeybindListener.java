package com.codelabchaos.synthoverseer.input;

import com.codelabchaos.synthoverseer.SynthOverseerPlugin;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewDebugOverlay;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewGhostRenderer;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewStore;
import com.codelabchaos.synthoverseer.tools.place.ground.GazeRaycast;
import com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog;
import com.codelabchaos.synthoverseer.tools.surroundings.BlockNameRegistry;
import com.codelabchaos.synthoverseer.ui.OverseerPromptPage;
import com.hypixel.hytale.builtin.buildertools.BuilderToolsPlugin;
import com.hypixel.hytale.builtin.buildertools.PrototypePlayerBuilderToolSettings;
import com.hypixel.hytale.builtin.buildertools.tooloperations.ToolOperation;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.math.vector.Rotation3f;
import com.hypixel.hytale.protocol.InteractionType;
import com.hypixel.hytale.protocol.Packet;
import com.hypixel.hytale.protocol.ToClientPacket;
import com.hypixel.hytale.protocol.packets.interface_.EditorBlocksChange;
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
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.prefab.PrefabStore;
import com.hypixel.hytale.server.core.prefab.selection.standard.BlockSelection;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.Universe;
import com.hypixel.hytale.server.core.universe.world.World;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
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

    private static final String GHOST_TEST_PREFAB_ID =
            "Monuments/Encounter/City_Ruins/Lampposts/Farm/Encounter_City_Ruins_001";
    private static final int GHOST_TEST_HOTBAR_SLOT = 0;
    private static final int GHOST_TEST_MAX_DISTANCE = 96;

    /** 0-based hotbar slot index. Slot 8 = keyboard "9". */
    private static final int OVERSEER_HOTBAR_SLOT = 8;
    private static final long TOGGLE_COOLDOWN_MS = 500;
    private static final long DEBUG_LOG_COOLDOWN_MS = 250;

    private final SynthOverseerPlugin plugin;
    private final BlockNameRegistry blockNames = new BlockNameRegistry();
    private final Map<UUID, Long> lastToggleAt = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastDebugLogAt = new ConcurrentHashMap<>();
    private PacketFilter inboundFilter;

    public OverseerKeybindListener(@Nonnull SynthOverseerPlugin plugin) {
        this.plugin = plugin;
    }

    public void register() {
        if (inboundFilter != null) return;
        inboundFilter = PacketAdapters.registerInbound((PlayerPacketFilter) this::onInboundPacket);
        plugin.getLogger().at(Level.INFO).log("[overseer-keybind] hijacking hotbar slot 9 (UI) and slot 1 (prefab outline)");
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
        Action action = null;
        java.util.List<SyncInteractionChain> keep = new java.util.ArrayList<>();
        SyncInteractionChain[] updates = chains.updates;
        if (updates == null) {
            return false;
        }
        for (SyncInteractionChain chain : updates) {
            Action chainAction = actionFor(chain);
            if (trigger == null && chainAction != null) {
                trigger = chain;
                action = chainAction;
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
        Action selectedAction = action;
        world.execute(() -> {
            resyncHotbar(playerRef, selected);
            if (selectedAction == Action.TOGGLE_UI) {
                togglePromptPage(playerRef);
            } else if (selectedAction == Action.PREVIEW_GHOST) {
                previewGhostAtGaze(playerRef, world);
            }
        });

        if (!keep.isEmpty()) {
            chains.updates = keep.toArray(new SyncInteractionChain[0]);
            return false;
        }
        return true;
    }

    @Nullable
    private static Action actionFor(SyncInteractionChain chain) {
        if (chain == null
                || chain.interactionType != InteractionType.SwapFrom
                || !chain.initial
                || chain.data == null) {
            return null;
        }
        if (chain.data.targetSlot == OVERSEER_HOTBAR_SLOT) return Action.TOGGLE_UI;
        if (chain.data.targetSlot == GHOST_TEST_HOTBAR_SLOT) return Action.PREVIEW_GHOST;
        return null;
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

    private void previewGhostAtGaze(@Nonnull PlayerRef playerRef, @Nonnull World world) {
        try {
            UUID uuid = playerRef.getUuid();
            Ref<EntityStore> ref = playerRef.getReference();
            if (uuid == null || ref == null || !ref.isValid()) return;

            Store<EntityStore> store = ref.getStore();
            TransformComponent transform = store.getComponent(ref, TransformComponent.getComponentType());
            if (transform == null || transform.getPosition() == null || transform.getRotation() == null) {
                playerRef.sendMessage(Message.raw("[overseer] Can't place a ghost: no player transform.").color(Color.YELLOW));
                return;
            }

            Rotation3f rotation = plugin.playerLookTracker()
                    .snapshot(playerRef, transform.getRotation())
                    .rotation();
            Vector3d pos = transform.getPosition();
            Vector3d eye = new Vector3d(pos.x, pos.y + 1.6, pos.z);
            GazeRaycast.Hit hit = GazeRaycast.firstHit(world, eye, rotation, GHOST_TEST_MAX_DISTANCE, blockNames);
            if (hit == null) {
                playerRef.sendMessage(Message.raw("[overseer] No solid look target within "
                        + GHOST_TEST_MAX_DISTANCE + " blocks.").color(Color.YELLOW));
                return;
            }

            PrefabCatalog.Entry entry = plugin.prefabCatalog().get(GHOST_TEST_PREFAB_ID);
            if (entry == null || entry.footprint() == null) {
                playerRef.sendMessage(Message.raw("[overseer] Ghost test prefab missing from catalog.").color(Color.RED));
                return;
            }

            int originX = hit.x();
            int originY = clampY(hit.y() + 1);
            int originZ = hit.z();
            int[] min = entry.footprint().min();
            int[] max = entry.footprint().max();
            PrefabPreviewStore.Preview preview = new PrefabPreviewStore.Preview(
                    entry.id(),
                    originX, originY, originZ,
                    originX + min[0], clampY(originY + min[1]), originZ + min[2],
                    originX + max[0], clampY(originY + max[1]), originZ + max[2],
                    0,
                    System.currentTimeMillis());

            PrefabPreviewStore.Preview existing = plugin.prefabPreviewStore().remove(uuid);
            if (existing != null) {
                plugin.highlightRegistry().remove(uuid, existing.highlightId());
                plugin.prefabPreviewGhostRenderer().clear(uuid, world);
                PrefabPreviewDebugOverlay.clearFor(playerRef);
            }

            plugin.prefabPreviewStore().put(uuid, preview);
            PrefabPreviewDebugOverlay.sendPreview(playerRef, preview, true);
            EditorPreviewResult editorPreview = new EditorPreviewResult(true, "debug overlay only");
            PrefabPreviewGhostRenderer.Result ghost =
                    new PrefabPreviewGhostRenderer.Result(true, 0, 0, "debug-cylinder bbox preview");

            playerRef.sendMessage(Message.raw("[overseer] Outline preview set at look target ("
                    + originX + "," + originY + "," + originZ + ") for "
                    + shortPrefabName(entry.id()) + ". Use /os-prefab-place confirm, cancel, or nudge.")
                    .color(ghost.ok() ? Color.CYAN : Color.YELLOW));
            if (!editorPreview.ok()) {
                playerRef.sendMessage(Message.raw("[overseer] editor preview warning: "
                        + editorPreview.message() + "; using outline preview.").color(Color.YELLOW));
            }
            if (!ghost.ok()) {
                playerRef.sendMessage(Message.raw("[overseer] ghost warning: " + ghost.message()
                        + " failed=" + ghost.failed()).color(Color.YELLOW));
            }
            plugin.getLogger().at(Level.INFO).log("[overseer-keybind] slot1 outline prefab=" + entry.id()
                    + " origin=(" + originX + "," + originY + "," + originZ + ")"
                    + " bbox=(" + preview.minX() + "," + preview.minY() + "," + preview.minZ() + ")-("
                    + preview.maxX() + "," + preview.maxY() + "," + preview.maxZ() + ")"
                    + " editorPreview=" + editorPreview.ok()
                    + " editorMessage=\"" + editorPreview.message() + "\""
                    + " debugOverlay=true markers=" + ghost.placedOrRestored() + " failed=" + ghost.failed());
        } catch (Throwable t) {
            plugin.getLogger().at(Level.WARNING).withCause(t).log("[overseer-keybind] slot1 outline preview failed");
            playerRef.sendMessage(Message.raw("[overseer] Outline preview failed: " + safeMessage(t)).color(Color.RED));
        }
    }

    @Nonnull
    private EditorPreviewResult renderEditorSelectionPreview(@Nonnull PlayerRef playerRef,
                                                            @Nonnull String prefabId,
                                                            int originX,
                                                            int originY,
                                                            int originZ) {
        try {
            BlockSelection selection = resolvePrefabSelection(prefabId);
            if (selection == null) {
                return new EditorPreviewResult(false, "prefab selection unavailable");
            }
            BlockSelection previewSelection = selection.cloneSelection();
            previewSelection.setPosition(originX, originY, originZ);

            Ref<EntityStore> ref = playerRef.getReference();
            if (ref == null || !ref.isValid()) {
                return new EditorPreviewResult(false, "player ref unavailable");
            }
            Store<EntityStore> store = ref.getStore();
            Player player = store.getComponent(ref, Player.getComponentType());
            if (player == null) {
                return new EditorPreviewResult(false, "player component unavailable");
            }

            EditorBlocksChange packet = previewSelection.toPacketWithSelection();
            PrototypePlayerBuilderToolSettings settings =
                    ToolOperation.getOrCreatePrototypeSettings(playerRef.getUuid());
            settings.setInSelectionTransformationMode(true);
            settings.setBlockChangesForPlaySelectionToolPasteMode(packet.blocksChange == null
                    ? new com.hypixel.hytale.protocol.packets.interface_.BlockChange[0]
                    : packet.blocksChange);
            settings.setFluidChangesForPlaySelectionToolPasteMode(
                    new PrototypePlayerBuilderToolSettings.FluidChange[0]);
            settings.setEntityChangesForPlaySelectionToolPasteMode(
                    new PrototypePlayerBuilderToolSettings.EntityChange[0]);
            settings.setBlockChangeOffsetOrigin(new org.joml.Vector3i(originX, originY, originZ));

            BuilderToolsPlugin.BuilderState builderState =
                    BuilderToolsPlugin.get().getBuilderState(player, playerRef);
            builderState.setSelection(previewSelection);
            builderState.setSkipNextPreviewRebuild(false);
            builderState.sendSelectionToClient();

            if (packet instanceof ToClientPacket toClient) {
                playerRef.getPacketHandler().writeNoCache(toClient);
            }
            return new EditorPreviewResult(true, "builder selection state populated; blocks="
                    + (packet.blocksChange == null ? 0 : packet.blocksChange.length)
                    + " selectionBlocks=" + previewSelection.getBlockCount()
                    + " transformMode=" + settings.isInSelectionTransformationMode());
        } catch (Throwable t) {
            plugin.getLogger().at(Level.WARNING).withCause(t)
                    .log("[overseer-keybind] editor selection preview packet failed");
            return new EditorPreviewResult(false, safeMessage(t));
        }
    }

    @Nullable
    private static BlockSelection resolvePrefabSelection(@Nonnull String id) {
        String normal = id.replace('\\', '/');
        while (normal.startsWith("/")) normal = normal.substring(1);
        if (!normal.endsWith(".prefab.json")) normal = normal + ".prefab.json";

        PrefabStore store = PrefabStore.get();
        BlockSelection sel = tryPrefabLookup(store::getAssetPrefab, normal);
        if (sel != null) return sel;
        sel = tryPrefabLookup(store::getAssetPrefabFromAnyPack, normal);
        if (sel != null) return sel;
        return tryPrefabLookup(store::getServerPrefab, normal);
    }

    @Nullable
    private static BlockSelection tryPrefabLookup(@Nonnull java.util.function.Function<String, BlockSelection> lookup,
                                                 @Nonnull String id) {
        try {
            return lookup.apply(id);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static int clampY(int y) {
        return Math.max(0, Math.min(255, y));
    }

    @Nonnull
    private static String shortPrefabName(@Nonnull String id) {
        int slash = id.lastIndexOf('/');
        return slash >= 0 ? id.substring(slash + 1) : id;
    }

    @Nonnull
    private static String safeMessage(@Nonnull Throwable t) {
        String msg = t.getMessage();
        return msg == null || msg.isBlank() ? t.getClass().getSimpleName() : msg;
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

    private enum Action {
        TOGGLE_UI,
        PREVIEW_GHOST
    }

    private record EditorPreviewResult(boolean ok, @Nonnull String message) {}
}
