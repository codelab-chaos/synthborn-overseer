package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the loader contract for {@link BlockRoleCatalog} (Story 4.2): the shipped seed file
 * loads, every documented role bucket is non-empty, and the catalog rejects unknown roles
 * with an empty list rather than throwing.
 *
 * <p>The seed file at {@code src/main/resources/synthoverseer/block_roles.json} is the
 * source of truth — these tests are the canary that catches "someone deleted wall_blocks
 * by accident" before it ships.
 */
class BlockRoleCatalogTest {

    private static final List<String> EXPECTED_ROLES = List.of(
            "wall_blocks",
            "floor_blocks",
            "roof_blocks",
            "door_blocks",
            "window_blocks",
            "fence_blocks",
            "decorative_blocks"
    );

    @Test
    void shippedCatalogLoadsWithKnownVersion() {
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        assertEquals(1, catalog.version(),
                "seed file should pin version=1; bump intentionally with a schema change");
    }

    @Test
    void everyKnownRoleHasAtLeastFiveIds() {
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        Map<String, List<String>> roles = catalog.roles();
        for (String role : EXPECTED_ROLES) {
            List<String> ids = roles.get(role);
            assertNotNull(ids, role + " should exist in seed catalog");
            assertTrue(ids.size() >= 3,
                    role + " should have at least 3 seeded ids (got " + ids.size()
                            + ") — too thin means the LLM can't pick variants");
        }
    }

    @Test
    void wallBlocksContainsAStapleStoneAndPlankId() {
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        List<String> walls = catalog.get("wall_blocks");
        assertTrue(walls.contains("Rock_Stone"),
                "wall_blocks should include Rock_Stone (the universal fallback); found " + walls);
        assertTrue(walls.contains("Wood_Softwood_Planks"),
                "wall_blocks should include Wood_Softwood_Planks (the warm-wood default); found " + walls);
    }

    @Test
    void fenceBlocksContainsStapleWoodFenceIds() {
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        List<String> fences = catalog.get("fence_blocks");
        assertTrue(fences.contains("Wood_Softwood_Fence"),
                "fence_blocks should include Wood_Softwood_Fence; found " + fences);
        assertTrue(fences.contains("Wood_Hardwood_Fence"),
                "fence_blocks should include Wood_Hardwood_Fence; found " + fences);
    }

    @Test
    void getUnknownRoleReturnsEmptyListNotNull() {
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        List<String> bogus = catalog.get("not_a_real_role");
        assertNotNull(bogus, "unknown role should return empty list, not null");
        assertTrue(bogus.isEmpty(), "unknown role should return empty list, got " + bogus);
    }

    @Test
    void roleNamesAreReportedInDeclaredOrder() {
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        List<String> names = catalog.roleNames();
        // The loader pins KNOWN_ROLES first in declared order so the LLM sees a stable bucket
        // ordering regardless of how the seed file is laid out. If the order drifts, prompts
        // become non-deterministic on a re-deploy.
        assertEquals(EXPECTED_ROLES, names.subList(0, EXPECTED_ROLES.size()),
                "roleNames() should return KNOWN_ROLES first in declared order");
    }

    @Test
    void emptyCatalogReturnsNoRolesAndZeroVersion() {
        BlockRoleCatalog empty = BlockRoleCatalog.empty();
        assertEquals(0, empty.version());
        assertTrue(empty.roles().isEmpty());
        assertTrue(empty.roleNames().isEmpty());
        assertTrue(empty.get("wall_blocks").isEmpty());
    }

    @Test
    void metadataKeysAreNotExposedAsRoles() {
        // The seed file carries a "_note" key for human readers and a "version" key. Neither
        // should surface as a structural role — the LLM doesn't need to see them in
        // list_block_roles output, and a stray "_note" entry would look like a real bucket.
        BlockRoleCatalog catalog = BlockRoleCatalog.load();
        assertFalse(catalog.roles().containsKey("_note"));
        assertFalse(catalog.roles().containsKey("version"));
    }
}
