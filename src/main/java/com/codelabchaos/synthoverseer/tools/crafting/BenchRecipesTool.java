package com.codelabchaos.synthoverseer.tools.crafting;

import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.hypixel.hytale.protocol.BenchRequirement;
import com.hypixel.hytale.protocol.BenchType;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * {@code bench_recipes} — list every recipe accepted by a specific bench (by id or by
 * category). Closes the "what can I make at this Workbench_Builders?" question.
 *
 * <p>Filter is a substring match against the bench requirement's {@code id} OR its
 * {@code categories}. The bench-type filter further narrows by Crafting / Processing /
 * DiagramCrafting / StructuralCrafting.
 */
public final class BenchRecipesTool implements Tool {

    public static final String NAME = "bench_recipes";

    private static final int MAX_HITS = 40;

    private static final String DESCRIPTION =
            "List recipes that can be crafted at a specific bench. Filter by bench id "
                    + "(exact match, e.g. 'Workbench_Builders'), category (substring, e.g. "
                    + "'Tools'), and/or bench type (Crafting / Processing / DiagramCrafting / "
                    + "StructuralCrafting). At least one of bench_id or category must be "
                    + "supplied. Returns full recipe shape per hit — same envelope as "
                    + "lookup_recipe so the LLM can reuse parsing.";

    private static final String SCHEMA =
            "{\"type\":\"object\","
                    + "\"properties\":{"
                    + "\"bench_id\":{\"type\":\"string\",\"description\":\"Exact bench id, e.g. "
                    + "'Workbench_Builders', 'Bench_Campfire'. Either this or 'category' must "
                    + "be supplied.\"},"
                    + "\"category\":{\"type\":\"string\",\"description\":\"Category substring, "
                    + "case-insensitive, e.g. 'Tools', 'Cooking'. Either this or 'bench_id' "
                    + "must be supplied.\"},"
                    + "\"bench_type\":{\"type\":\"string\",\"enum\":["
                    + "\"Crafting\",\"Processing\",\"DiagramCrafting\",\"StructuralCrafting\"],"
                    + "\"description\":\"Optional bench-type filter.\"}},"
                    + "\"required\":[]}";

    @Override @Nonnull public String name() { return NAME; }
    @Override @Nonnull public String description() { return DESCRIPTION; }
    @Override @Nonnull public String parameterSchemaJson() { return SCHEMA; }

    @Override
    @Nonnull
    public String execute(@Nonnull ToolCallContext context, @Nonnull Map<String, Object> args) {
        String benchId = args.get("bench_id") instanceof String s ? s.trim() : null;
        String category = args.get("category") instanceof String s ? s.trim() : null;
        String benchTypeToken = args.get("bench_type") instanceof String s ? s.trim() : null;
        if ((benchId == null || benchId.isEmpty()) && (category == null || category.isEmpty())) {
            return CraftingHelpers.error("supply at least one of 'bench_id' or 'category'");
        }
        BenchType benchType = null;
        if (benchTypeToken != null && !benchTypeToken.isEmpty()) {
            try { benchType = BenchType.valueOf(benchTypeToken); }
            catch (IllegalArgumentException e) {
                return CraftingHelpers.error("unknown bench_type '" + benchTypeToken + "'");
            }
        }
        String catLower = category == null ? null : category.toLowerCase();

        Map<String, CraftingRecipe> all = CraftingHelpers.allRecipes();
        if (all.isEmpty()) {
            return CraftingHelpers.error("no recipes visible — crafting registry empty or unavailable");
        }
        List<CraftingRecipe> hits = new ArrayList<>();
        for (CraftingRecipe r : all.values()) {
            if (r == null) continue;
            BenchRequirement[] reqs = r.getBenchRequirement();
            if (reqs == null || reqs.length == 0) continue;
            if (matches(reqs, benchId, catLower, benchType)) {
                hits.add(r);
                if (hits.size() >= MAX_HITS) break;
            }
        }

        StringBuilder b = new StringBuilder(256 + hits.size() * 128);
        b.append("{\"ok\":true");
        if (benchId != null && !benchId.isEmpty()) b.append(",\"bench_id\":\"")
                .append(CraftingHelpers.escape(benchId)).append('"');
        if (category != null && !category.isEmpty()) b.append(",\"category\":\"")
                .append(CraftingHelpers.escape(category)).append('"');
        if (benchType != null) b.append(",\"bench_type\":\"").append(benchType.name()).append('"');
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

    private static boolean matches(@Nonnull BenchRequirement[] reqs,
                                   String benchIdExact,
                                   String catLower,
                                   BenchType benchType) {
        for (BenchRequirement r : reqs) {
            if (r == null) continue;
            if (benchType != null && r.type != benchType) continue;
            if (benchIdExact != null && !benchIdExact.isEmpty()) {
                if (r.id != null && r.id.equals(benchIdExact)) return true;
            }
            if (catLower != null && !catLower.isEmpty() && r.categories != null) {
                for (String c : r.categories) {
                    if (c != null && c.toLowerCase().contains(catLower)) return true;
                }
            }
            // If bench_id was the only filter and we didn't match, this requirement is out.
            // If category was the only filter we already returned on match above.
            // If both supplied, both must hold — fall through to next requirement.
        }
        return false;
    }
}
