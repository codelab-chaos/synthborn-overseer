package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link SpecPatcher}'s contract:
 *
 * <ul>
 *   <li>Each v1 op ({@code set}, {@code add_opening}, {@code remove_opening},
 *       {@code swap_block_role}) produces the expected mutation.</li>
 *   <li>Patches apply in order — the second patch sees the first patch's output, not the
 *       original spec.</li>
 *   <li>Unknown ops, unsupported paths, and bad value types throw
 *       {@link IllegalArgumentException} with a JSON-Pointer path naming the patch index
 *       and the offending field, so {@code revise_spec} can surface the message verbatim.</li>
 *   <li>Failures leave the caller's input unchanged — the patcher is a pure function.</li>
 * </ul>
 */
class SpecPatcherTest {

    private static BuildingSpec base() {
        return new BuildingSpec(
                "tudor_shed",
                new BuildingSpec.Style("Tudor", "warm timber", List.of("rustic", "timber_framed")),
                new BuildingSpec.Footprint(4, 3),
                3,
                new BuildingSpec.Walls("Wood_Softwood_Planks", "Wood_Deadwood_Beam"),
                "Wood_Softwood_Planks",
                new BuildingSpec.Roof(BuildingSpec.Shape.GABLED, "Cloth_Roof_Hide_Flat", 2),
                List.of(new BuildingSpec.Opening(
                        BuildingSpec.OpeningType.DOOR, BuildingSpec.Wall.SOUTH,
                        1, 1, 0, "Furniture_Crude_Door")));
    }

    @Test
    void setHeightProducesNewSpecWithNewHeight() {
        BuildingSpec base = base();
        BuildingSpec out = SpecPatcher.apply(base, List.of(
                Map.of("op", "set", "path", "/height", "value", 4)));
        assertEquals(4, out.height());
        assertEquals(3, base.height(), "patcher must not mutate the input spec");
    }

    @Test
    void setWallsPrimarySwapsBlockId() {
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "set", "path", "/walls/primary", "value", "Rock_Sandstone_Brick")));
        assertEquals("Rock_Sandstone_Brick", out.walls().primary());
        // Accent untouched.
        assertEquals("Wood_Deadwood_Beam", out.walls().accent());
    }

    @Test
    void setRoofShapeFlipsEnum() {
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "set", "path", "/roof/shape", "value", "flat")));
        assertEquals(BuildingSpec.Shape.FLAT, out.roof().shape());
    }

    @Test
    void addOpeningAppendsToList() {
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "add_opening",
                        "type", "window",
                        "wall", "south",
                        "offset", 2,
                        "y_from_floor", 1,
                        "block", "Furniture_Village_Window")));
        assertEquals(2, out.openings().size());
        BuildingSpec.Opening added = out.openings().get(1);
        assertEquals(BuildingSpec.OpeningType.WINDOW, added.type());
        assertEquals(BuildingSpec.Wall.SOUTH, added.wall());
        assertEquals(2, added.offset());
        assertEquals(1, added.yFromFloor());
        assertEquals("Furniture_Village_Window", added.block());
    }

    @Test
    void addOpeningDefaultsSizeAndYFromFloorWhenOmitted() {
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "add_opening",
                        "type", "window",
                        "wall", "east",
                        "offset", 1,
                        "block", "Furniture_Village_Window")));
        BuildingSpec.Opening added = out.openings().get(1);
        assertEquals(1, added.size(), "size should default to 1 when omitted");
        assertEquals(0, added.yFromFloor(), "y_from_floor should default to 0 when omitted");
    }

    @Test
    void removeOpeningDropsMatchingEntry() {
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "remove_opening",
                        "wall", "south",
                        "offset", 1)));
        assertEquals(0, out.openings().size());
    }

    @Test
    void removeOpeningThatDoesNotMatchThrowsWithReason() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SpecPatcher.apply(base(), List.of(
                        Map.of("op", "remove_opening",
                                "wall", "north",
                                "offset", 0))));
        assertTrue(e.getMessage().contains("/patches/0"),
                "error should name patch index 0; got: " + e.getMessage());
        assertTrue(e.getMessage().contains("no opening matches"),
                "error should explain the miss; got: " + e.getMessage());
    }

    @Test
    void swapBlockRoleSwapsTheNamedSlot() {
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "swap_block_role",
                        "role", "walls.primary",
                        "to", "Rock_Stone")));
        assertEquals("Rock_Stone", out.walls().primary());
        assertEquals("Wood_Deadwood_Beam", out.walls().accent(),
                "accent should not be affected when only primary is swapped");
    }

    @Test
    void swapBlockRoleOnUnsupportedRoleNamesValidRoles() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SpecPatcher.apply(base(), List.of(
                        Map.of("op", "swap_block_role",
                                "role", "ceiling.tile",
                                "to", "Rock_Stone"))));
        // The error must list the supported roles so the LLM can pick one and retry without
        // a follow-up Q&A round.
        assertTrue(e.getMessage().contains("walls.primary"),
                "error should list valid roles; got: " + e.getMessage());
    }

    @Test
    void patchesApplyInOrder_SecondSeesFirst() {
        // Multi-patch sequence — the height set + add_opening combo from the acceptance
        // example. The opening's yFromFloor (1) + window-vertical-span (1) = 2 fits the
        // new height (4) but would NOT fit the original height (3) if we'd applied them in
        // reverse order. So this also pins ordering: if the patcher had applied add_opening
        // BEFORE the height bump, SpecCompiler pre-flight in the tool would later flag the
        // window as too tall. Inside the patcher alone the order is observable only via the
        // working-copy mutation chain.
        BuildingSpec out = SpecPatcher.apply(base(), List.of(
                Map.of("op", "set", "path", "/height", "value", 4),
                Map.of("op", "add_opening",
                        "type", "window",
                        "wall", "east",
                        "offset", 1,
                        "y_from_floor", 2,
                        "block", "Furniture_Village_Window")));
        assertEquals(4, out.height());
        assertEquals(2, out.openings().size());
        assertEquals(2, out.openings().get(1).yFromFloor());
    }

    @Test
    void unknownOpThrowsWithPatchIndexAndValidOps() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SpecPatcher.apply(base(), List.of(
                        Map.of("op", "delete_all", "value", true))));
        assertTrue(e.getMessage().contains("/patches/0"),
                "error should name patch index; got: " + e.getMessage());
        assertTrue(e.getMessage().contains("set|add_opening|remove_opening|swap_block_role"),
                "error should list valid ops; got: " + e.getMessage());
    }

    @Test
    void setOnUnsupportedPathListsValidPaths() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SpecPatcher.apply(base(), List.of(
                        Map.of("op", "set", "path", "/openings/0/wall", "value", "north"))));
        assertTrue(e.getMessage().contains("/patches/0"),
                "error should name patch index; got: " + e.getMessage());
        assertTrue(e.getMessage().contains("/height") && e.getMessage().contains("/walls/primary"),
                "error should list the supported paths so the LLM can pick one; got: " + e.getMessage());
    }

    @Test
    void setOnHeightWithStringValueIsRejected() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> SpecPatcher.apply(base(), List.of(
                        Map.of("op", "set", "path", "/height", "value", "tall"))));
        assertTrue(e.getMessage().contains("required integer"),
                "error should say it expected an integer; got: " + e.getMessage());
    }

    @Test
    void emptyPatchListIsANoOp() {
        BuildingSpec base = base();
        BuildingSpec out = SpecPatcher.apply(base, List.of());
        assertSame(base, out, "empty patch list should return the original spec unchanged");
    }
}
