package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link BlockRoleOverrides}'s file load contract: missing file is fine, malformed file
 * is fine (degrade to {@link BlockRoleOverrides#EMPTY}), well-formed adds/removes parse
 * correctly.
 */
class BlockRoleOverridesTest {

    @Test
    void missingFileReturnsEmpty(@TempDir Path tmp) {
        BlockRoleOverrides overrides = BlockRoleOverrides.load(tmp);
        assertSame(BlockRoleOverrides.EMPTY, overrides);
        assertTrue(overrides.isEmpty());
    }

    @Test
    void malformedJsonReturnsEmpty(@TempDir Path tmp) throws IOException {
        Files.writeString(tmp.resolve("block_roles_overrides.json"),
                "{ this is not valid JSON", StandardCharsets.UTF_8);
        BlockRoleOverrides overrides = BlockRoleOverrides.load(tmp);
        assertNotNull(overrides);
        assertTrue(overrides.isEmpty(), "malformed file should degrade to EMPTY, not throw");
    }

    @Test
    void wellFormedFileParsesAddAndRemove(@TempDir Path tmp) throws IOException {
        String json = """
                {
                  "version": 1,
                  "add": {
                    "wall_blocks": ["Custom_Brick", "Custom_Beam"],
                    "decorative_blocks": ["Furniture_My_Lamp"]
                  },
                  "remove": {
                    "wall_blocks": ["Rock_Bedrock"]
                  }
                }
                """;
        Files.writeString(tmp.resolve("block_roles_overrides.json"), json, StandardCharsets.UTF_8);

        BlockRoleOverrides overrides = BlockRoleOverrides.load(tmp);
        assertFalse(overrides.isEmpty());
        assertEquals(2, overrides.add().get("wall_blocks").size());
        assertTrue(overrides.add().get("wall_blocks").contains("Custom_Brick"));
        assertEquals(1, overrides.add().get("decorative_blocks").size());
        assertEquals(1, overrides.remove().get("wall_blocks").size());
        assertEquals("Rock_Bedrock", overrides.remove().get("wall_blocks").get(0));
    }

    @Test
    void missingAddOrRemoveSectionTreatedAsEmpty(@TempDir Path tmp) throws IOException {
        // add-only file
        Files.writeString(tmp.resolve("block_roles_overrides.json"),
                "{ \"version\": 1, \"add\": { \"wall_blocks\": [\"X\"] } }",
                StandardCharsets.UTF_8);
        BlockRoleOverrides overrides = BlockRoleOverrides.load(tmp);
        assertEquals(1, overrides.add().get("wall_blocks").size());
        assertTrue(overrides.remove().isEmpty());
    }

    @Test
    void blankAndNonStringIdsSkippedInLoad(@TempDir Path tmp) throws IOException {
        String json = """
                {
                  "add": {
                    "wall_blocks": ["", "  ", "Valid_Block", 42, null]
                  }
                }
                """;
        Files.writeString(tmp.resolve("block_roles_overrides.json"), json, StandardCharsets.UTF_8);
        BlockRoleOverrides overrides = BlockRoleOverrides.load(tmp);
        assertEquals(1, overrides.add().get("wall_blocks").size(),
                "only the valid string id should survive the load filter");
        assertEquals("Valid_Block", overrides.add().get("wall_blocks").get(0));
    }
}
