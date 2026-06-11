package com.codelabchaos.synthoverseer.tools.worldgen;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorldgenAssetCatalogTest {

    @TempDir
    Path tempDir;

    @Test
    void listsAndReadsAssetsFromExtractedAssetsTree() throws Exception {
        Path biome = tempDir.resolve("Server/HytaleGenerator/Biomes/Basic.json");
        Files.createDirectories(biome.getParent());
        Files.writeString(biome, "{\"Name\":\"Basic\",\"Type\":\"Biome\"}");

        WorldgenAssetCatalog catalog = WorldgenAssetCatalog.fromDirectoryForTests(tempDir);

        var listed = catalog.list("biomes", "basic", 10);
        assertEquals(1, listed.size());
        assertEquals("Biomes/Basic", listed.get(0).get("id"));

        var read = catalog.read("Biomes/Basic", 10_000);
        assertEquals(true, read.get("ok"));
        assertEquals("Server/HytaleGenerator/Biomes/Basic.json", read.get("path"));
        assertEquals("{\"Name\":\"Basic\",\"Type\":\"Biome\"}", read.get("text"));
        assertFalse((Boolean) read.get("truncated"));
    }

    @Test
    void readResultCanBeTruncated() throws Exception {
        Path biome = tempDir.resolve("Server/HytaleGenerator/Biomes/Large.json");
        Files.createDirectories(biome.getParent());
        Files.writeString(biome, "x".repeat(2_000));

        WorldgenAssetCatalog catalog = WorldgenAssetCatalog.fromDirectoryForTests(tempDir);
        var read = catalog.read("Server/HytaleGenerator/Biomes/Large.json", 1_000);

        assertEquals(1_000, ((String) read.get("text")).length());
        assertTrue((Boolean) read.get("truncated"));
        assertEquals(2_000, read.get("chars"));
    }

    @Test
    void scratchAssetsCanBeCreatedReadListedCheckedAndDeleted() throws Exception {
        Path biome = tempDir.resolve("base/Server/HytaleGenerator/Biomes/Basic.json");
        Files.createDirectories(biome.getParent());
        Files.writeString(biome, "{\"Type\":\"Biome\",\"Name\":\"Basic\"}");
        Path scratch = tempDir.resolve("scratch");

        WorldgenAssetCatalog catalog = WorldgenAssetCatalog.fromDirectoryForTests(tempDir.resolve("base"), scratch);

        var copied = catalog.copyTemplate("Biomes/Basic", "Biomes/Scratch/Basic_Copy", false);
        assertEquals(true, copied.get("ok"));
        assertEquals(true, copied.get("scratch"));

        var listed = catalog.list("biomes", "Scratch", 10);
        assertEquals(1, listed.size());
        assertEquals("Biomes/Scratch/Basic_Copy", listed.get(0).get("id"));
        assertEquals(true, listed.get(0).get("scratch"));

        var checked = catalog.checkAsset("Biomes/Scratch/Basic_Copy");
        assertEquals(true, checked.get("ok"));
        assertEquals("Biome", checked.get("type"));
        assertEquals("Basic", checked.get("name"));

        var read = catalog.read("Biomes/Scratch/Basic_Copy", 10_000);
        assertEquals(true, read.get("ok"));
        assertEquals(true, read.get("scratch"));
        assertEquals("{\"Type\":\"Biome\",\"Name\":\"Basic\"}\n", read.get("text"));

        var written = catalog.writeScratchAsset(
                "Biomes/Scratch/Basic_Copy",
                "{\"Type\":\"Biome\",\"Name\":\"Changed\"}",
                true);
        assertEquals(true, written.get("ok"));

        checked = catalog.checkAsset("Biomes/Scratch/Basic_Copy");
        assertEquals(true, checked.get("ok"));
        assertEquals("Changed", checked.get("name"));

        var patched = catalog.patchScratchAsset(
                "Biomes/Scratch/Basic_Copy",
                "Biomes/Scratch/Basic_Patched",
                "{\"Name\":\"Patched\",\"Removed\":null,\"Nested\":{\"Value\":2}}",
                false);
        assertEquals(true, patched.get("ok"));
        read = catalog.read("Biomes/Scratch/Basic_Patched", 10_000);
        assertTrue(((String) read.get("text")).contains("\"Name\" : \"Patched\""));
        assertTrue(((String) read.get("text")).contains("\"Nested\""));

        var deleted = catalog.deleteScratchAsset("Biomes/Scratch/Basic_Copy");
        assertEquals(true, deleted.get("ok"));
        assertEquals(1, catalog.list("biomes", "Scratch", 10).size());
    }

    @Test
    void scratchWriteRejectsInvalidJson() throws Exception {
        WorldgenAssetCatalog catalog = WorldgenAssetCatalog.fromDirectoryForTests(
                tempDir.resolve("base"), tempDir.resolve("scratch"));

        var written = catalog.writeScratchAsset("Biomes/Scratch/Broken", "{nope", false);

        assertEquals(false, written.get("ok"));
    }

    @Test
    void promotesScratchAssetsIntoLooseAssetPack() throws Exception {
        Path source = tempDir.resolve("base");
        Path scratch = tempDir.resolve("scratch");
        Path promoted = tempDir.resolve("promoted-pack");
        WorldgenAssetCatalog catalog = WorldgenAssetCatalog.fromDirectoryForTests(source, scratch, promoted);

        var written = catalog.writeScratchAsset(
                "Biomes/Scratch/Promote_Me",
                "{\"Type\":\"Biome\",\"Name\":\"Promote Me\"}",
                false);
        assertEquals(true, written.get("ok"));

        var result = catalog.promoteScratchAssets(List.of("Biomes/Scratch/Promote_Me"), true);

        assertEquals(true, result.get("ok"));
        assertEquals(1, result.get("count"));
        assertTrue(Files.isRegularFile(promoted.resolve("manifest.json")));
        assertTrue(Files.isRegularFile(promoted.resolve("Server/HytaleGenerator/Biomes/Scratch/Promote_Me.json")));

        catalog.deleteScratchAsset("Biomes/Scratch/Promote_Me");
        var read = catalog.read("Biomes/Scratch/Promote_Me", 10_000);
        assertEquals(true, read.get("ok"));
        assertEquals(false, read.get("scratch"));
        assertEquals(true, read.get("promoted"));
    }
}
