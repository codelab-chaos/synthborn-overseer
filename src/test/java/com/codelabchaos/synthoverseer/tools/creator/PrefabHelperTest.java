package com.codelabchaos.synthoverseer.tools.creator;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the deterministic surface of {@link PrefabHelper} that doesn't require a live Hytale
 * runtime to verify:
 *
 * <ul>
 *   <li>{@link PrefabHelper#normaliseName} strips leading slashes, trailing slashes, and the
 *       {@code .prefab.json} suffix — so callers can pass any of the three forms the LLM
 *       might emit and the on-disk file lands at the canonical path.</li>
 *   <li>{@link PrefabHelper#save} rejects empty / blank-after-normalisation names cleanly
 *       (structured {@link PrefabHelper.SaveResult} envelope, not a thrown exception).</li>
 *   <li>{@link PrefabHelper#load} returns null on a blank name without trying to call the
 *       SDK — defensive against the LLM emitting an empty string.</li>
 * </ul>
 *
 * The SDK-coupled paths (the {@code BlockSelection} construction, {@code PrefabStore.get},
 * {@code saveServerPrefab}) are live-verified via the {@code save_prefab} smoke test:
 * materialize a 3×3×3 cube → save → {@code /prefab paste} → confirm identical layout. We
 * don't shim the SDK here; the cost of a bytecode-level mock would outweigh the coverage.
 */
class PrefabHelperTest {

    @Test
    void normaliseNameStripsLeadingSlashes() {
        assertEquals("buildings/shed", PrefabHelper.normaliseName("/buildings/shed"));
        assertEquals("buildings/shed", PrefabHelper.normaliseName("//buildings/shed"));
    }

    @Test
    void normaliseNameStripsTrailingSlashes() {
        assertEquals("buildings/shed", PrefabHelper.normaliseName("buildings/shed/"));
        assertEquals("buildings/shed", PrefabHelper.normaliseName("buildings/shed///"));
    }

    @Test
    void normaliseNameStripsPrefabJsonSuffix() {
        assertEquals("buildings/shed", PrefabHelper.normaliseName("buildings/shed.prefab.json"));
    }

    @Test
    void normaliseNameLeavesCanonicalFormUnchanged() {
        assertEquals("synthoverseer/tudor_shed_v1",
                PrefabHelper.normaliseName("synthoverseer/tudor_shed_v1"));
    }

    @Test
    void normaliseNameTrimsAndCombinesAllRules() {
        // The LLM is allowed to be sloppy — leading slash, trailing slash, extension, and
        // whitespace all in one. We absorb that and produce the canonical form.
        assertEquals("buildings/shed",
                PrefabHelper.normaliseName("  /buildings/shed.prefab.json/  "));
    }

    @Test
    void saveRejectsBlankNameWithStructuredEnvelope() {
        // Pure-string path — does not touch the SDK because normaliseName empties before we
        // get there. Verifies the SaveResult envelope shape and the no-SDK-call short-circuit.
        PrefabHelper.SaveResult result = PrefabHelper.save("   ", List.of(), 0, 64, 0, true);
        assertFalse(result.ok());
        assertEquals(0, result.blockCount());
        assertTrue(result.error() != null && result.error().toLowerCase().contains("blank"),
                "blank name should surface as a 'blank' error; got: " + result.error());
    }

    @Test
    void saveRejectsJustSlashesAsBlankAfterNormalisation() {
        PrefabHelper.SaveResult result = PrefabHelper.save("///", List.of(), 0, 64, 0, true);
        assertFalse(result.ok());
        assertEquals("blank", errorClassOf(result));
    }

    @Test
    void loadReturnsNullForBlankName() {
        // The SDK call path would throw if hit with an empty name — we short-circuit before
        // PrefabStore.get() is reached and just return null.
        assertNull(PrefabHelper.load(""));
        assertNull(PrefabHelper.load("   "));
        assertNull(PrefabHelper.load("/"));
    }

    private static String errorClassOf(PrefabHelper.SaveResult r) {
        if (r.error() == null) return "none";
        String e = r.error().toLowerCase();
        if (e.contains("blank")) return "blank";
        if (e.contains("no blocks")) return "empty";
        if (e.contains("threw")) return "sdk";
        return "other";
    }
}
