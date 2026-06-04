package com.codelabchaos.synthoverseer.tools.tags;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VoxelTagStoreTest {

    @TempDir
    Path dir;

    @Test
    void savesLoadsAndListsTags() throws Exception {
        VoxelTagStore store = new VoxelTagStore(dir);
        UUID player = UUID.randomUUID();

        VoxelTagStore.Entry entry = store.put("overseer-test", 10, 64, -3,
                "Market gate", "label", player, "Creator", true, true);
        store.updateSurfaces(entry, true, "Furniture_Village_Sign", true, UUID.randomUUID());

        assertTrue(Files.isRegularFile(dir.resolve(VoxelTagStore.FILE_NAME)));

        VoxelTagStore reloaded = new VoxelTagStore(dir);
        List<VoxelTagStore.Entry> tags = reloaded.list("overseer-test", "label",
                new int[]{10, 64, -3}, 2, 10);

        assertEquals(1, tags.size());
        VoxelTagStore.Entry loaded = tags.getFirst();
        assertEquals(entry.id(), loaded.id());
        assertEquals("Market gate", loaded.text());
        assertEquals("Furniture_Village_Sign", loaded.markerBlock());
        assertTrue(loaded.hologramSpawned());
    }

    @Test
    void putUpsertsSameVoxelAndPreservesId() {
        VoxelTagStore store = new VoxelTagStore(dir);

        VoxelTagStore.Entry first = store.put("world", 1, 2, 3,
                "First", "note", null, null, true, true);
        VoxelTagStore.Entry second = store.put("world", 1, 2, 3,
                "Second", "warning", null, null, false, false);

        assertEquals(first.id(), second.id());
        List<VoxelTagStore.Entry> all = store.list("world", null, null, 0, 10);
        assertEquals(1, all.size());
        assertEquals("Second", all.getFirst().text());
        assertEquals("warning", all.getFirst().kind());
    }

    @Test
    void removesByIdOrCoordinate() {
        VoxelTagStore store = new VoxelTagStore(dir);
        VoxelTagStore.Entry a = store.put("world", 1, 2, 3,
                "A", "note", null, null, true, false);
        VoxelTagStore.Entry b = store.put("world", 4, 5, 6,
                "B", "note", null, null, true, false);

        assertNotNull(store.removeById(a.id()));
        assertNull(store.getById(a.id()));
        assertNotNull(store.removeAt("world", 4, 5, 6));
        assertNull(store.getById(b.id()));
        assertEquals(0, store.list("world", null, null, 0, 10).size());
    }
}
