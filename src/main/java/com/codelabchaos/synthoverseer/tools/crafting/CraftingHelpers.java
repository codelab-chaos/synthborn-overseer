package com.codelabchaos.synthoverseer.tools.crafting;

import com.hypixel.hytale.protocol.BenchRequirement;
import com.hypixel.hytale.protocol.BenchType;
import com.hypixel.hytale.server.core.asset.type.item.config.CraftingRecipe;
import com.hypixel.hytale.server.core.inventory.MaterialQuantity;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.Collections;
import java.util.Map;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Shared helpers for the crafting tools. Wraps {@link CraftingRecipe#getAssetMap()} iteration,
 * input/output match logic, and the JSON render that the LLM-facing tools all share.
 *
 * <h2>Why a helper class instead of inline duplicate code</h2>
 *
 * Three tools — {@code lookup_recipe}, {@code craftable_from_inventory},
 * {@code bench_recipes} — all need to iterate the recipe asset map, format
 * {@link MaterialQuantity} as JSON, and surface {@link BenchRequirement} consistently.
 * Centralising keeps their LLM-facing output identical in shape so the LLM can rely on a
 * single response schema rather than guessing per tool.
 *
 * <h2>Defensive iteration</h2>
 *
 * {@code CraftingRecipe.getAssetMap()} is a static call that resolves the engine's asset
 * store. If the store hasn't loaded yet (very early plugin startup) or throws, we treat
 * iteration as empty rather than propagating; the tool returns a structured "no recipes
 * visible" error so the LLM can apologise rather than crash the conversation.
 */
public final class CraftingHelpers {

    private static final Logger LOG = Logger.getLogger(CraftingHelpers.class.getName());

    private CraftingHelpers() {}

    /** All recipes the engine has registered, keyed by recipe id. Empty if the store throws. */
    @Nonnull
    public static Map<String, CraftingRecipe> allRecipes() {
        try {
            return CraftingRecipe.getAssetMap().getAssetMap();
        } catch (Throwable t) {
            LOG.log(Level.WARNING, "[crafting] getAssetMap() failed", t);
            return Collections.emptyMap();
        }
    }

    /**
     * Does this recipe's input require any of {@code itemId}? Resource-typed inputs
     * (e.g. {@code resourceTypeId="Rubble"}) match any item belonging to that resource,
     * but resource membership requires asset lookups we don't do here. v1 only matches on
     * direct {@code itemId} equality; extending to resource-membership is a follow-up.
     */
    public static boolean recipeConsumes(@Nonnull CraftingRecipe recipe, @Nonnull String itemId) {
        MaterialQuantity[] inputs = recipe.getInput();
        if (inputs == null) return false;
        for (MaterialQuantity m : inputs) {
            if (m == null) continue;
            String iid = m.getItemId();
            if (iid != null && iid.equals(itemId)) return true;
        }
        return false;
    }

    /** Does this recipe produce {@code itemId} as any of its outputs? */
    public static boolean recipeProduces(@Nonnull CraftingRecipe recipe, @Nonnull String itemId) {
        MaterialQuantity[] outputs = recipe.getOutputs();
        if (outputs == null) return false;
        for (MaterialQuantity m : outputs) {
            if (m == null) continue;
            String iid = m.getItemId();
            if (iid != null && iid.equals(itemId)) return true;
        }
        return false;
    }

    /** Format a single MaterialQuantity for the JSON envelope. */
    @Nonnull
    public static String renderMaterial(@Nullable MaterialQuantity m) {
        if (m == null) return "{}";
        StringBuilder b = new StringBuilder(64);
        b.append('{');
        boolean first = true;
        if (m.getItemId() != null && !m.getItemId().isEmpty()) {
            b.append("\"item_id\":\"").append(escape(m.getItemId())).append('"');
            first = false;
        }
        if (m.getResourceTypeId() != null && !m.getResourceTypeId().isEmpty()) {
            if (!first) b.append(',');
            b.append("\"resource_type\":\"").append(escape(m.getResourceTypeId())).append('"');
            first = false;
        }
        if (!first) b.append(',');
        b.append("\"quantity\":").append(m.getQuantity());
        b.append('}');
        return b.toString();
    }

    /** Format a recipe's bench requirements array. */
    @Nonnull
    public static String renderBenchRequirements(@Nullable BenchRequirement[] reqs) {
        if (reqs == null || reqs.length == 0) return "[]";
        StringBuilder b = new StringBuilder(64);
        b.append('[');
        for (int i = 0; i < reqs.length; i++) {
            if (i > 0) b.append(',');
            BenchRequirement r = reqs[i];
            if (r == null) { b.append("null"); continue; }
            b.append('{');
            BenchType type = r.type;
            b.append("\"type\":\"").append(type == null ? "" : type.name()).append('"');
            if (r.id != null) b.append(",\"id\":\"").append(escape(r.id)).append('"');
            if (r.categories != null && r.categories.length > 0) {
                b.append(",\"categories\":[");
                for (int j = 0; j < r.categories.length; j++) {
                    if (j > 0) b.append(',');
                    b.append('"').append(escape(r.categories[j])).append('"');
                }
                b.append(']');
            }
            b.append(",\"required_tier_level\":").append(r.requiredTierLevel);
            b.append('}');
        }
        b.append(']');
        return b.toString();
    }

    /** Compact-but-readable recipe JSON: id, inputs, outputs, bench reqs, time, knowledge flags. */
    @Nonnull
    public static String renderRecipe(@Nonnull CraftingRecipe r) {
        StringBuilder b = new StringBuilder(256);
        b.append('{');
        b.append("\"id\":\"").append(escape(r.getId())).append('"');
        b.append(",\"inputs\":[");
        MaterialQuantity[] inputs = r.getInput();
        if (inputs != null) {
            for (int i = 0; i < inputs.length; i++) {
                if (i > 0) b.append(',');
                b.append(renderMaterial(inputs[i]));
            }
        }
        b.append(']');
        b.append(",\"outputs\":[");
        MaterialQuantity[] outputs = r.getOutputs();
        if (outputs != null) {
            for (int i = 0; i < outputs.length; i++) {
                if (i > 0) b.append(',');
                b.append(renderMaterial(outputs[i]));
            }
        }
        b.append(']');
        b.append(",\"bench_requirements\":").append(renderBenchRequirements(r.getBenchRequirement()));
        b.append(",\"time_seconds\":").append(r.getTimeSeconds());
        b.append(",\"knowledge_required\":").append(r.isKnowledgeRequired());
        b.append(",\"required_memories_level\":").append(r.getRequiredMemoriesLevel());
        b.append('}');
        return b.toString();
    }

    @Nonnull
    public static String error(@Nonnull String message) {
        return "{\"ok\":false,\"error\":\"" + escape(message) + "\"}";
    }

    @Nonnull
    public static String escape(@Nullable String s) {
        if (s == null) return "";
        StringBuilder out = new StringBuilder(s.length() + 8);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\' -> out.append("\\\\");
                case '"' -> out.append("\\\"");
                case '\n' -> out.append(' ');
                case '\r' -> out.append(' ');
                default -> out.append(c);
            }
        }
        return out.toString();
    }
}
