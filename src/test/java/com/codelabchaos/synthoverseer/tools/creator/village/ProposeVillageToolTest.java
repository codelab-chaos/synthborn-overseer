package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link ProposeVillageTool}'s LLM-visible surface. The happy-path round-trip
 * (deserialise + store) is verified via in-game {@code /os propose a Tudor hamlet here}
 * — the world-thread hop for player UUID is SDK-coupled.
 */
class ProposeVillageToolTest {

    private final ProposeVillageTool tool = new ProposeVillageTool(new CurrentVillageStore());

    @Test
    void exposesStableToolName() {
        assertEquals("propose_village", tool.name());
    }

    @Test
    void descriptionExplainsConstraintsAndPrerequisites() {
        String description = tool.description().toLowerCase();
        assertTrue(description.contains("does not place"),
                "description must clarify no blocks placed; got: " + description);
        assertTrue(description.contains("materialize_village"),
                "description should name the materialization tool; got: " + description);
        assertTrue(description.contains("scan_terrain"),
                "description should steer to scan_terrain for anchor verification");
        assertTrue(description.contains("10"),
                "description should mention the 10-building cap");
    }

    @Test
    void parameterSchemaIsRealVillagePlanNotStub() {
        String schema = tool.parameterSchemaJson();
        // The fallback stub is {"type":"object"} — real schema has these markers.
        assertTrue(schema.contains("vibe_tags"),
                "schema should be the real VillagePlan v1; got: " + schema);
        assertTrue(schema.contains("approximate_radius"),
                "schema should expose approximate_radius");
        assertTrue(schema.contains("central_feature"),
                "schema should include central_feature");
        assertFalse(schema.equals("{\"type\":\"object\"}"),
                "schema should not be the fallback stub");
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
