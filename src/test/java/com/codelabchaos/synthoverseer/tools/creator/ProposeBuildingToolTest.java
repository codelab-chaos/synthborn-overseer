package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import com.codelabchaos.synthoverseer.tools.ToolCallContext;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins {@link ProposeBuildingTool}'s LLM-visible surface and the deterministic error path
 * that doesn't require a real Hytale runtime to hit. The full happy-path round-trip is
 * verified live via {@code /os} in overseer-test (Story 4.5 acceptance criterion) — the
 * world-thread hop to resolve the player UUID is too SDK-coupled to unit-test without a
 * heavy mock.
 *
 * <p>What this DOES pin:
 *
 * <ul>
 *   <li>Tool name + description stay stable so the LLM prompt cache doesn't churn.</li>
 *   <li>The parameter schema is the actual BuildingSpec v1 schema, not the fallback stub.</li>
 *   <li>Calling without a player context returns the structured {@code ok:false} envelope
 *       the LLM can recover from.</li>
 * </ul>
 */
class ProposeBuildingToolTest {

    private final ProposeBuildingTool tool = new ProposeBuildingTool(new CurrentSpecStore());

    @Test
    void exposesStableToolName() {
        assertEquals("propose_building", tool.name());
    }

    @Test
    void descriptionMentionsCriticalConstraintsAndNonPlacement() {
        String description = tool.description().toLowerCase();
        // These three concepts have to be in the description because the LLM relies on the
        // description (not the parameter schema's $description fields, which it largely
        // ignores) when deciding whether and how to call the tool.
        assertTrue(description.contains("does not place"),
                "description must clarify no blocks are placed; got: " + description);
        assertTrue(description.contains("list_block_roles"),
                "description should steer the LLM to the role catalog; got: " + description);
        assertTrue(description.contains("buildingspec"),
                "description should reference BuildingSpec; got: " + description);
    }

    @Test
    void parameterSchemaLoadsRealBuildingSpecNotFallbackStub() {
        String schema = tool.parameterSchemaJson();
        // The fallback stub when the resource fails to load is just {"type":"object"} — if we
        // see real schema fingerprints, the classpath load worked.
        assertTrue(schema.contains("vibe_tags"),
                "schema should be the real BuildingSpec v1 with vibe_tags enum; got: " + schema);
        assertTrue(schema.contains("footprint"),
                "schema should contain footprint object; got: " + schema);
        assertTrue(schema.contains("Late Victorian") || schema.contains("BuildingSpec"),
                "schema should retain its documentation markers");
        assertFalse(schema.equals("{\"type\":\"object\"}"),
                "schema should not be the fallback stub");
    }

    @Test
    void nullPlayerContextReturnsStructuredErrorEnvelope() throws Exception {
        // The pipeline can in principle dispatch a tool call without a player context (RCON,
        // console). propose_building requires a player because the spec is stored per-UUID;
        // it must reject cleanly with the ok:false envelope rather than throwing.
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
