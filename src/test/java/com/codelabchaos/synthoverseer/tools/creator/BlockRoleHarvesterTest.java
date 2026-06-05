package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link BlockRoleHarvester}'s classification rules against real ids sampled from the
 * Hytale prefab index. The harvester is pure code over a string set — no Hytale runtime
 * needed.
 *
 * <p>Tests cover:
 *
 * <ul>
 *   <li>Each role bucket gets a representative real id from the prefab index.</li>
 *   <li>Excluded ids (state-variant pseudos, debug blocks, stalactites, stairs) never land
 *       in any bucket.</li>
 *   <li>Walls and floor cross-classify on shared materials (Rock, Wood planks) so the LLM
 *       has the same id available in both contexts.</li>
 *   <li>Per-bucket cap honoured even when input is large.</li>
 *   <li>Output ordering is stable across runs — same input set → same lists.</li>
 * </ul>
 */
class BlockRoleHarvesterTest {

    /** Real ids harvested from docs/hytale-prefabs-index.json — see the survey in 4.2. */
    private static final Set<String> REAL_IDS = Set.of(
            // Walls — rock
            "Rock_Stone", "Rock_Basalt", "Rock_Sandstone", "Rock_Marble",
            "Rock_Basalt_Brick", "Rock_Sandstone_Brick", "Rock_Marble_Brick",
            // Walls — wood
            "Wood_Softwood_Planks", "Wood_Hardwood_Planks", "Wood_Deadwood_Planks",
            "Wood_Oak_Trunk", "Wood_Birch_Trunk", "Wood_Deadwood_Beam",
            // Roofs
            "Wood_Softwood_Roof", "Wood_Deadwood_Roof", "Wood_Deadwood_Roof_Steep",
            "Cloth_Roof_Hide", "Cloth_Roof_Leather", "Cloth_Roof_Red_Flat",
            // Doors
            "Furniture_Crude_Door", "Furniture_Ancient_Door",
            "Furniture_Human_Ruins_Door_Medium", "Furniture_Temple_Dark_Door_Medium",
            // Windows
            "Furniture_Village_Window", "Furniture_Ancient_Window", "Furniture_Temple_Dark_Window",
            // Fences
            "Wood_Softwood_Fence", "Wood_Hardwood_Fence", "Wood_Deadwood_Fence",
            "Wood_Softwood_Fence_Gate", "Wood_Goldenwood_Fence_Cross_Junction",
            // Decorative
            "Furniture_Crude_Candle", "Furniture_Crude_Brazier",
            "Furniture_Crude_Bed", "Furniture_Crude_Table",
            "Furniture_Village_Bookcase", "Furniture_Village_Counter",
            "Furniture_Goblin_Chest_Small",
            // Soft floors
            "Cloth_Block_Wool_Red", "Cloth_Block_Wool_Gray",
            "Soil_Pebbles", "Soil_Sand",
            // Excluded — must NOT appear in any bucket
            "*Furniture_Crude_Door_State_Definitions_CloseDoorIn",   // pseudo-id, leading *
            "Furniture_Ancient_Door_State_Definitions_OpenDoorIn",   // per-state id
            "Editor_Block",                                          // debug
            "Build_Grey_Cube",                                       // editor
            "Empty",                                                 // sentinel
            "Rock_Aqua_Brick_Stairs",                                // stairs
            "Rock_Basalt_Stalactite_Large"                           // formation
    );

    @Test
    void wallsBucketContainsRockAndWoodIds() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> walls = out.get("wall_blocks");
        assertNotNull(walls);
        assertTrue(walls.contains("Rock_Stone"));
        assertTrue(walls.contains("Wood_Softwood_Planks"));
        assertTrue(walls.contains("Wood_Oak_Trunk"));
        assertTrue(walls.contains("Wood_Deadwood_Beam"));
        assertTrue(walls.contains("Rock_Basalt_Brick"));
    }

    @Test
    void floorsBucketSharesRockAndPlanksWithWalls() {
        // The same id can land in both walls and floor — many materials work as either.
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> floor = out.get("floor_blocks");
        assertNotNull(floor);
        assertTrue(floor.contains("Rock_Stone"),
                "Rock_Stone should appear in both walls and floor; got floor=" + floor);
        assertTrue(floor.contains("Wood_Softwood_Planks"));
    }

    @Test
    void floorsBucketAlsoContainsExclusiveSoftFloorBlocks() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> floor = out.get("floor_blocks");
        assertTrue(floor.contains("Cloth_Block_Wool_Red"));
        assertTrue(floor.contains("Soil_Pebbles"));
        // And those should NOT have landed in walls.
        assertFalse(out.get("wall_blocks").contains("Cloth_Block_Wool_Red"),
                "Wool blocks are floor-only; should not be in walls");
    }

    @Test
    void roofsBucketContainsClothAndWoodRoofVariants() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> roofs = out.get("roof_blocks");
        assertTrue(roofs.contains("Cloth_Roof_Hide"));
        assertTrue(roofs.contains("Wood_Softwood_Roof"));
        assertTrue(roofs.contains("Wood_Deadwood_Roof_Steep"));
    }

    @Test
    void doorsBucketContainsAllDoorVariants() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> doors = out.get("door_blocks");
        assertTrue(doors.contains("Furniture_Crude_Door"));
        assertTrue(doors.contains("Furniture_Ancient_Door"));
        assertTrue(doors.contains("Furniture_Human_Ruins_Door_Medium"));
    }

    @Test
    void windowsBucketContainsAllWindowVariants() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> windows = out.get("window_blocks");
        assertTrue(windows.contains("Furniture_Village_Window"));
        assertTrue(windows.contains("Furniture_Temple_Dark_Window"));
    }

    @Test
    void fencesBucketContainsPlainFenceBlocksOnly() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> fences = out.get("fence_blocks");
        assertTrue(fences.contains("Wood_Softwood_Fence"));
        assertTrue(fences.contains("Wood_Hardwood_Fence"));
        assertTrue(fences.contains("Wood_Deadwood_Fence"));
        assertFalse(fences.contains("Wood_Softwood_Fence_Gate"),
                "gates are interactive openings, not plain fence boundary blocks");
        assertFalse(fences.contains("Wood_Goldenwood_Fence_Cross_Junction"),
                "junction variants should not be surfaced as authorable blocks");
    }

    @Test
    void decorativeBucketContainsRepresentativeFurniture() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        List<String> decor = out.get("decorative_blocks");
        assertTrue(decor.contains("Furniture_Crude_Candle"));
        assertTrue(decor.contains("Furniture_Crude_Bed"));
        assertTrue(decor.contains("Furniture_Village_Bookcase"));
        assertTrue(decor.contains("Furniture_Goblin_Chest_Small"));
    }

    @Test
    void excludedIdsNeverAppearInAnyBucket() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(REAL_IDS);
        for (List<String> bucket : out.values()) {
            assertFalse(bucket.stream().anyMatch(id -> id.startsWith("*")),
                    "pseudo-* ids must not appear in any bucket; bucket=" + bucket);
            assertFalse(bucket.contains("Empty"),
                    "Empty sentinel must not appear in any bucket; bucket=" + bucket);
            assertFalse(bucket.contains("Editor_Block"));
            assertFalse(bucket.contains("Build_Grey_Cube"));
            assertFalse(bucket.contains("Rock_Aqua_Brick_Stairs"),
                    "stairs must be excluded; bucket=" + bucket);
            assertFalse(bucket.contains("Rock_Basalt_Stalactite_Large"),
                    "stalactites must be excluded; bucket=" + bucket);
            assertFalse(bucket.stream().anyMatch(id -> id.contains("_State_Definitions_")),
                    "per-state ids must be excluded; bucket=" + bucket);
        }
    }

    @Test
    void perBucketCapHonoured() {
        // Generate more ids than BUCKET_CAP to exercise the limit. All Rock_Test_NN look like
        // walls per the regex; the harvester should keep only the first BUCKET_CAP after sort.
        java.util.Set<String> many = new java.util.HashSet<>();
        for (int i = 0; i < BlockRoleHarvester.BUCKET_CAP + 50; i++) {
            many.add("Rock_Test_" + String.format("%03d", i));
        }
        Map<String, List<String>> out = BlockRoleHarvester.harvest(many);
        assertEquals(BlockRoleHarvester.BUCKET_CAP, out.get("wall_blocks").size(),
                "wall bucket must be capped at BUCKET_CAP=" + BlockRoleHarvester.BUCKET_CAP);
    }

    @Test
    void outputIsDeterministic() {
        // Same input set, two runs, identical output. Pinned because the rendered prompt
        // varies if order drifts across reboots, defeating prompt caching.
        Map<String, List<String>> first = BlockRoleHarvester.harvest(REAL_IDS);
        Map<String, List<String>> second = BlockRoleHarvester.harvest(REAL_IDS);
        assertEquals(first, second);
    }

    @Test
    void emptyInputReturnsEmptyBuckets() {
        Map<String, List<String>> out = BlockRoleHarvester.harvest(Set.of());
        // Bucket keys exist with empty lists — caller can tell harvest ran (vs failed).
        // After the size+empty filter in BlockRoleCatalog.harvest, empties are dropped there.
        // At the BlockRoleHarvester level the role keys are preserved.
        assertNotNull(out);
        // No bucket should have any content from empty input.
        for (List<String> bucket : out.values()) {
            assertTrue(bucket.isEmpty(), "no input → no classification; got bucket=" + bucket);
        }
    }
}
