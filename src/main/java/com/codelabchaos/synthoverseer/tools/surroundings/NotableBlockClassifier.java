package com.codelabchaos.synthoverseer.tools.surroundings;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Shared "is this block id worth telling the LLM about?" classifier. Used by both
 * {@link SonarResults} (BFS surface scan) and the voxel-prospect tool (deep exhaustive scan).
 *
 * <p>Single source of truth for notable categories so the two sensors agree on what counts
 * as a "thing the player probably cares about" vs background terrain. Categories are matched
 * via head-prefix on the block id string.
 */
public final class NotableBlockClassifier {

    /** Coarse category names used as filter keys in {@code prospect_blocks} and elsewhere. */
    public static final String CAT_ORE = "ore";
    public static final String CAT_WOOD_TRUNK = "wood_trunk";
    public static final String CAT_FURNITURE_CHEST = "furniture_chest";
    public static final String CAT_BENCH = "bench";
    public static final String CAT_DOOR = "door";
    public static final String CAT_PLANT_FRUIT = "plant_fruit";
    public static final String CAT_PLANT = "plant";
    public static final String CAT_FLUID = "fluid";

    /** All recognised categories — convenient for tool schemas listing the valid filter set. */
    public static final String[] ALL_CATEGORIES = {
            CAT_ORE, CAT_WOOD_TRUNK, CAT_FURNITURE_CHEST, CAT_BENCH,
            CAT_DOOR, CAT_PLANT_FRUIT, CAT_PLANT, CAT_FLUID
    };

    private NotableBlockClassifier() {}

    /** True when the resolved block name is one of the notable categories. */
    public static boolean isNotable(@Nonnull String blockName) {
        return categoryOf(blockName) != null;
    }

    /**
     * Coarse category for a block id. Returns {@code null} for generic terrain (Rock_*, Dirt_*,
     * Grass_*, Sand_*, Air) so the LLM doesn't see every cobble cell in its prompt.
     *
     * <p>Order matters when prefixes overlap — {@code Plant_Fruit_*} must be checked before
     * the broader {@code Plant_*} so berries don't get bucketed as generic plants.
     */
    @Nullable
    public static String categoryOf(@Nonnull String blockName) {
        if (blockName.startsWith("Ore_"))             return CAT_ORE;
        if (blockName.startsWith("Wood_Trunk_"))      return CAT_WOOD_TRUNK;
        if (blockName.startsWith("Furniture_Chest_")) return CAT_FURNITURE_CHEST;
        if (blockName.startsWith("Bench_"))           return CAT_BENCH;
        if (blockName.startsWith("Door_"))            return CAT_DOOR;
        if (blockName.startsWith("Plant_Fruit_"))     return CAT_PLANT_FRUIT;
        if (blockName.startsWith("Plant_"))           return CAT_PLANT;
        if (blockName.startsWith("Fluid_"))           return CAT_FLUID;
        return null;
    }
}
