package com.codelabchaos.synthoverseer.tools.creator;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.networknt.schema.JsonSchema;
import com.networknt.schema.JsonSchemaFactory;
import com.networknt.schema.SchemaValidatorsConfig;
import com.networknt.schema.SpecVersion;
import com.networknt.schema.ValidationMessage;
import org.junit.jupiter.api.Test;

import java.io.InputStream;
import java.util.Set;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Pins the VillagePlan v1 schema contract (Story 4.12). The schema lives at
 * {@code synthoverseer/specs/village-plan.v1.json} on the classpath; this test loads it,
 * runs the hand-authored valid sample against it, and runs four deliberately-broken
 * samples against it to confirm each fails at the expected JSON Pointer.
 *
 * <p>Why this exists: Story 4.16 ({@code propose_village}) will feed this schema to the LLM
 * provider as the tool-call parameter spec. If we let the schema drift, every downstream
 * village-tier tool decays. Same canary pattern as
 * {@link BuildingSpecSchemaTest} pinning BuildingSpec v1.
 *
 * <p>Implementation notes:
 * <ul>
 *   <li>Sample files live under {@code src/test/resources/synthoverseer/specs/samples/}.
 *       One {@code valid-wattle-hamlet.json} that must pass, four {@code invalid-village-*.json}
 *       that must each fail at the JSON Pointer named in the test.</li>
 *   <li>v1 production code does not validate at runtime; the provider's tool-schema
 *       enforcement is the first line of defence (same architecture as BuildingSpec).</li>
 * </ul>
 */
class VillagePlanSchemaTest {

    private static final String SCHEMA_RESOURCE = "/synthoverseer/specs/village-plan.v1.json";
    private static final String SAMPLES_BASE = "/synthoverseer/specs/samples/";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonSchema loadSchema() {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
        InputStream in = VillagePlanSchemaTest.class.getResourceAsStream(SCHEMA_RESOURCE);
        assertNotNull(in, "schema resource missing: " + SCHEMA_RESOURCE);
        SchemaValidatorsConfig config = new SchemaValidatorsConfig();
        config.setPathType(com.networknt.schema.PathType.JSON_POINTER);
        return factory.getSchema(in, config);
    }

    private JsonNode loadSample(String filename) {
        InputStream in = VillagePlanSchemaTest.class.getResourceAsStream(SAMPLES_BASE + filename);
        assertNotNull(in, "sample resource missing: " + SAMPLES_BASE + filename);
        try {
            return MAPPER.readTree(in);
        } catch (Exception e) {
            fail("could not parse sample " + filename + ": " + e.getMessage());
            return null;
        }
    }

    @Test
    void validWattleHamletSamplePasses() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("valid-wattle-hamlet.json"));
        assertTrue(errors.isEmpty(),
                "expected valid sample to pass; got errors: "
                        + errors.stream().map(ValidationMessage::getMessage).collect(Collectors.joining("; ")));
    }

    @Test
    void missingStyleThemeIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-village-missing-style-theme.json"));
        assertHasErrorAt(errors, "",
                "expected a validation error at root pointing to missing 'style_theme'");
    }

    @Test
    void tooManyBuildingsIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-village-too-many-buildings.json"));
        assertHasErrorAt(errors, "/buildings",
                "expected a validation error pointing at /buildings (11 > maxItems 10)");
    }

    @Test
    void badRolePatternIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-village-bad-role-pattern.json"));
        assertHasErrorAt(errors, "/buildings/0/role",
                "expected a validation error pointing at /buildings/0/role (TitleCase fails snake_case pattern)");
    }

    @Test
    void pathsAutoMissingBlockIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-village-paths-auto-missing-block.json"));
        assertHasErrorAt(errors, "/paths",
                "expected a validation error pointing at /paths (kind=auto requires block)");
    }

    private static void assertHasErrorAt(Set<ValidationMessage> errors, String jsonPointer, String message) {
        boolean hit = errors.stream().anyMatch(m -> {
            String path = m.getInstanceLocation() != null ? m.getInstanceLocation().toString() : "";
            return path.equals(jsonPointer);
        });
        assertTrue(hit, message + " — actual errors: "
                + errors.stream()
                    .map(m -> (m.getInstanceLocation() == null ? "?" : m.getInstanceLocation().toString())
                            + ": " + m.getMessage())
                    .collect(Collectors.joining(" | ")));
        assertEquals(false, errors.isEmpty(), "expected at least one error");
    }
}
