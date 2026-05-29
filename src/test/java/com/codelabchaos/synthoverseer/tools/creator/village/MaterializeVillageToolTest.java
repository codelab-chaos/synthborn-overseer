package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link MaterializeVillageTool}'s LLM-visible surface. The happy-path round-trip
 * (terrain scan → compile → place → route) is verified via in-game smoke; this test pins
 * the metadata + structured error envelope.
 */
class MaterializeVillageToolTest {

    private final MaterializeVillageTool tool =
            new MaterializeVillageTool(new CurrentVillageStore(), new PlacementJournal());

    @Test
    void exposesStableToolName() {
        assertEquals("materialize_village", tool.name());
    }

    @Test
    void descriptionExplainsPreflightAndUndoStory() {
        String description = tool.description().toLowerCase();
        assertTrue(description.contains("pre-flight") || description.contains("preflight")
                        || description.contains("pre-flights"),
                "description should explain pre-flight semantics; got: " + description);
        assertTrue(description.contains("undo_last_placement"),
                "description should mention the undo recovery path; got: " + description);
        assertTrue(description.contains("propose_village"),
                "description should name the prerequisite; got: " + description);
    }

    @Test
    void parameterSchemaIsEmptyObjectOptional() {
        // No required args — defaults to current active village plan + player position.
        String schema = tool.parameterSchemaJson();
        assertTrue(schema.contains("\"required\":[]"),
                "schema should have empty required; got: " + schema);
    }

    @Test
    void nullPlayerContextReturnsStructuredError() throws Exception {
        ToolCallContext noPlayerContext = new ToolCallContext(null, null, null, null);
        String result = tool.execute(noPlayerContext, Map.of());
        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) Json.parse(result);
        assertEquals(Boolean.FALSE, parsed.get("ok"));
        assertTrue(((String) parsed.get("error")).toLowerCase().contains("player"));
    }
}
