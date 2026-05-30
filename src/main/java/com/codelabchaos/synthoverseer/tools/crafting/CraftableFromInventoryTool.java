package com.codelabchaos.synthoverseer.tools.crafting;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.component.ComponentType;
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.component.Store;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;
import com.hypixel.hytale.server.core.inventory.InventoryComponent;
import com.hypixel.hytale.server.core.inventory.ItemStack;
import com.hypixel.hytale.server.core.inventory.MaterialQuantity;
import com.hypixel.hytale.server.core.inventory.container.ItemContainer;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * {@code craftable_from_inventory} — closes "what can I make right now?". Cross-references
 * the player's live inventory (hotbar + storage + utility + tools + backpack + armor) against
 * every {@link CraftingRecipe} in the asset map, returning recipes whose direct
 * {@link MaterialQuantity#getItemId() itemId} inputs are fully satisfied by what they carry.
 *
 * <p><b>v1 simplification:</b> only matches recipes whose inputs reference items by exact
 * {@code itemId}. Recipes that take resource-typed inputs (e.g. {@code resourceTypeId="Rubble"})
 * are skipped because resource-membership requires asset lookups we don't do here. Same caveat
 * as {@link CraftingHelpers#recipeConsumes}. Most early-game progression recipes (the
 * "what can I do with what I'm carrying?" sweet spot) are itemId-direct, so the gap is small.
 */
public final class CraftableFromInventoryTool implements Tool {

    public static final String NAME = "craftable_from_inventory";

    private static final Logger LOG = Logger.getLogger(CraftableFromInventoryTool.class.getName());

    private static final int MAX_HITS = 40;

    private static final int[] SECTIONS = {
            InventoryComponent.HOTBAR_SECTION_ID,
            InventoryComponent.STORAGE_SECTION_ID,
            InventoryComponent.UTILITY_SECTION_ID,
            InventoryComponent.TOOLS_SECTION_ID,
            InventoryComponent.BACKPACK_SECTION_ID,
            InventoryComponent.ARMOR_SECTION_ID,
    };

    private static final String DESCRIPTION =
            "List every recipe the player can craft right now using items in their inventory "
                    + "(hotbar + storage + utility + tools + backpack + armor combined). "
                    + "Returns the same recipe envelope as lookup_recipe / bench_recipes — full "
                    + "shape per hit. Skips recipes that take resource-typed inputs (e.g. "
                    + "'Rubble') because we only match exact item ids in v1. Pair with "
                    + "bench_recipes when the player asks 'what can I craft at this workbench?'";

    private static final String SCHEMA =
            "{\"type\":\"object\",\"properties\":{},\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        Ref<EntityStore> playerEntity = context.playerEntity();
        if (playerEntity == null) {
            return CraftingHelpers.error("no player in context (RCON/console invocation?)");
        }

        Map<String, CraftingRecipe> all = CraftingHelpers.allRecipes();
        if (all.isEmpty()) {
            return CraftingHelpers.error("no recipes visible — crafting registry empty or unavailable");
        }

        Map<String, Long> totals;
        try {
            CompletableFuture<Map<String, Long>> f = new CompletableFuture<>();
            context.world().execute(() -> {
                try {
                    f.complete(aggregateInventory(playerEntity, context.store()));
                } catch (Throwable t) {
                    f.completeExceptionally(t);
                }
            });
            totals = f.get(5, TimeUnit.SECONDS);
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[craftable_from_inventory] inventory read failed", t);
            return CraftingHelpers.error("inventory read failed: " + t.getClass().getSimpleName());
        }

        List<CraftingRecipe> hits = new ArrayList<>();
        int skippedResourceTyped = 0;
        for (CraftingRecipe r : all.values()) {
            if (r == null) continue;
            MaterialQuantity[] inputs = r.getInput();
            if (inputs == null || inputs.length == 0) continue;
            int status = canCraft(inputs, totals);
            if (status == CAN_CRAFT) {
                hits.add(r);
                if (hits.size() >= MAX_HITS) break;
            } else if (status == RESOURCE_TYPED) {
                skippedResourceTyped++;
            }
        }

        StringBuilder b = new StringBuilder(256 + hits.size() * 128);
        b.append("{\"ok\":true");
        b.append(",\"matched\":").append(hits.size());
        b.append(",\"total_recipes\":").append(all.size());
        b.append(",\"skipped_resource_typed\":").append(skippedResourceTyped);
        b.append(",\"inventory_summary\":").append(renderInventorySummary(totals));
        b.append(",\"recipes\":[");
        for (int i = 0; i < hits.size(); i++) {
            if (i > 0) b.append(',');
            b.append(CraftingHelpers.renderRecipe(hits.get(i)));
        }
        b.append("]}");
        return b.toString();
    }

    private static final int CAN_CRAFT = 1;
    private static final int CANNOT_CRAFT = 0;
    private static final int RESOURCE_TYPED = -1;

    private static int canCraft(@Nonnull MaterialQuantity[] inputs, @Nonnull Map<String, Long> totals) {
        Map<String, Long> needed = new HashMap<>();
        for (MaterialQuantity m : inputs) {
            if (m == null) continue;
            String id = m.getItemId();
            if (id == null || id.isEmpty()) {
                // Resource-typed input — v1 skip
                String rt = m.getResourceTypeId();
                if (rt != null && !rt.isEmpty()) return RESOURCE_TYPED;
                continue;
            }
            needed.merge(id, (long) m.getQuantity(), Long::sum);
        }
        if (needed.isEmpty()) return CANNOT_CRAFT;
        for (Map.Entry<String, Long> e : needed.entrySet()) {
            Long have = totals.get(e.getKey());
            if (have == null || have < e.getValue()) return CANNOT_CRAFT;
        }
        return CAN_CRAFT;
    }

    @Nonnull
    private static Map<String, Long> aggregateInventory(@Nonnull Ref<EntityStore> playerEntity,
                                                        @Nonnull Store<EntityStore> store) {
        Map<String, Long> totals = new HashMap<>();
        for (int sectionId : SECTIONS) {
            try {
                ComponentType<EntityStore, ? extends InventoryComponent> type =
                        InventoryComponent.getComponentTypeById(sectionId);
                if (type == null) continue;
                InventoryComponent component = store.getComponent(playerEntity, type);
                if (component == null) continue;
                ItemContainer container = component.getInventory();
                if (container == null) continue;
                short capacity = container.getCapacity();
                for (short slot = 0; slot < capacity; slot++) {
                    try {
                        ItemStack stack = container.getItemStack(slot);
                        if (stack == null) continue;
                        String id = stack.getItemId();
                        if (id == null || id.isEmpty()) continue;
                        int q = stack.getQuantity();
                        if (q <= 0) continue;
                        totals.merge(id, (long) q, Long::sum);
                    } catch (Throwable t) {
                        // skip individual slot errors
                    }
                }
            } catch (Throwable t) {
                LOG.log(Level.FINE, "[craftable_from_inventory] section " + sectionId + " read failed", t);
            }
        }
        return totals;
    }

    @Nonnull
    private static String renderInventorySummary(@Nonnull Map<String, Long> totals) {
        if (totals.isEmpty()) return "{\"distinct\":0,\"total\":0,\"top\":[]}";
        long total = 0;
        for (Long v : totals.values()) total += v;
        // Sort by quantity desc, take top 10 for the summary so prompt stays bounded.
        List<Map.Entry<String, Long>> entries = new ArrayList<>(totals.entrySet());
        entries.sort((a, c) -> Long.compare(c.getValue(), a.getValue()));
        int topN = Math.min(10, entries.size());
        StringBuilder b = new StringBuilder(64);
        b.append("{\"distinct\":").append(totals.size());
        b.append(",\"total\":").append(total);
        b.append(",\"top\":[");
        for (int i = 0; i < topN; i++) {
            if (i > 0) b.append(',');
            Map.Entry<String, Long> e = entries.get(i);
            b.append("{\"item_id\":\"").append(CraftingHelpers.escape(e.getKey()))
                    .append("\",\"quantity\":").append(e.getValue()).append('}');
        }
        b.append("]}");
        return b.toString();
    }
}
