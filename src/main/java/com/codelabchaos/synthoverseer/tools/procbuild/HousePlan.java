package com.codelabchaos.synthoverseer.tools.procbuild;

import javax.annotation.Nonnull;

/**
 * Tiny parameter object for the procedural house spike. Kept independent of Overseer tools
 * so this package can move to a standalone mod later.
 */
public record HousePlan(
        int centerX,
        int groundY,
        int centerZ,
        @Nonnull Facing front,
        @Nonnull Palette palette) {

    public enum Facing {
        NORTH, SOUTH, EAST, WEST
    }

    public record Palette(
            @Nonnull String floor,
            @Nonnull String wall,
            @Nonnull String roofSlope,
            @Nonnull String roofRidge,
            @Nonnull String roofEave,
            @Nonnull String door,
            @Nonnull String window,
            @Nonnull String step) {

        @Nonnull
        public static Palette softwood() {
            return new Palette(
                    "Wood_Softwood_Planks",
                    "Wood_Softwood_Planks",
                    "Wood_Softwood_Roof",
                    "Wood_Softwood_Roof_Hollow",
                    "Wood_Softwood_Roof_Flat",
                    "Furniture_Crude_Door",
                    "Furniture_Village_Window",
                    "Wood_Softwood_Planks_Half");
        }
    }
}
