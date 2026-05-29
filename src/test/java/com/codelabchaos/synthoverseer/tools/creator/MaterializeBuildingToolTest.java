package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link MaterializeBuildingTool}'s LLM-visible surface and the deterministic error
 * path that doesn't require a live Hytale runtime to hit. The happy path (spec compile →
 * BlockSelection.place → journal) is verified live via {@code /os propose ... → /os build it}
 * — too SDK-coupled to unit-test usefully without a heavy mock.
 *
 * <p>What this DOES pin:
 *
 * <ul>
 *   <li>Tool name + description stay stable so the LLM prompt cache doesn't churn.</li>
 *   <li>Description steers the LLM to call propose_building first.</li>
 *   <li>Parameter schema advertises optional {@code origin_x/y/z} only.</li>
 *   <li>Calling without a player context returns the structured {@code ok:false} envelope.</li>
 * </ul>
 */
class MaterializeBuildingToolTest {

    private final MaterializeBuildingTool tool =
            new MaterializeBuildingTool(new CurrentSpecStore(), new PlacementJournal());

    @Test
    void exposesStableToolName() {
        assertEquals("materialize_building", tool.name());
    }

    @Test
    void descriptionSteersLLMToProposeFirstAndExplainsOriginDefault() {
        String description = tool.description().toLowerCase();
        assertTrue(description.contains("propose_building"),
                "description must direct LLM to call propose_building first; got: " + description);
        assertTrue(description.contains("player's position") || description.contains("player position"),
                "description must explain the origin default; got: " + description);
        assertTrue(description.contains("undo"),
                "description must mention undoability for player reassurance; got: " + description);
    }

    @Test
    void parameterSchemaAdvertisesOptionalOriginXYZ() {
        String schema = tool.parameterSchemaJson();
        assertTrue(schema.contains("origin_x"), "schema should include origin_x; got: " + schema);
        assertTrue(schema.contains("origin_y"), "schema should include origin_y");
        assertTrue(schema.contains("origin_z"), "schema should include origin_z");
        // All three optional — empty required array means default to player position is the
        // intended call signature. If "required" ever lists any of the origin coords, the
        // LLM will start emitting bogus zeros for the others to satisfy schema.
        assertTrue(schema.contains("\"required\":[]"),
                "all origin coords must be optional; got: " + schema);
    }

    @Test
    void nullPlayerContextReturnsStructuredErrorEnvelope() throws Exception {
        ToolCallContext noPlayerContext = new ToolCallContext(null, null, null, null);

        String result = tool.execute(noPlayerContext, Map.of());

        @SuppressWarnings("unchecked")
        Map<String, Object> parsed = (Map<String, Object>) Json.parse(result);
        assertEquals(Boolean.FALSE, parsed.get("ok"),
                "no-player path should return ok:false; got: " + result);
        assertTrue(((String) parsed.get("error")).toLowerCase().contains("player"),
                "error should mention player; got: " + result);
    }
}
