package com.codelabchaos.synthoverseer.tools.creator;

import com.codelabchaos.synthoverseer.llm.Json;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the LLM-facing wire contract of {@link ListBlockRolesTool} (Story 4.2): the result
 * is a parseable JSON object, every advertised role carries its block list + purpose hint,
 * narrowing to one role returns just that bucket, and unknown roles return a structured
 * error the LLM can recover from.
 *
 * <p>The tool's {@code execute} does not touch {@code ToolCallContext}, so the tests pass
 * {@code null} for the context — matches the {@code ToolRegistryTest} pattern for
 * context-less tool calls.
 */
class ListBlockRolesToolTest {

    private static final BlockRoleCatalog CATALOG = BlockRoleCatalog.load();
    private static final ListBlockRolesTool TOOL = new ListBlockRolesTool(CATALOG);

    @Test
    void noArgsReturnsEveryRoleWithBlocksAndPurpose() throws Exception {
        String json = TOOL.execute(null, Map.of());
        Map<String, Object> result = asObject(Json.parse(json));

        assertEquals(1, ((Number) result.get("version")).intValue());
        assertEquals(7, ((Number) result.get("role_count")).intValue(),
                "should advertise the 7 known structural roles");

        List<Object> roles = asList(result.get("roles"));
        assertEquals(7, roles.size());

        // Spot-check the first entry's shape: role name, purpose hint, blocks array.
        Map<String, Object> first = asObject(roles.get(0));
        assertNotNull(first.get("role"));
        assertNotNull(first.get("purpose"), "every advertised role should carry a purpose hint");
        assertTrue(((Number) first.get("count")).intValue() >= 1);
        assertTrue(asList(first.get("blocks")).size() >= 1);
    }

    @Test
    void singleRoleNarrowsToJustThatBucket() throws Exception {
        String json = TOOL.execute(null, Map.of("role", "wall_blocks"));
        Map<String, Object> result = asObject(Json.parse(json));

        List<Object> roles = asList(result.get("roles"));
        assertEquals(1, roles.size(), "narrowing should produce exactly one bucket entry");

        Map<String, Object> only = asObject(roles.get(0));
        assertEquals("wall_blocks", only.get("role"));
        List<Object> blocks = asList(only.get("blocks"));
        assertTrue(blocks.contains("Rock_Stone"),
                "wall bucket should still contain its staple ids when narrowed; got " + blocks);
    }

    @Test
    void wallBlocksPurposeMentionsVerticalWalls() throws Exception {
        // The purpose hint is the LLM's only structural cue when there's no broader prompt
        // context. If we ever rewrite it, the test catches it so we re-read the new phrasing
        // before shipping.
        String json = TOOL.execute(null, Map.of("role", "wall_blocks"));
        assertTrue(json.contains("Vertical wall material"),
                "wall_blocks purpose hint should describe vertical wall use; got: " + json);
    }

    @Test
    void fenceBlocksPurposeMentionsBoundaries() throws Exception {
        String json = TOOL.execute(null, Map.of("role", "fence_blocks"));
        assertTrue(json.contains("Low boundary material"),
                "fence_blocks purpose hint should describe boundary use; got: " + json);
    }

    @Test
    void unknownRoleReturnsStructuredErrorAndAvailableList() throws Exception {
        String json = TOOL.execute(null, Map.of("role", "bogus_blocks"));
        Map<String, Object> result = asObject(Json.parse(json));

        assertEquals("unknown role", result.get("error"));
        assertEquals("bogus_blocks", result.get("role"));

        List<Object> available = asList(result.get("available"));
        assertTrue(available.contains("wall_blocks"),
                "error response should list the real role names so the LLM can retry; got " + available);
    }

    @Test
    void roleNameIsCaseInsensitive() throws Exception {
        // Forgiving the LLM's casing churn: WALL_BLOCKS / Wall_Blocks / wall_blocks should
        // all hit the same bucket rather than each falling into the unknown-role error path.
        String json = TOOL.execute(null, Map.of("role", "WALL_BLOCKS"));
        Map<String, Object> result = asObject(Json.parse(json));
        List<Object> roles = asList(result.get("roles"));
        assertEquals(1, roles.size());
        assertEquals("wall_blocks", asObject(roles.get(0)).get("role"));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asObject(Object o) {
        assertTrue(o instanceof Map, "expected JSON object, got " + (o == null ? "null" : o.getClass()));
        return (Map<String, Object>) o;
    }

    @SuppressWarnings("unchecked")
    private static List<Object> asList(Object o) {
        assertTrue(o instanceof List, "expected JSON array, got " + (o == null ? "null" : o.getClass()));
        return (List<Object>) o;
    }
}
