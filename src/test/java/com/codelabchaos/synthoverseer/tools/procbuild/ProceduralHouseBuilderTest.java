package com.codelabchaos.synthoverseer.tools.procbuild;

import com.codelabchaos.synthoverseer.tools.creator.BlockPlacement;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProceduralHouseBuilderTest {

    @Test
    void cottageUsesSaneSmallHouseGeometry() {
        HousePlan plan = new HousePlan(10, 64, 20, HousePlan.Facing.SOUTH,
                HousePlan.Palette.softwood());

        ProceduralHouseBuilder.Result result = ProceduralHouseBuilder.buildCottage(plan);
        Map<String, String> blocks = result.placements().stream()
                .collect(Collectors.toMap(
                        p -> p.x() + "," + p.y() + "," + p.z(),
                        BlockPlacement::blockId));

        assertEquals(7, ProceduralHouseBuilder.LENGTH);
        assertEquals(7, ProceduralHouseBuilder.WIDTH);
        assertEquals(3, ProceduralHouseBuilder.WALL_HEIGHT);
        assertEquals(9, result.sizeX(), "roof overhang should widen the bbox by one per side");
        assertEquals(7, result.sizeY(), "floor + 3 wall layers + 3 roof layers");
        assertEquals(9, result.sizeZ(), "roof overhang should deepen the bbox by one per side");

        assertEquals(10, result.doorX());
        assertEquals(66, result.doorY());
        assertEquals(23, result.doorZ());
        assertEquals("Furniture_Crude_Door", blocks.get("10,66,23"));
        assertEquals(2, rotationAt(result, "10,66,23"), "south-facing door should rotate south");
        assertTrue(!blocks.containsKey("10,67,23"), "door top must be open air");

        assertEquals(10, result.stepX());
        assertEquals(65, result.stepY());
        assertEquals(24, result.stepZ());
        assertEquals("Wood_Softwood_Planks_Half", blocks.get("10,65,24"));

        assertEquals("Furniture_Village_Window", blocks.get("7,67,20"),
                "side window should start one block above the floor");
        assertEquals(3, rotationAt(result, "7,67,20"), "west window should rotate west");
        assertEquals("Furniture_Village_Window", blocks.get("13,67,20"),
                "opposite side window should start one block above the floor");
        assertEquals(1, rotationAt(result, "13,67,20"), "east window should rotate east");

        assertEquals("Wood_Softwood_Roof", blocks.get("7,70,17"),
                "gabled roof should slope up from one side");
        assertEquals("Wood_Softwood_Roof_Hollow", blocks.get("10,71,17"),
                "gabled roof should have a ridge cap");
    }

    private static int rotationAt(ProceduralHouseBuilder.Result result, String key) {
        return result.placements().stream()
                .filter(p -> key.equals(p.x() + "," + p.y() + "," + p.z()))
                .findFirst()
                .orElseThrow()
                .rotation();
    }
}
