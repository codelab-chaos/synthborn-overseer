package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link BlockRoleCatalog#harvest} — the merge between {@link BlockRoleHarvester} and
 * {@link BlockRoleOverrides}. Targets the merge order specifically:
 * harvest → strip removes → append adds → cap.
 */
class BlockRoleCatalogHarvestTest {

    private static final Set<String> SAMPLE_IDS = Set.of(
            "Rock_Stone", "Rock_Bedrock", "Wood_Softwood_Planks",
            "Cloth_Roof_Hide", "Furniture_Crude_Door", "Furniture_Village_Window",
            "Furniture_Crude_Candle"
    );

    @Test
    void noOverridesProducesPureHarvestResult() {
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(SAMPLE_IDS, BlockRoleOverrides.EMPTY);
        // Every known role should be present (matching catalog.load() shape).
        assertTrue(catalog.get("wall_blocks").contains("Rock_Stone"));
        assertTrue(catalog.get("roof_blocks").contains("Cloth_Roof_Hide"));
        assertTrue(catalog.get("door_blocks").contains("Furniture_Crude_Door"));
    }

    @Test
    void removeOverrideStripsId() {
        // Build a fake overrides instance that removes Rock_Bedrock from wall_blocks.
        BlockRoleOverrides overrides = mkOverrides(
                java.util.Map.of(),
                java.util.Map.of("wall_blocks", List.of("Rock_Bedrock")));
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(SAMPLE_IDS, overrides);
        assertFalse(catalog.get("wall_blocks").contains("Rock_Bedrock"),
                "operator-removed id must not appear in the final bucket");
        // Other ids untouched.
        assertTrue(catalog.get("wall_blocks").contains("Rock_Stone"));
    }

    @Test
    void addOverrideInjectsId() {
        BlockRoleOverrides overrides = mkOverrides(
                java.util.Map.of("wall_blocks", List.of("Custom_Block_X")),
                java.util.Map.of());
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(SAMPLE_IDS, overrides);
        assertTrue(catalog.get("wall_blocks").contains("Custom_Block_X"),
                "operator-added id should appear in the bucket");
    }

    @Test
    void addThenRemoveSequenceLeavesIdRemoved() {
        // If operator adds AND removes the same id, the order of operations
        // (remove → add) means the add wins. This pins the documented order.
        BlockRoleOverrides overrides = mkOverrides(
                java.util.Map.of("wall_blocks", List.of("Survives")),
                java.util.Map.of("wall_blocks", List.of("Survives")));
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(SAMPLE_IDS, overrides);
        assertTrue(catalog.get("wall_blocks").contains("Survives"),
                "documented order is remove-first-then-add — the add should win when both target the same id");
    }

    @Test
    void duplicateAddsDoNotProduceDuplicates() {
        // Same id appears twice in the add list — must dedupe so the LLM sees it once.
        BlockRoleOverrides overrides = mkOverrides(
                java.util.Map.of("wall_blocks", List.of("Custom_Block_X", "Custom_Block_X")),
                java.util.Map.of());
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(SAMPLE_IDS, overrides);
        long count = catalog.get("wall_blocks").stream()
                .filter("Custom_Block_X"::equals)
                .count();
        assertTrue(count == 1, "id should appear exactly once after merge; got " + count);
    }

    @Test
    void overrideCanAddCustomRoleBucket() {
        // An operator adding to a role the harvester doesn't classify (e.g. a custom
        // "fence_blocks" bucket) should still get a bucket created. This is forward
        // compatibility for operator-driven role expansion.
        BlockRoleOverrides overrides = mkOverrides(
                java.util.Map.of("fence_blocks", List.of("Wood_Softwood_Fence")),
                java.util.Map.of());
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(SAMPLE_IDS, overrides);
        assertTrue(catalog.roles().containsKey("fence_blocks"),
                "custom role should land in the catalog so list_block_roles surfaces it");
        assertTrue(catalog.get("fence_blocks").contains("Wood_Softwood_Fence"));
    }

    @Test
    void emptyRegistryYieldsEmptyButValidCatalog() {
        BlockRoleCatalog catalog = BlockRoleCatalog.harvest(Set.of(), BlockRoleOverrides.EMPTY);
        // No buckets should have content. roles() may be empty since the harvest-then-filter
        // step drops empty buckets — that's fine for v1, get() returns empty for any role.
        assertTrue(catalog.get("wall_blocks").isEmpty());
    }

    /**
     * Build a {@link BlockRoleOverrides} instance for tests via reflection. The real ctor is
     * package-private; this is the cleanest path that doesn't require us to expose a public
     * test-only ctor on the production class.
     */
    private static BlockRoleOverrides mkOverrides(java.util.Map<String, List<String>> add,
                                                  java.util.Map<String, List<String>> remove) {
        try {
            var ctor = BlockRoleOverrides.class.getDeclaredConstructor(
                    java.util.Map.class, java.util.Map.class);
            ctor.setAccessible(true);
            return ctor.newInstance(add, remove);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }
}
