package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.context.PromptTemplate;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.modules.entity.component.TransformComponent;
import com.hypixel.hytale.server.core.universe.PlayerRef;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import org.joml.Vector3d;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Ships-on context provider. Reads the player's username, current world name, position,
 * and inventory snapshot (held item, hotbar, armor, tools, utility, backpack). Renders
 * them through {@code resources/synthoverseer/prompts/player-info.json}.
 *
 * <p>Provider id: {@code player-info}. Default-enabled. Disable with
 * {@code overseer.context.player-info.enabled=false}.
 *
 * <h2>Why inventory in the always-on context</h2>
 *
 * "What do I have?" / "what can I craft?" / "do I have a pickaxe?" are the most common
 * player-assistant questions. Surfacing the inventory here means the LLM answers in one
 * round-trip instead of needing a tool call every time. Cost is ~200-400 bytes per prompt
 * — well under the value provided.
 *
 * <h2>Inventory data shape</h2>
 *
 * Each section is collapsed into a comma-separated, alphabetised, deduped+counted summary:
 * <pre>
 *   held: Tool_Hatchet_Crude
 *   hotbar: Tool_Hatchet_Crude, Tool_Pickaxe_Crude, Wood_Trunk_Oak×12, Ingredient_Fibre×4
 *   armor: (empty)
 *   tools: Tool_Hatchet_Crude
 *   utility: (empty)
 *   backpack: Rubble_Stone×24, Wood_Sticks×9
 * </pre>
 *
 * <h2>What's NOT surfaced (deferred)</h2>
 *
 * <ul>
 *   <li><b>Biome</b> — {@code WorldMapTracker.getCurrentBiomeName()} exists but the
 *       per-player accessor isn't in the public modder surface we've javap'd. Filed as
 *       a research follow-up.</li>
 *   <li><b>Vitals + buffs</b> — Hytale's stat system surfaces as wire-typed
 *       {@code EntityStatsUpdate} packets; the server-side reader component isn't in the
 *       extracted SDK reference. Filed as research follow-up.</li>
 * </ul>
 */
public final class PlayerInfoProvider implements ContextProvider {

    private static final Logger LOG = Logger.getLogger(PlayerInfoProvider.class.getName());

    public static final String NAME = "player-info";
    private static final String TEMPLATE_RESOURCE = "/synthoverseer/prompts/player-info.json";

    private static final String EMPTY_SECTION = "(empty)";
    private static final String UNAVAILABLE_SECTION = "(unavailable)";

    private final PromptTemplate template;

    public PlayerInfoProvider() {
        this.template = PromptTemplate.fromResource(TEMPLATE_RESOURCE);
    }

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
        // Player-specific provider: skip when there's no player (RCON, console, ambient).
        if (playerEntity == null) return null;
        PlayerRef playerRef = store.getComponent(playerEntity, PlayerRef.getComponentType());
        TransformComponent transform = store.getComponent(playerEntity, TransformComponent.getComponentType());
        if (playerRef == null || transform == null) {
            return null;
        }

        String worldName = store.getExternalData().getWorld().getName();
        Vector3d pos = transform.getPosition();

        Map<String, Object> values = new HashMap<>();
        values.put("name", playerRef.getUsername());
        values.put("world", worldName);
        values.put("x", String.format("%.1f", pos.x));
        values.put("y", String.format("%.1f", pos.y));
        values.put("z", String.format("%.1f", pos.z));

        // Inventory snapshot — one line per section. Each is best-effort: a missing
        // component or read throw shows up as "(unavailable)" so a single bad section
        // doesn't poison the rest of the player-info context.
        values.put("held", summariseHeld(playerEntity, store));
        values.put("hotbar", summariseSection(playerEntity, store, InventoryComponent.HOTBAR_SECTION_ID));
        values.put("armor", summariseSection(playerEntity, store, InventoryComponent.ARMOR_SECTION_ID));
        values.put("tools", summariseSection(playerEntity, store, InventoryComponent.TOOLS_SECTION_ID));
        values.put("utility", summariseSection(playerEntity, store, InventoryComponent.UTILITY_SECTION_ID));
        values.put("storage", summariseSection(playerEntity, store, InventoryComponent.STORAGE_SECTION_ID));
        values.put("backpack", summariseSection(playerEntity, store, InventoryComponent.BACKPACK_SECTION_ID));

        return new ContextSegment(NAME, template.render(values));
    }

    /**
     * Summarise the player's currently held item. Reads the hotbar component's active slot;
     * falls back to "(empty)" if nothing's selected or the slot is empty. "(unavailable)"
     * on any SDK throw.
     */
    @Nonnull
    private static String summariseHeld(@Nonnull Ref<EntityStore> playerEntity,
                                        @Nonnull Store<EntityStore> store) {
        try {
            ComponentType<EntityStore, ? extends InventoryComponent> hotbarType =
                    InventoryComponent.getComponentTypeById(InventoryComponent.HOTBAR_SECTION_ID);
            if (hotbarType == null) return UNAVAILABLE_SECTION;
            InventoryComponent hotbar = store.getComponent(playerEntity, hotbarType);
            if (hotbar == null) return EMPTY_SECTION;
            ItemContainer container = hotbar.getInventory();
            if (container == null) return EMPTY_SECTION;
            if (!(hotbar instanceof com.hypixel.hytale.server.core.inventory.ActiveSlotInventoryComponent active)) {
                return UNAVAILABLE_SECTION;
            }
            ItemStack stack = active.getActiveItem();
            return formatStack(stack);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[player-info] held-item read failed", t);
            return UNAVAILABLE_SECTION;
        }
    }

    /**
     * Format a section's contents as a comma-separated, sorted, deduped+counted list.
     * Empty/missing → "(empty)"; SDK throws → "(unavailable)".
     */
    @Nonnull
    private static String summariseSection(@Nonnull Ref<EntityStore> playerEntity,
                                           @Nonnull Store<EntityStore> store,
                                           int sectionId) {
        try {
            ComponentType<EntityStore, ? extends InventoryComponent> type =
                    InventoryComponent.getComponentTypeById(sectionId);
            if (type == null) return UNAVAILABLE_SECTION;
            InventoryComponent component = store.getComponent(playerEntity, type);
            if (component == null) return EMPTY_SECTION;
            ItemContainer container = component.getInventory();
            if (container == null) return EMPTY_SECTION;

            // Collect non-empty stacks into id → quantity. TreeMap so output is alphabetical
            // and stable across calls (LLM caches better, diffs are obvious).
            Map<String, Integer> counts = new TreeMap<>();
            List<String> errors = new ArrayList<>(0);
            short capacity = container.getCapacity();
            for (short slot = 0; slot < capacity; slot++) {
                try {
                    ItemStack stack = container.getItemStack(slot);
                    if (stack == null) continue;
                    String id = stack.getItemId();
                    if (id == null || id.isEmpty()) continue;
                    int qty = stack.getQuantity();
                    if (qty <= 0) continue;
                    counts.merge(id, qty, Integer::sum);
                } catch (Throwable t) {
                    errors.add("slot " + slot);
                }
            }
            if (!errors.isEmpty()) {
                LOG.fine("[player-info] section " + sectionId + " had slot read errors: " + errors);
            }
            if (counts.isEmpty()) return EMPTY_SECTION;
            return joinCounts(counts);
        } catch (Throwable t) {
            LOG.log(Level.FINE, "[player-info] section " + sectionId + " read failed", t);
            return UNAVAILABLE_SECTION;
        }
    }

    @Nonnull
    private static String formatStack(@Nullable ItemStack stack) {
        if (stack == null) return EMPTY_SECTION;
        String id = stack.getItemId();
        if (id == null || id.isEmpty()) return EMPTY_SECTION;
        int qty = stack.getQuantity();
        if (qty <= 0) return EMPTY_SECTION;
        return qty == 1 ? id : id + "×" + qty;
    }

    @Nonnull
    private static String joinCounts(@Nonnull Map<String, Integer> counts) {
        StringBuilder b = new StringBuilder(counts.size() * 24);
        boolean first = true;
        for (Map.Entry<String, Integer> e : counts.entrySet()) {
            if (!first) b.append(", ");
            first = false;
            if (e.getValue() == 1) {
                b.append(e.getKey());
            } else {
                b.append(e.getKey()).append('×').append(e.getValue());
            }
        }
        return b.toString();
    }
}
