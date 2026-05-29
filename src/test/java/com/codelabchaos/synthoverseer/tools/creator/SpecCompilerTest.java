package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Footprint;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Opening;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.OpeningType;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Roof;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Shape;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Style;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Wall;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec.Walls;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link SpecCompiler}'s output contract (Story 4.3). The acceptance points the tests
 * map to:
 *
 * <ul>
 *   <li>Rectangular and square specs compile cleanly.</li>
 *   <li>No overlapping placements — every coord appears at most once.</li>
 *   <li>No floating blocks — walls fully connect floor to roof.</li>
 *   <li>Deterministic — same input twice produces the same output list.</li>
 *   <li>Geometric rejections surface as {@link IllegalArgumentException} with a JSON-Pointer-
 *       style path so the LLM can recover.</li>
 * </ul>
 *
 * Block-id existence isn't verified here — that's the {@code materialize_building} (Story 4.6)
 * concern that calls {@code BlockType.fromString} at write time.
 */
class SpecCompilerTest {

    private static final Style STYLE = new Style(
            "Test",
            "Test description",
            List.of("rustic"));

    private static BuildingSpec spec(int length, int width, int height,
                                     Shape roofShape, int pitch,
                                     List<Opening> openings) {
        return new BuildingSpec(
                "test",
                STYLE,
                new Footprint(length, width),
                height,
                new Walls("Wall_Block", "Accent_Block"),
                "Floor_Block",
                new Roof(roofShape, "Roof_Block", pitch),
                openings);
    }

    private static Opening door(Wall wall, int offset) {
        return new Opening(OpeningType.DOOR, wall, offset, 1, 0, "Door_Block");
    }

    private static Opening window(Wall wall, int offset, int yFromFloor) {
        return new Opening(OpeningType.WINDOW, wall, offset, 1, yFromFloor, "Window_Block");
    }

    private static Set<Long> coords(List<BlockPlacement> placements) {
        Set<Long> seen = new HashSet<>(placements.size() * 2);
        for (BlockPlacement p : placements) {
            long key = ((long) p.x() << 42) | ((long) p.y() << 21) | (long) p.z();
            seen.add(key);
        }
        return seen;
    }

    @Test
    void rectangularSpecCompilesToExpectedShape() {
        // 5×4 footprint, height 4, flat roof. Acceptance example dimensions.
        // Floor: 5*4 = 20
        // Walls: perimeter 2*5+2*4-4 = 14, * height 4 = 56
        // Flat roof: 5*4 = 20
        // Total: 96 cells, no openings cut.
        BuildingSpec s = spec(5, 4, 4, Shape.FLAT, 0, List.of());
        List<BlockPlacement> out = SpecCompiler.compile(s, 0, 64, 0);

        assertEquals(96, out.size(), "5×4×4 flat: floor 20 + walls 56 + roof 20 = 96");
        // The acceptance allows ~90 with openings cut; closed shed lands at 96.
        assertEquals(96, coords(out).size(), "no two placements should share a coord");
    }

    @Test
    void squareFootprintRendersWithoutCornerDoubleCounting() {
        // 3×3×2 closed cube, flat roof.
        // Floor: 9, walls: perimeter 8 * height 2 = 16, roof: 9 → total 34.
        BuildingSpec s = spec(3, 3, 2, Shape.FLAT, 0, List.of());
        List<BlockPlacement> out = SpecCompiler.compile(s, 0, 64, 0);

        assertEquals(34, out.size(), "3×3×2 flat: 9 floor + 16 walls + 9 roof");
        assertEquals(34, coords(out).size(), "corners shared by north/south + east/west must not double-count");
    }

    @Test
    void doorCutsTwoVerticalCellsBottomGetsDoorTopBecomesAir() {
        // Door at south wall offset 1, yFromFloor 0. Should replace ONE wall block with
        // Door_Block at y=65 (origin 64 + 1) and SKIP the wall block at y=66 (the upper
        // cell — left as air so a player can walk through).
        BuildingSpec s = spec(4, 3, 3, Shape.FLAT, 0,
                List.of(door(Wall.SOUTH, 1)));
        List<BlockPlacement> out = SpecCompiler.compile(s, 0, 64, 0);

        // No-door equivalent: 12 floor + 10*3 walls + 12 roof = 54. With door: 54 - 2 (skip
        // both wall cells) + 1 (door block at bottom) = 53.
        assertEquals(53, out.size(), "door cuts 2 wall cells, adds 1 door block");

        // Door block is at (1, 65, 2) — south wall (z=oz+width-1=2), offset 1, yFromFloor 0.
        boolean foundDoor = out.stream()
                .anyMatch(p -> p.x() == 1 && p.y() == 65 && p.z() == 2
                        && "Door_Block".equals(p.blockId()));
        assertTrue(foundDoor, "door block missing at expected coord");

        // Cell above the door (1, 66, 2) must NOT be in the output (air, walkable).
        boolean cellAboveDoorPresent = out.stream()
                .anyMatch(p -> p.x() == 1 && p.y() == 66 && p.z() == 2);
        assertFalse(cellAboveDoorPresent, "cell above door must be empty (air)");
    }

    @Test
    void multipleOpeningsAllRender() {
        // One door + two windows on three different walls.
        BuildingSpec s = spec(5, 5, 4, Shape.FLAT, 0, List.of(
                door(Wall.SOUTH, 2),
                window(Wall.EAST, 2, 1),
                window(Wall.WEST, 2, 1)));
        List<BlockPlacement> out = SpecCompiler.compile(s, 0, 64, 0);

        long doors = out.stream().filter(p -> "Door_Block".equals(p.blockId())).count();
        long windows = out.stream().filter(p -> "Window_Block".equals(p.blockId())).count();
        assertEquals(1, doors, "should render exactly one door block");
        assertEquals(2, windows, "should render exactly two window blocks");
    }

    @Test
    void gabledRoofProducesNarrowingRowsAlongZ() {
        // Width 5, pitch 2 → row 0 width 5, row 1 width 3. Length 4 stays full across ridge.
        BuildingSpec s = spec(4, 5, 3, Shape.GABLED, 2, List.of());
        List<BlockPlacement> out = SpecCompiler.compile(s, 0, 64, 0);

        int wallTopY = 64 + 3; // 67
        long roofRow0 = out.stream().filter(p -> p.y() == wallTopY + 1 && "Roof_Block".equals(p.blockId())).count();
        long roofRow1 = out.stream().filter(p -> p.y() == wallTopY + 2 && "Roof_Block".equals(p.blockId())).count();
        assertEquals(4 * 5, roofRow0, "row 0 eaves: full length × full width");
        assertEquals(4 * 3, roofRow1, "row 1 (one inset): full length × (width-2)");
    }

    @Test
    void minSizeShedRendersValidGeometry() {
        // 2×2×2 with flat roof — the smallest legal v1 spec.
        // Floor 4 + perimeter 4 * height 2 = 8 walls + flat roof 4 = 16 cells.
        BuildingSpec s = spec(2, 2, 2, Shape.FLAT, 0, List.of());
        List<BlockPlacement> out = SpecCompiler.compile(s, 0, 64, 0);

        assertEquals(16, out.size());
        assertEquals(16, coords(out).size());
    }

    @Test
    void compileIsDeterministicAcrossRepeatCalls() {
        BuildingSpec s = spec(5, 4, 4, Shape.FLAT, 0,
                List.of(door(Wall.SOUTH, 2), window(Wall.EAST, 1, 1)));
        List<BlockPlacement> a = SpecCompiler.compile(s, 10, 70, 20);
        List<BlockPlacement> b = SpecCompiler.compile(s, 10, 70, 20);
        assertEquals(a, b, "same spec + origin must produce equal placement lists");
    }

    @Test
    void rejectsOversizedFootprint() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SpecCompiler.compile(spec(8, 4, 3, Shape.FLAT, 0, List.of()), 0, 64, 0));
        assertTrue(ex.getMessage().contains("/footprint/length"),
                "error should name the offending field; got: " + ex.getMessage());
    }

    @Test
    void rejectsOpeningOutsideWall() {
        // South wall length 4 → max offset for size=1 is 3. offset 5 is illegal.
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SpecCompiler.compile(
                        spec(4, 3, 3, Shape.FLAT, 0,
                                List.of(new Opening(OpeningType.WINDOW, Wall.SOUTH, 5, 1, 1, "Window_Block"))),
                        0, 64, 0));
        assertTrue(ex.getMessage().contains("/openings/0"),
                "error should name the bad opening index; got: " + ex.getMessage());
    }

    @Test
    void rejectsDoorTallerThanWall() {
        // height 2 means walls at local y 1..2. Door at yFromFloor 1 needs local y 2..3 — top
        // (3) exceeds wall height (2). Compiler must reject.
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SpecCompiler.compile(
                        spec(3, 3, 2, Shape.FLAT, 0,
                                List.of(new Opening(OpeningType.DOOR, Wall.SOUTH, 1, 1, 1, "Door_Block"))),
                        0, 64, 0));
        assertTrue(ex.getMessage().contains("/openings/0/y_from_floor"),
                "error should name the y_from_floor field; got: " + ex.getMessage());
    }

    @Test
    void rejectsBuildingThatExceedsWorldHeight() {
        // originY 252, height 4, flat roof at originY + 4 + 1 = 257 > WORLD_Y_MAX (255).
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class,
                () -> SpecCompiler.compile(spec(3, 3, 4, Shape.FLAT, 0, List.of()), 0, 252, 0));
        assertTrue(ex.getMessage().contains("world max"),
                "error should mention the world height cap; got: " + ex.getMessage());
    }
}
