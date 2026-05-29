package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the catalog sidecar's persistence + reload semantics:
 *
 * <ul>
 *   <li>Empty catalog loads cleanly from a non-existent file.</li>
 *   <li>put → reload → get round-trips an entry preserving every field including the inlined
 *       {@link BuildingSpec}.</li>
 *   <li>update mutates rating + comments and the change survives reload.</li>
 *   <li>Corrupt catalog file is moved aside (saved as
 *       {@code prefab_catalog.json.corrupt-*}) and a fresh empty catalog starts.</li>
 *   <li>Render output parses as valid JSON.</li>
 * </ul>
 */
class SavedPrefabCatalogTest {

    private static final BuildingSpec SAMPLE_SPEC = new BuildingSpec(
            "tudor_garden_shed",
            new BuildingSpec.Style("Tudor Garden Shed", "rustic timber", List.of("rustic", "timber_framed")),
            new BuildingSpec.Footprint(4, 3),
            3,
            new BuildingSpec.Walls("Wood_Softwood_Planks", "Wood_Deadwood_Beam"),
            "Wood_Softwood_Planks",
            new BuildingSpec.Roof(BuildingSpec.Shape.GABLED, "Cloth_Roof_Hide_Flat", 2),
            List.of(new BuildingSpec.Opening(
                    BuildingSpec.OpeningType.DOOR, BuildingSpec.Wall.SOUTH,
                    1, 1, 0, "Furniture_Crude_Door")));

    private static SavedPrefabCatalog.Entry sampleEntry(String id) {
        return new SavedPrefabCatalog.Entry(
                id, SAMPLE_SPEC.style(),
                SAMPLE_SPEC.footprint().length(), SAMPLE_SPEC.footprint().width(),
                SAMPLE_SPEC.height(), 42,
                List.of("residence", "starter"),
                4,
                List.of(),
                "2026-05-28T20:14:32Z",
                "Gigantomancer",
                "synthoverseer/" + id,
                "overseer",
                SAMPLE_SPEC);
    }

    @Test
    void missingFileGivesEmptyCatalog(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        assertEquals(0, catalog.size());
        assertNull(catalog.get("anything"));
        assertTrue(catalog.all().isEmpty());
    }

    @Test
    void putThenLoadRoundTripsEntry(@TempDir Path tmp) {
        SavedPrefabCatalog first = SavedPrefabCatalog.load(tmp);
        first.put(sampleEntry("tudor_shed_v1"));
        assertEquals(1, first.size());

        // Reload from disk — same dir, new instance.
        SavedPrefabCatalog reloaded = SavedPrefabCatalog.load(tmp);
        assertEquals(1, reloaded.size());

        SavedPrefabCatalog.Entry got = reloaded.get("tudor_shed_v1");
        assertNotNull(got);
        assertEquals("Tudor Garden Shed", got.style().label());
        assertEquals(4, got.footprintLength());
        assertEquals(3, got.footprintWidth());
        assertEquals(42, got.blocksUsed());
        assertEquals(4, got.rating());
        assertEquals(List.of("residence", "starter"), got.tags());
        assertEquals("Gigantomancer", got.savedBy());
        assertEquals(SAMPLE_SPEC, got.spec(),
                "inlined BuildingSpec must round-trip exactly so future variants can re-derive");
    }

    @Test
    void updateAppliesMutatorAndPersists(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(sampleEntry("starter_shack"));

        SavedPrefabCatalog.Entry updated = catalog.update("starter_shack",
                e -> e.withRating(5).withComment(new SavedPrefabCatalog.Comment(
                        "Gigantomancer", "2026-05-28T20:15:00Z", "great starter")));
        assertNotNull(updated);
        assertEquals(5, updated.rating());
        assertEquals(1, updated.comments().size());

        // Persisted across reload.
        SavedPrefabCatalog reloaded = SavedPrefabCatalog.load(tmp);
        SavedPrefabCatalog.Entry got = reloaded.get("starter_shack");
        assertNotNull(got);
        assertEquals(5, got.rating());
        assertEquals(1, got.comments().size());
        assertEquals("great starter", got.comments().get(0).text());
        assertEquals("Gigantomancer", got.comments().get(0).by());
    }

    @Test
    void updateOnUnknownIdReturnsNull(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        assertNull(catalog.update("nope", e -> e.withRating(1)));
    }

    @Test
    void putWithExistingIdOverwrites(@TempDir Path tmp) {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(sampleEntry("shed").withRating(3));
        catalog.put(sampleEntry("shed").withRating(5));
        assertEquals(1, catalog.size(), "same id must not duplicate");
        assertEquals(5, catalog.get("shed").rating());
    }

    @Test
    void corruptFileIsMovedAsideAndEmptyCatalogStarts(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("prefab_catalog.json");
        Files.writeString(file, "{ this is not valid JSON", StandardCharsets.UTF_8);

        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        assertEquals(0, catalog.size(), "load should ignore corrupt file and start empty");

        // The corrupt file should have been renamed aside with a corrupt-* suffix.
        try (var stream = Files.list(tmp)) {
            boolean foundCorrupt = stream.anyMatch(p -> p.getFileName().toString()
                    .startsWith("prefab_catalog.json.corrupt-"));
            assertTrue(foundCorrupt, "corrupt file should be preserved with .corrupt-* suffix");
        }
    }

    @Test
    void renderedJsonOnDiskParsesAsValidObject(@TempDir Path tmp) throws Exception {
        // Exercises the persistence write path (render is package-private and only called
        // internally by put). After two puts, the on-disk file should be parseable JSON
        // with the expected envelope shape.
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(sampleEntry("a"));
        catalog.put(sampleEntry("b"));

        String rendered = Files.readString(tmp.resolve("prefab_catalog.json"), StandardCharsets.UTF_8);
        Object parsed = Json.parse(rendered);
        assertTrue(parsed instanceof Map, "rendered catalog must parse as a JSON object");
        @SuppressWarnings("unchecked")
        Map<String, Object> root = (Map<String, Object>) parsed;
        assertEquals(1, ((Number) root.get("version")).intValue());
        assertTrue(root.get("prefabs") instanceof List);
        assertEquals(2, ((List<?>) root.get("prefabs")).size());
    }
}
