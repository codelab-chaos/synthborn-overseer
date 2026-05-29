package com.codelabchaos.synthoverseer.tools.creator.village;

import com.codelabchaos.synthoverseer.llm.Json;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the wire-to-record conversion contract for {@link VillagePlanJson}. Same shape as
 * {@code BuildingSpecJsonTest} — round-trip, missing-field error paths, type coercion,
 * defaults applied when omitted.
 */
class VillagePlanJsonTest {

    private static final String VALID_HAMLET_JSON = """
            {
              "name": "eldermill",
              "intent": "small farming hamlet around a central well",
              "style_theme": {
                "label": "Late Medieval Wattle",
                "description": "Wattle-and-daub walls, thatched roofs, rough-hewn paths.",
                "vibe_tags": ["rustic", "agrarian"]
              },
              "anchor_position": [-145, 121, 158],
              "approximate_radius": 30,
              "central_feature": { "kind": "well", "prefab_ref": "synthoverseer/well_v1" },
              "buildings": [
                { "role": "main_house", "prefab_ref": "synthoverseer/cottage_v1", "near": "central", "facing": "central", "min_spacing": 8 },
                { "role": "barn",       "prefab_ref": "synthoverseer/barn_v1",    "near": "NE",      "min_spacing": 10 }
              ],
              "paths": { "kind": "auto", "block": "Rubble_Stone" }
            }
            """;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parse(String json) throws Exception {
        return (Map<String, Object>) Json.parse(json);
    }

    @Test
    void parsesValidHamletIntoTypedRecord() throws Exception {
        VillagePlan plan = VillagePlanJson.fromMap(parse(VALID_HAMLET_JSON));

        assertEquals("eldermill", plan.name());
        assertEquals("Late Medieval Wattle", plan.styleTheme().label());
        assertEquals(List.of("rustic", "agrarian"), plan.styleTheme().vibeTags());
        assertEquals(-145, plan.anchorPosition()[0]);
        assertEquals(30, plan.approximateRadius());

        assertNotNull(plan.centralFeature());
        assertEquals(VillagePlan.CentralKind.WELL, plan.centralFeature().kind());
        assertEquals("synthoverseer/well_v1", plan.centralFeature().prefabRef());

        assertEquals(2, plan.buildings().size());
        VillagePlan.Building barn = plan.buildings().get(1);
        assertEquals("barn", barn.role());
        assertEquals("NE", barn.near());
        // facing defaults to central when omitted in JSON
        assertEquals(VillagePlan.Facing.CENTRAL, barn.facing());
        assertEquals(10, barn.minSpacing());

        assertNotNull(plan.paths());
        assertEquals(VillagePlan.PathKind.AUTO, plan.paths().kind());
        assertEquals("Rubble_Stone", plan.paths().block());
    }

    @Test
    void facingDefaultsWhenOmitted() throws Exception {
        // Building without facing — should fall back to CENTRAL.
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "anchor_position":[0,64,0], "approximate_radius": 16,
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central"}] }
                """;
        VillagePlan plan = VillagePlanJson.fromMap(parse(json));
        assertEquals(VillagePlan.Facing.CENTRAL, plan.buildings().get(0).facing());
    }

    @Test
    void minSpacingDefaultsToFourWhenOmitted() throws Exception {
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "anchor_position":[0,64,0], "approximate_radius": 16,
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central"}] }
                """;
        VillagePlan plan = VillagePlanJson.fromMap(parse(json));
        assertEquals(VillagePlanJson.DEFAULT_MIN_SPACING,
                plan.buildings().get(0).minSpacing());
    }

    @Test
    void centralFeatureKindWellRequiresPrefabRef() throws Exception {
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "anchor_position":[0,64,0], "approximate_radius": 16,
                  "central_feature": {"kind": "well"},
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central"}] }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> VillagePlanJson.fromMap(parse(json)));
        assertTrue(e.getMessage().contains("/central_feature/prefab_ref"),
                "missing prefab_ref under non-none central_feature should be flagged; got: "
                        + e.getMessage());
    }

    @Test
    void centralFeatureNoneAllowsNoPrefabRef() throws Exception {
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "anchor_position":[0,64,0], "approximate_radius": 16,
                  "central_feature": {"kind": "none"},
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central"}] }
                """;
        VillagePlan plan = VillagePlanJson.fromMap(parse(json));
        assertNotNull(plan.centralFeature());
        assertTrue(plan.centralFeature().isNone());
        assertNull(plan.centralFeature().prefabRef());
    }

    @Test
    void pathsAutoRequiresBlock() throws Exception {
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "anchor_position":[0,64,0], "approximate_radius": 16,
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central"}],
                  "paths": {"kind": "auto"} }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> VillagePlanJson.fromMap(parse(json)));
        assertTrue(e.getMessage().contains("/paths/block"),
                "missing block under paths kind=auto should be flagged; got: " + e.getMessage());
    }

    @Test
    void unknownFacingIsRejected() throws Exception {
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "anchor_position":[0,64,0], "approximate_radius": 16,
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central","facing":"up"}] }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> VillagePlanJson.fromMap(parse(json)));
        assertTrue(e.getMessage().toLowerCase().contains("facing"),
                "bad facing should be flagged; got: " + e.getMessage());
    }

    @Test
    void missingAnchorPositionIsRejected() throws Exception {
        String json = """
                { "name": "x", "intent": "test test test",
                  "style_theme": {"label":"L","description":"d test","vibe_tags":["rustic"]},
                  "approximate_radius": 16,
                  "buildings": [{"role":"h","prefab_ref":"x/y","near":"central"}] }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> VillagePlanJson.fromMap(parse(json)));
        assertTrue(e.getMessage().contains("/anchor_position"),
                "missing anchor_position should be flagged; got: " + e.getMessage());
    }
}
