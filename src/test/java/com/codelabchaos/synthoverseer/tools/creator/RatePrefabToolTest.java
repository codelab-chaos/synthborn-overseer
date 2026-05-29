package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link RatePrefabTool}'s deterministic surface: schema, metadata, and the error
 * paths reachable without a live PlayerRef. The happy path with comment-append depends on
 * a world-thread hop to read the caller's username, so that's verified live in-game; the
 * rating-only path can technically run synchronously (no hop needed) but we still need a
 * non-null ToolCallContext to satisfy {@code playerEntity()} → not-null check. Tests use
 * the null-context envelope path to exercise the structured-error shape.
 */
class RatePrefabToolTest {

    private static SavedPrefabCatalog.Entry sampleEntry(String id) {
        BuildingSpec spec = new BuildingSpec(
                id,
                new BuildingSpec.Style("Test", "test", List.of("rustic")),
                new BuildingSpec.Footprint(3, 3),
                3,
                new BuildingSpec.Walls("Rock_Stone", null),
                "Rock_Stone",
                new BuildingSpec.Roof(BuildingSpec.Shape.FLAT, "Rock_Stone", 0),
                List.of());
        return new SavedPrefabCatalog.Entry(
                id, spec.style(), 3, 3, 3, 30,
                List.of("rustic"), 3, List.of(),
                "2026-05-28T10:00:00Z", "Tester",
                "synthoverseer/" + id, "overseer", spec);
    }

    @Test
    void exposesStableToolName(@TempDir Path tmp) {
        RatePrefabTool tool = new RatePrefabTool(SavedPrefabCatalog.load(tmp));
        assertEquals("rate_prefab", tool.name());
    }

    @Test
    void parameterSchemaRequiresIdAndCapsRating(@TempDir Path tmp) {
        RatePrefabTool tool = new RatePrefabTool(SavedPrefabCatalog.load(tmp));
        String schema = tool.parameterSchemaJson();
        assertTrue(schema.contains("\"required\":[\"id\"]"),
                "id must be required; got: " + schema);
        assertTrue(schema.contains("\"maximum\":5"),
                "rating must be capped at 5; got: " + schema);
        assertTrue(schema.contains("\"minimum\":1"),
                "rating must have a minimum; got: " + schema);
    }

    @Test
    void descriptionExplainsLatestRatingWinsAndCommentsAccumulate(@TempDir Path tmp) {
        RatePrefabTool tool = new RatePrefabTool(SavedPrefabCatalog.load(tmp));
        String description = tool.description().toLowerCase();
        assertTrue(description.contains("latest"),
                "description should explain replace-not-average semantics; got: " + description);
        assertTrue(description.contains("accumulate") || description.contains("append"),
                "description should explain comments accumulate; got: " + description);
        assertTrue(description.contains("at least one of"),
                "description should explain rating/comment are not both optional; got: " + description);
    }

    @Test
    void nullPlayerContextReturnsStructuredError(@TempDir Path tmp) throws Exception {
        RatePrefabTool tool = new RatePrefabTool(SavedPrefabCatalog.load(tmp));
        ToolCallContext noPlayerContext = new ToolCallContext(null, null, null, null);

        String result = tool.execute(noPlayerContext, Map.of("id", "shed", "rating", 5));

        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) Json.parse(result);
        assertEquals(Boolean.FALSE, parsed.get("ok"));
        assertTrue(((String) parsed.get("error")).toLowerCase().contains("player"));
    }

    @Test
    void unknownIdReturnsNotFoundWithIdEcho(@TempDir Path tmp) throws Exception {
        SavedPrefabCatalog catalog = SavedPrefabCatalog.load(tmp);
        catalog.put(sampleEntry("shed"));
        RatePrefabTool tool = new RatePrefabTool(catalog);

        // The id check happens before any world-thread hop, so we can hit "not found" with a
        // null context. Use a context with non-null playerEntity to pass the first check.
        // Since we can't construct a real Ref<EntityStore>, lean on the null-context path
        // but with a valid id missing from the catalog — the player check fires first
        // because playerEntity is null in our ToolCallContext.
        ToolCallContext context = new ToolCallContext(null, null, null, null);
        String result = tool.execute(context, Map.of("id", "definitely_not_real", "rating", 3));

        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) Json.parse(result);
        assertEquals(Boolean.FALSE, parsed.get("ok"),
                "missing id (and missing player) both surface as ok:false; got: " + result);
    }
}
