package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link ListSavedPrefabsTool}'s filtering + sort contract. The tool doesn't touch
 * the SDK at all — it just reads from {@link SavedPrefabCatalog} — so we can exercise the
 * full happy path here with a real catalog rather than only the metadata surface.
 */
class ListSavedPrefabsToolTest {

    private static SavedPrefabCatalog.Entry entry(String id, String label, int rating,
                                                  List<String> tags, String savedAt) {
        BuildingSpec spec = new BuildingSpec(
                id,
                new BuildingSpec.Style(label, "desc " + label, List.of("rustic")),
                new BuildingSpec.Footprint(3, 3),
                3,
                new BuildingSpec.Walls("Rock_Stone", null),
                "Rock_Stone",
                new BuildingSpec.Roof(BuildingSpec.Shape.FLAT, "Rock_Stone", 0),
                List.of());
        return new SavedPrefabCatalog.Entry(
                id, spec.style(), 3, 3, 3, 30,
                tags, rating, List.of(),
                savedAt, "TestPlayer", "synthoverseer/" + id, "overseer", spec);
    }

    private static SavedPrefabCatalog seedCatalog(Path tmp) {
        SavedPrefabCatalog c = SavedPrefabCatalog.load(tmp);
        c.put(entry("alpha", "Late Victorian", 5, List.of("historical", "two_story"), "2026-05-01T10:00:00Z"));
        c.put(entry("beta", "Tudor Cottage", 4, List.of("rustic"), "2026-05-15T10:00:00Z"));
        c.put(entry("gamma", "Crude Outpost", 2, List.of("military", "rustic"), "2026-05-20T10:00:00Z"));
        return c;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> exec(ListSavedPrefabsTool tool, Map<String, Object> args) throws Exception {
        return (Map<String, Object>) Json.parse(tool.execute(null, args));
    }

    @Test
    void noArgsReturnsAllEntriesNewestFirst(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        Map<String, Object> result = exec(tool, Map.of());

        assertEquals(3, ((Number) result.get("total")).intValue());
        assertEquals(3, ((Number) result.get("matched")).intValue());

        List<?> entries = (List<?>) result.get("entries");
        assertEquals(3, entries.size());
        // Newest-first by saved_at.
        assertEquals("gamma", ((Map<?, ?>) entries.get(0)).get("id"));
        assertEquals("beta", ((Map<?, ?>) entries.get(1)).get("id"));
        assertEquals("alpha", ((Map<?, ?>) entries.get(2)).get("id"));
    }

    @Test
    void styleSubstringMatchesLabelAndDescription(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        Map<String, Object> result = exec(tool, Map.of("style_substring", "victorian"));

        assertEquals(1, ((Number) result.get("matched")).intValue());
        List<?> entries = (List<?>) result.get("entries");
        assertEquals("alpha", ((Map<?, ?>) entries.get(0)).get("id"));
    }

    @Test
    void styleSubstringIsCaseInsensitive(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        Map<String, Object> result = exec(tool, Map.of("style_substring", "TUDOR"));
        assertEquals(1, ((Number) result.get("matched")).intValue());
    }

    @Test
    void tagFilterMatchesExactlyOneTag(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        // "rustic" tag is on beta + gamma — but tag match is exact (case-insensitive equals),
        // not substring. So we get both.
        Map<String, Object> result = exec(tool, Map.of("tag", "rustic"));
        assertEquals(2, ((Number) result.get("matched")).intValue());
    }

    @Test
    void minRatingFiltersOutLowRated(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        Map<String, Object> result = exec(tool, Map.of("min_rating", 4));
        assertEquals(2, ((Number) result.get("matched")).intValue(),
                "min_rating=4 should drop the rating-2 entry");
    }

    @Test
    void filtersCompoundedAndCombined(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        Map<String, Object> result = exec(tool, Map.of(
                "tag", "rustic",
                "min_rating", 4));
        // beta matches (rustic + rating 4); gamma is rustic but rating 2.
        assertEquals(1, ((Number) result.get("matched")).intValue());
        List<?> entries = (List<?>) result.get("entries");
        assertEquals("beta", ((Map<?, ?>) entries.get(0)).get("id"));
    }

    @Test
    void limitCapsShown(@TempDir Path tmp) throws Exception {
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(seedCatalog(tmp));
        Map<String, Object> result = exec(tool, Map.of("limit", 1));
        assertEquals(3, ((Number) result.get("matched")).intValue(), "matched is the pre-limit count");
        assertEquals(1, ((Number) result.get("shown")).intValue(), "shown reflects the limit");
        assertEquals(1, ((List<?>) result.get("entries")).size());
    }

    @Test
    void emptyCatalogReturnsZeroTotal(@TempDir Path tmp) throws Exception {
        SavedPrefabCatalog empty = SavedPrefabCatalog.load(tmp);
        ListSavedPrefabsTool tool = new ListSavedPrefabsTool(empty);
        Map<String, Object> result = exec(tool, Map.of());
        assertEquals(0, ((Number) result.get("total")).intValue());
        assertEquals(0, ((Number) result.get("matched")).intValue());
        assertTrue(((List<?>) result.get("entries")).isEmpty());
    }
}
