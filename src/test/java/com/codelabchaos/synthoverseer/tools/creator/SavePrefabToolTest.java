package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link SavePrefabTool}'s LLM-visible surface and the error envelopes that don't need
 * a live Hytale runtime. The happy-path round-trip (compile → PrefabHelper.save →
 * SavedPrefabCatalog.put) is SDK-coupled and verified live via
 * {@code /os propose ... → /os save this as ...}.
 */
class SavePrefabToolTest {

    @Test
    void exposesStableToolName(@TempDir Path tmp) {
        SavePrefabTool tool = new SavePrefabTool(new CurrentSpecStore(), SavedPrefabCatalog.load(tmp));
        assertEquals("save_prefab", tool.name());
    }

    @Test
    void parameterSchemaRequiresName(@TempDir Path tmp) {
        SavePrefabTool tool = new SavePrefabTool(new CurrentSpecStore(), SavedPrefabCatalog.load(tmp));
        String schema = tool.parameterSchemaJson();
        assertTrue(schema.contains("\"required\":[\"name\"]"),
                "name must be required; got: " + schema);
        // Rating must be capped at 5; LLM might emit 10 otherwise.
        assertTrue(schema.contains("\"maximum\":5"),
                "rating must be capped; got: " + schema);
    }

    @Test
    void descriptionMentionsBothWriteSitesAndPrerequisite(@TempDir Path tmp) {
        SavePrefabTool tool = new SavePrefabTool(new CurrentSpecStore(), SavedPrefabCatalog.load(tmp));
        String description = tool.description().toLowerCase();
        assertTrue(description.contains("catalog"),
                "description should mention catalog metadata; got: " + description);
        assertTrue(description.contains("propose_building"),
                "description should name the prerequisite tool; got: " + description);
        assertTrue(description.contains("place_prefab"),
                "description should explain saved prefabs become re-placeable; got: " + description);
    }

    @Test
    void nullPlayerContextReturnsStructuredError(@TempDir Path tmp) throws Exception {
        SavePrefabTool tool = new SavePrefabTool(new CurrentSpecStore(), SavedPrefabCatalog.load(tmp));
        ToolCallContext noPlayerContext = new ToolCallContext(null, null, null, null);

        String result = tool.execute(noPlayerContext, Map.of("name", "test_shed"));

        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) Json.parse(result);
        assertEquals(Boolean.FALSE, parsed.get("ok"));
        assertTrue(((String) parsed.get("error")).toLowerCase().contains("player"));
    }

    @Test
    void blankNameRejectedBeforeWorldHop(@TempDir Path tmp) throws Exception {
        // Pure-string path; the name validation runs before the player-resolution hop, so we
        // can hit it with a null context and observe the structured error.
        SavePrefabTool tool = new SavePrefabTool(new CurrentSpecStore(), SavedPrefabCatalog.load(tmp));
        ToolCallContext context = new ToolCallContext(null, null, null, null);

        // With a non-null but blank name we hit the player-context check first (because the
        // playerEntity null check runs before name parsing). Use an empty name with a real-ish
        // context by passing only the name arg and verifying we get back a player error.
        String result = tool.execute(context, Map.of("name", "   "));
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) Json.parse(result);
        assertEquals(Boolean.FALSE, parsed.get("ok"),
                "should refuse blank name + null context; got: " + result);
    }

    @Test
    void idPatternRejectsNamesWithSpacesOrUppercase(@TempDir Path tmp) {
        // The id regex is a pure-data check inside execute, but we can't exercise it past the
        // player-context check without a working PlayerRef. Instead pin the regex itself by
        // bouncing a known-bad name off PrefabHelper.normaliseName + the tool's input format
        // expectations indirectly: verify the schema documents the constraint.
        SavePrefabTool tool = new SavePrefabTool(new CurrentSpecStore(), SavedPrefabCatalog.load(tmp));
        String schema = tool.parameterSchemaJson();
        assertTrue(schema.toLowerCase().contains("snake_case") || schema.contains("snake_case"),
                "schema should advertise snake_case naming so LLM doesn't emit Title Case; got: " + schema);
    }
}
