package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.context.ContextSegment;
import com.codelabchaos.synthoverseer.tools.creator.BuildingSpec;
import com.codelabchaos.synthoverseer.tools.creator.SavedPrefabCatalog;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link SavedPrefabContextProvider}'s ranking + token-budget contract:
 *
 * <ul>
 *   <li>Empty catalog produces no segment — the absence is the signal, not a
 *       "you have nothing saved" line.</li>
 *   <li>Entries with rating &lt; {@link SavedPrefabContextProvider#MIN_RATING} are dropped
 *       (junk doesn't influence new proposals).</li>
 *   <li>Top-{@code MAX_ENTRIES} cap honoured so a large catalog can't blow the prompt budget.</li>
 *   <li>Higher rating wins; ties broken by newest {@code saved_at} (ISO-8601 sorts lexically).</li>
 *   <li>Rendered segment names every selected id + style label + footprint + rating so the LLM
 *       can identify which prior design to riff on.</li>
 * </ul>
 *
 * The provider has no SDK dependency for ranking/rendering — we test those via the
 * package-private {@link SavedPrefabContextProvider#pickTop()} and
 * {@link SavedPrefabContextProvider#render(java.util.List)} hooks. The {@code gather(...)}
 * wiring (player ref + store) is verified by reading what gather returns when given nulls
 * (provider is a global / ambient context, so it ignores the player ref).
 */
class SavedPrefabContextProviderTest {

    private static SavedPrefabCatalog.Entry entry(String id, String label, int rating,
                                                  List<String> tags, String savedAt) {
        BuildingSpec spec = new BuildingSpec(
                id,
                new BuildingSpec.Style(label, "desc " + label, List.of("rustic")),
                new BuildingSpec.Footprint(4, 3),
                3,
                new BuildingSpec.Walls("Rock_Stone", null),
                "Rock_Stone",
                new BuildingSpec.Roof(BuildingSpec.Shape.FLAT, "Rock_Stone", 0),
                List.of());
        return new SavedPrefabCatalog.Entry(
                id, spec.style(), 4, 3, 3, 38,
                tags, rating, List.of(),
                savedAt, "Tester", "synthoverseer/" + id, "overseer", spec);
    }

    @Test
    void emptyCatalogStillEmitsBundledCatalogNudge(@TempDir Path tmp) {
        // After Story 4.11 was deferred we always emit the bundled-catalog nudge so the LLM
        // stays aware of search_prefabs + place_prefab over the ~7,800 bundled prefabs even
        // when the saved catalog is empty. Empty no longer means "no segment."
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment, "even empty saved catalog should emit bundled-prefab nudge");
        assertTrue(segment.content().contains("search_prefabs"),
                "segment must steer the LLM to search_prefabs; got: " + segment.content());
        assertFalse(segment.content().contains("Top-rated buildings"),
                "empty saved catalog should NOT include the top-rated header; got: "
                        + segment.content());
    }

    @Test
    void belowMinRatingDroppedFromInjection(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("junk", "Junk Shed", 1, List.of(), "2026-05-01T10:00:00Z"));
        catalog.put(entry("ok", "OK Shed", 2, List.of(), "2026-05-02T10:00:00Z"));
        catalog.put(entry("good", "Good Shed", 4, List.of(), "2026-05-03T10:00:00Z"));

        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        List<SavedPrefabCatalog.Entry> top = provider.pickTop();
        assertEquals(1, top.size(), "only rating >= " + SavedPrefabContextProvider.MIN_RATING
                + " entries should be included");
        assertEquals("good", top.get(0).id());
    }

    @Test
    void onlyLowRatedCatalogStillEmitsBundledNudgeButNoSavedList(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("a", "A", 1, List.of(), "2026-05-01T10:00:00Z"));
        catalog.put(entry("b", "B", 2, List.of(), "2026-05-02T10:00:00Z"));
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment, "bundled nudge should still emit even when all saves are low-rated");
        assertTrue(segment.content().contains("search_prefabs"));
        assertFalse(segment.content().contains("Top-rated buildings"),
                "no rating>=MIN entries means the saved-list section must be omitted");
    }

    @Test
    void higherRatingWinsOverNewerSavedAt(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("old_five", "Five-Star Old", 5, List.of(), "2026-05-01T10:00:00Z"));
        catalog.put(entry("new_three", "Three-Star New", 3, List.of(), "2026-05-30T10:00:00Z"));
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        List<SavedPrefabCatalog.Entry> top = provider.pickTop();
        assertEquals("old_five", top.get(0).id(),
                "rating must dominate; recency only breaks ties");
    }

    @Test
    void tieBreakUsesNewerSavedAt(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("older", "Older 5", 5, List.of(), "2026-05-01T10:00:00Z"));
        catalog.put(entry("newer", "Newer 5", 5, List.of(), "2026-05-30T10:00:00Z"));
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        List<SavedPrefabCatalog.Entry> top = provider.pickTop();
        assertEquals("newer", top.get(0).id(),
                "same rating → newer saved_at should win");
    }

    @Test
    void maxEntriesCapHonoured(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        for (int i = 0; i < SavedPrefabContextProvider.MAX_ENTRIES + 3; i++) {
            catalog.put(entry("p" + i, "Label " + i, 5, List.of(),
                    "2026-05-" + String.format("%02d", i + 1) + "T10:00:00Z"));
        }
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        List<SavedPrefabCatalog.Entry> top = provider.pickTop();
        assertEquals(SavedPrefabContextProvider.MAX_ENTRIES, top.size(),
                "cap must bound prompt token cost; got " + top.size() + " entries");
    }

    @Test
    void renderedSegmentMentionsIdLabelFootprintRatingAndBundledNudge(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("tudor_garden_shed", "Tudor Garden Shed", 5,
                List.of("rustic"), "2026-05-28T20:14:32Z"));
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);

        ContextSegment segment = provider.gather(null, null);
        assertNotNull(segment);
        String content = segment.content();
        assertTrue(content.contains("tudor_garden_shed"),
                "rendered segment should name the id; got: " + content);
        assertTrue(content.contains("Tudor Garden Shed"),
                "rendered segment should name the style label; got: " + content);
        assertTrue(content.contains("4×3") || content.contains("4x3"),
                "rendered segment should include footprint; got: " + content);
        assertTrue(content.contains("rated 5"),
                "rendered segment should include rating; got: " + content);
        // Bundled nudge appended after the saved list — same segment, additional context.
        assertTrue(content.contains("search_prefabs") && content.contains("place_prefab"),
                "rendered segment should also carry the bundled-catalog nudge; got: " + content);
    }

    @Test
    void segmentNameMatchesConfigurableKey(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("a", "A", 5, List.of(), "2026-05-01T10:00:00Z"));
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        assertEquals("saved-prefabs", provider.name(),
                "provider name is the config toggle key (overseer.context.saved-prefabs.enabled)");
        assertEquals("saved-prefabs", provider.gather(null, null).providerName());
    }

    @Test
    void providerIgnoresPlayerRef(@TempDir Path tmp) {
        // SavedPrefabContextProvider is a global / server-wide memory provider — the player
        // identity isn't part of the catalog key in v1. Passing null for both player and
        // store must still produce a segment when the catalog is non-empty.
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(entry("any", "Any", 5, List.of(), "2026-05-01T10:00:00Z"));
        SavedPrefabContextProvider provider = new SavedPrefabContextProvider(catalog);
        assertNotNull(provider.gather(null, null),
                "global provider must not require a player ref");
    }
}
