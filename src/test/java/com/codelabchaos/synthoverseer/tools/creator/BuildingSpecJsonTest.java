package com.codelabchaos.synthoverseer.tools.creator;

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
 * Pins the wire-to-record conversion contract for {@link BuildingSpecJson}. The LLM's
 * tool-call args land in this layer as a {@code Map<String, Object>}; if conversion drifts,
 * every Creator-tier tool decays silently. Tests cover:
 *
 * <ul>
 *   <li>Round-trip: parse → toJson → parse produces an equivalent record.</li>
 *   <li>Each required field's absence surfaces with the correct JSON-Pointer-style path.</li>
 *   <li>Type mismatches (string where integer expected, etc.) surface cleanly.</li>
 *   <li>Unknown enum values get a structured rejection naming the offending field.</li>
 *   <li>Optional fields fall back to documented defaults (e.g. {@code opening.size = 1}).</li>
 * </ul>
 */
class BuildingSpecJsonTest {

    private static final String VALID_SHED_JSON = """
            {
              "name": "tudor_garden_shed",
              "style": {
                "label": "Tudor Garden Shed",
                "description": "Whitewashed shed with timber framing.",
                "vibe_tags": ["rustic", "timber_framed"]
              },
              "footprint": { "length": 4, "width": 3 },
              "height": 3,
              "walls": { "primary": "Wood_Softwood_Planks", "accent": "Wood_Deadwood_Beam" },
              "floor": "Wood_Softwood_Planks",
              "roof": {
                "shape": "gabled",
                "block": "Cloth_Roof_Hide_Flat",
                "pitch_blocks": 2
              },
              "openings": [
                { "type": "door",   "wall": "south", "offset": 1, "size": 1, "y_from_floor": 0, "block": "Furniture_Crude_Door" },
                { "type": "window", "wall": "east",  "offset": 1, "size": 1, "y_from_floor": 1, "block": "Furniture_Village_Window" }
              ]
            }
            """;

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseValid() throws Exception {
        return (Map<String, Object>) Json.parse(VALID_SHED_JSON);
    }

    @Test
    void parsesValidShedIntoTypedRecord() throws Exception {
        BuildingSpec spec = BuildingSpecJson.fromMap(parseValid());

        assertEquals("tudor_garden_shed", spec.name());
        assertEquals("Tudor Garden Shed", spec.style().label());
        assertEquals(List.of("rustic", "timber_framed"), spec.style().vibeTags());
        assertEquals(4, spec.footprint().length());
        assertEquals(3, spec.footprint().width());
        assertEquals(3, spec.height());
        assertEquals("Wood_Softwood_Planks", spec.walls().primary());
        assertEquals("Wood_Deadwood_Beam", spec.walls().accent());
        assertEquals(BuildingSpec.Shape.GABLED, spec.roof().shape());
        assertEquals(2, spec.roof().pitchBlocks());
        assertEquals(2, spec.openings().size());
        assertEquals(BuildingSpec.OpeningType.DOOR, spec.openings().get(0).type());
        assertEquals(BuildingSpec.Wall.SOUTH, spec.openings().get(0).wall());
    }

    @Test
    @SuppressWarnings("unchecked")
    void parseToJsonRoundTripsExactly() throws Exception {
        BuildingSpec parsed = BuildingSpecJson.fromMap(parseValid());
        String emitted = BuildingSpecJson.toJson(parsed);

        Map<String, Object> reParsed = (Map<String, Object>) Json.parse(emitted);
        BuildingSpec roundTripped = BuildingSpecJson.fromMap(reParsed);

        assertEquals(parsed, roundTripped,
                "round-trip parse → toJson → parse must produce an equal record");
    }

    @Test
    void missingTopLevelRequiredFieldNamesFieldPath() {
        // walls.primary is the schema's canonical "this can't be missing" required field.
        String json = """
                {
                  "name": "x",
                  "style": { "label": "L", "description": "D", "vibe_tags": ["rustic"] },
                  "footprint": { "length": 2, "width": 2 },
                  "height": 2,
                  "walls": { },
                  "floor": "Rock_Stone",
                  "roof": { "shape": "flat", "block": "Rock_Stone" },
                  "openings": []
                }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BuildingSpecJson.fromMap(asMap(json)));
        assertTrue(e.getMessage().contains("/walls/primary"),
                "missing walls.primary should be flagged at /walls/primary; got: " + e.getMessage());
    }

    @Test
    void wrongTypeForIntegerFieldIsRejected() {
        // footprint.length as a string instead of a number — schema would reject; converter
        // must too so a bad LLM emit doesn't silently coerce.
        String json = """
                {
                  "name": "x",
                  "style": { "label": "L", "description": "D", "vibe_tags": ["rustic"] },
                  "footprint": { "length": "four", "width": 3 },
                  "height": 3,
                  "walls": { "primary": "Rock_Stone" },
                  "floor": "Rock_Stone",
                  "roof": { "shape": "flat", "block": "Rock_Stone" },
                  "openings": []
                }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BuildingSpecJson.fromMap(asMap(json)));
        assertTrue(e.getMessage().contains("/footprint/length"),
                "wrong-type footprint.length should be flagged at /footprint/length; got: " + e.getMessage());
    }

    @Test
    void unknownEnumValueForOpeningTypeIsRejected() {
        String json = """
                {
                  "name": "x",
                  "style": { "label": "L", "description": "D", "vibe_tags": ["rustic"] },
                  "footprint": { "length": 3, "width": 3 },
                  "height": 3,
                  "walls": { "primary": "Rock_Stone" },
                  "floor": "Rock_Stone",
                  "roof": { "shape": "flat", "block": "Rock_Stone" },
                  "openings": [
                    { "type": "skylight", "wall": "south", "offset": 1, "block": "Glass_Skylight" }
                  ]
                }
                """;
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> BuildingSpecJson.fromMap(asMap(json)));
        assertTrue(e.getMessage().contains("/openings/0/type"),
                "bad opening.type should be flagged at /openings/0/type; got: " + e.getMessage());
        assertTrue(e.getMessage().contains("door|window"),
                "error should list the legal enum values; got: " + e.getMessage());
    }

    @Test
    void missingOpeningsArrayDefaultsToEmptyList() {
        // openings is optional in the schema (no `required`). Converter must accept its
        // absence rather than throwing — a building can have no openings.
        String json = """
                {
                  "name": "windowless",
                  "style": { "label": "L", "description": "D", "vibe_tags": ["rustic"] },
                  "footprint": { "length": 2, "width": 2 },
                  "height": 2,
                  "walls": { "primary": "Rock_Stone" },
                  "floor": "Rock_Stone",
                  "roof": { "shape": "flat", "block": "Rock_Stone" }
                }
                """;
        BuildingSpec spec = BuildingSpecJson.fromMap(asMap(json));
        assertNotNull(spec.openings());
        assertTrue(spec.openings().isEmpty(), "openings should default to empty list when absent");
    }

    @Test
    void missingOpeningSizeDefaultsToOne() {
        // Schema default — converter must not require it from the LLM.
        String json = """
                {
                  "name": "x",
                  "style": { "label": "L", "description": "D", "vibe_tags": ["rustic"] },
                  "footprint": { "length": 3, "width": 3 },
                  "height": 3,
                  "walls": { "primary": "Rock_Stone" },
                  "floor": "Rock_Stone",
                  "roof": { "shape": "flat", "block": "Rock_Stone" },
                  "openings": [
                    { "type": "window", "wall": "south", "offset": 1, "block": "Furniture_Village_Window" }
                  ]
                }
                """;
        BuildingSpec spec = BuildingSpecJson.fromMap(asMap(json));
        assertEquals(1, spec.openings().get(0).size(), "opening.size should default to 1 when omitted");
    }

    @Test
    void missingAccentLeavesWallsAccentNull() {
        String json = """
                {
                  "name": "x",
                  "style": { "label": "L", "description": "D", "vibe_tags": ["rustic"] },
                  "footprint": { "length": 2, "width": 2 },
                  "height": 2,
                  "walls": { "primary": "Rock_Stone" },
                  "floor": "Rock_Stone",
                  "roof": { "shape": "flat", "block": "Rock_Stone" },
                  "openings": []
                }
                """;
        BuildingSpec spec = BuildingSpecJson.fromMap(asMap(json));
        assertNull(spec.walls().accent(), "walls.accent is optional and should be null when omitted");
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> asMap(String json) {
        try {
            return (Map<String, Object>) Json.parse(json);
        } catch (Exception e) {
            throw new RuntimeException("fixture is not valid JSON", e);
        }
    }
}
