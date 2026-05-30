package com.codelabchaos.synthoverseer.tools.crafting;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code lookup_recipe} — find all recipes producing a given item id, or recipes consuming it.
 *
 * <p>Closes the "how do I make Wood_Softwood_Planks?" and "what is Wood_Trunk_Oak used for?"
 * scenarios. Reads from {@link CraftingRecipe#getAssetMap()} — the engine's runtime recipe
 * registry, so anything the player can actually craft is visible.
 */
public final class LookupRecipeTool implements Tool {

    public static final String NAME = "lookup_recipe";

    private static final int MAX_HITS = 25;

    private static final String DESCRIPTION =
            "Look up recipes by output (what produces this item?) or by input (what uses this "
                    + "item?). Returns the full recipe shape per hit: inputs, outputs, bench "
                    + "requirements (which workbench / category / tier), time, and knowledge "
                    + "gate. Pair with the player's inventory (from the [player-info] context) "
                    + "to answer 'how do I make X?' / 'what is X for?' without further tool "
                    + "calls. Item ids are Hytale snake_case (e.g. 'Wood_Softwood_Planks', "
                    + "'Tool_Pickaxe_Crude', 'Ingredient_Fibre').";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"item_id\":{\"type\":\"string\",\"description\":\"Hytale item id to look up.\"},"
                    + "\"direction\":{\"type\":\"string\",\"enum\":[\"produced_by\",\"consumed_by\"],"
                    + "\"description\":\"produced_by (default) = recipes that output this item. "
                    + "consumed_by = recipes that take this item as input.\"}},"
                    + "\"required\":[\"item_id\"]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String itemId = args.get("item_id") instanceof String s ? s.trim() : null;
        if (itemId == null || itemId.isEmpty()) {
            return CraftingHelpers.error("missing 'item_id'");
        }
        String direction = args.get("direction") instanceof String d ? d.trim() : "produced_by";
        boolean produced = !"consumed_by".equalsIgnoreCase(direction);

        Map<String, CraftingRecipe> all = CraftingHelpers.allRecipes();
        if (all.isEmpty()) {
            return CraftingHelpers.error("no recipes visible — crafting registry empty or unavailable");
        }

        List<CraftingRecipe> hits = new ArrayList<>();
        for (CraftingRecipe r : all.values()) {
            if (r == null) continue;
            boolean match = produced
                    ? CraftingHelpers.recipeProduces(r, itemId)
                    : CraftingHelpers.recipeConsumes(r, itemId);
            if (match) hits.add(r);
            if (hits.size() >= MAX_HITS) break;
        }

        StringBuilder b = new StringBuilder(256 + hits.size() * 128);
        b.append("{\"ok\":true,\"item_id\":\"").append(CraftingHelpers.escape(itemId)).append('"');
        b.append(",\"direction\":\"").append(produced ? "produced_by" : "consumed_by").append('"');
        b.append(",\"matched\":").append(hits.size());
        b.append(",\"total_recipes\":").append(all.size());
        b.append(",\"recipes\":[");
        for (int i = 0; i < hits.size(); i++) {
            if (i > 0) b.append(',');
            b.append(CraftingHelpers.renderRecipe(hits.get(i)));
        }
        b.append("]}");
        return b.toString();
    }
}
