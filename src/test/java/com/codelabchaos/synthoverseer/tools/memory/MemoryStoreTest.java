package com.codelabchaos.synthoverseer.tools.memory;

import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryEntry;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryScope;
import com.codelabchaos.synthoverseer.tools.memory.MemoryModel.MemoryType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryStoreTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @Test
    void slugNormaliserCollapsesNonAlphanum() {
        assertEquals("prefers-tudor-builds",
                MemoryModel.normaliseSlug("Prefers Tudor Builds!"));
        assertEquals("eldermill-village",
                MemoryModel.normaliseSlug(" EldermillVillage "));
        assertEquals("a1-b2", MemoryModel.normaliseSlug("a1__b2"));
        assertEquals("test", MemoryModel.normaliseSlug("...test...-"));
    }

    @Test
    void slugNormaliserRejectsEmptyOrPunctOnly() {
        assertNull(MemoryModel.normaliseSlug(""));
        assertNull(MemoryModel.normaliseSlug("..."));
        assertNull(MemoryModel.normaliseSlug(null));
    }

    @Test
    void slugLengthCappedAt64(@TempDir Path tmp) {
        String huge = "a".repeat(200);
        String norm = MemoryModel.normaliseSlug(huge);
        assertNotNull(norm);
        assertTrue(norm.length() <= MemoryModel.MAX_SLUG_LENGTH,
                "expected <= 64, got " + norm.length());
    }

    @Test
    void feedbackDefaultsToWorldEverythingElseToPlayer() {
        assertEquals(MemoryScope.WORLD, MemoryType.FEEDBACK.defaultScope());
        assertEquals(MemoryScope.PLAYER, MemoryType.PREFERENCE.defaultScope());
        assertEquals(MemoryScope.PLAYER, MemoryType.LOCATION.defaultScope());
        assertEquals(MemoryScope.PLAYER, MemoryType.PROJECT.defaultScope());
        assertEquals(MemoryScope.PLAYER, MemoryType.REFERENCE.defaultScope());
        assertEquals(MemoryScope.PLAYER, MemoryType.NOTE.defaultScope());
    }

    @Test
    void createReadRoundTripPreservesAllFields(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        MemoryEntry in = new MemoryEntry(
                "prefers-tudor-builds",
                "Player likes Tudor",
                MemoryType.PREFERENCE,
                MemoryScope.PLAYER,
                "2026-05-29",
                "body line one\nbody line two");
        assertTrue(store.create(PLAYER, in));
        MemoryEntry out = store.recall(PLAYER, MemoryScope.PLAYER, "prefers-tudor-builds");
        assertNotNull(out);
        assertEquals(in.slug(), out.slug());
        assertEquals(in.description(), out.description());
        assertEquals(in.type(), out.type());
        assertEquals(in.scope(), out.scope());
        assertEquals(in.createdIso(), out.createdIso());
        assertEquals(in.body().trim(), out.body().trim());
    }

    @Test
    void duplicateCreateReturnsFalse(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        MemoryEntry in = new MemoryEntry(
                "x", "x", MemoryType.NOTE, MemoryScope.PLAYER, "2026-05-29", "body");
        assertTrue(store.create(PLAYER, in));
        assertFalse(store.create(PLAYER, in));
    }

    @Test
    void updateBodyReplacesContentButPreservesMetadata(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        store.create(PLAYER, new MemoryEntry(
                "x", "original desc", MemoryType.PROJECT, MemoryScope.PLAYER, "2026-05-29", "v1"));
        assertTrue(store.updateBody(PLAYER, MemoryScope.PLAYER, "x", "v2"));
        MemoryEntry out = store.recall(PLAYER, MemoryScope.PLAYER, "x");
        assertNotNull(out);
        assertEquals("original desc", out.description());
        assertEquals(MemoryType.PROJECT, out.type());
        assertEquals("v2", out.body().trim());
    }

    @Test
    void forgetDeletesFileAndReturnsTrueOnce(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        store.create(PLAYER, new MemoryEntry(
                "x", "x", MemoryType.NOTE, MemoryScope.PLAYER, "2026-05-29", "body"));
        assertTrue(store.forget(PLAYER, MemoryScope.PLAYER, "x"));
        assertFalse(store.forget(PLAYER, MemoryScope.PLAYER, "x"));
        assertNull(store.recall(PLAYER, MemoryScope.PLAYER, "x"));
    }

    @Test
    void listFilterByTypeAndSubstring(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        store.create(PLAYER, new MemoryEntry(
                "prefers-tudor-builds", "Tudor preference", MemoryType.PREFERENCE,
                MemoryScope.PLAYER, "2026-05-29", ""));
        store.create(PLAYER, new MemoryEntry(
                "main-base-coords", "Home base", MemoryType.LOCATION,
                MemoryScope.PLAYER, "2026-05-29", ""));
        store.create(PLAYER, new MemoryEntry(
                "eldermill-village", "First village", MemoryType.PROJECT,
                MemoryScope.PLAYER, "2026-05-29", ""));

        List<MemoryEntry> all = store.list(PLAYER, MemoryScope.PLAYER, null, null);
        assertEquals(3, all.size());
        assertEquals("eldermill-village", all.get(0).slug()); // sorted ascending

        List<MemoryEntry> prefsOnly = store.list(PLAYER, MemoryScope.PLAYER, MemoryType.PREFERENCE, null);
        assertEquals(1, prefsOnly.size());
        assertEquals("prefers-tudor-builds", prefsOnly.get(0).slug());

        List<MemoryEntry> tudorMatch = store.list(PLAYER, MemoryScope.PLAYER, null, "tudor");
        assertEquals(1, tudorMatch.size());
    }

    @Test
    void worldScopeIsIndependentOfPlayer(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        store.create(null, new MemoryEntry(
                "village-needs-flat", "Pre-scan flat patches",
                MemoryType.FEEDBACK, MemoryScope.WORLD, "2026-05-29", "body"));
        // World memory not visible in player scope
        assertNull(store.recall(PLAYER, MemoryScope.PLAYER, "village-needs-flat"));
        // But visible in world scope
        assertNotNull(store.recall(null, MemoryScope.WORLD, "village-needs-flat"));
        // And the world list contains it
        List<MemoryEntry> world = store.list(null, MemoryScope.WORLD, null, null);
        assertEquals(1, world.size());
    }

    @Test
    void playerScopeIsolatedAcrossPlayers(@TempDir Path tmp) throws Exception {
        MemoryStore store = new MemoryStore(tmp);
        UUID other = UUID.fromString("00000000-0000-0000-0000-000000000002");
        store.create(PLAYER, new MemoryEntry(
                "x", "x", MemoryType.NOTE, MemoryScope.PLAYER, "2026-05-29", "p1 body"));
        store.create(other, new MemoryEntry(
                "x", "x", MemoryType.NOTE, MemoryScope.PLAYER, "2026-05-29", "p2 body"));
        MemoryEntry p1 = store.recall(PLAYER, MemoryScope.PLAYER, "x");
        MemoryEntry p2 = store.recall(other, MemoryScope.PLAYER, "x");
        assertNotNull(p1);
        assertNotNull(p2);
        assertEquals("p1 body", p1.body().trim());
        assertEquals("p2 body", p2.body().trim());
    }
}
