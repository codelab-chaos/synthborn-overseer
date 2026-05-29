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
 * Pins the BuildingSpec v1 schema contract (Story 4.1). The schema lives at
 * {@code synthoverseer/specs/building-spec.v1.json} on the classpath; this test loads it,
 * runs the hand-authored valid sample against it, and runs four deliberately-broken samples
 * against it to confirm each fails at the expected JSON Pointer.
 *
 * <p>Why this exists: Story 4.5 ({@code propose_building}) will feed this schema to the LLM
 * provider as the tool-call parameter spec. If we let the schema drift, every downstream
 * Creator-tier tool decays. This test is the cheap canary that keeps the contract honest.
 *
 * <p>Implementation notes:
 * <ul>
 *   <li>networknt's validator is test-only — see {@code build.gradle.kts}. v1 production code
 *       does not validate at runtime; the provider's tool-schema enforcement is the first
 *       line of defence.</li>
 *   <li>Sample files live under {@code src/test/resources/synthoverseer/specs/samples/}.
 *       One {@code valid-*.json} that must pass, four {@code invalid-*.json} that must each
 *       fail at the JSON Pointer named in the test.</li>
 * </ul>
 */
class BuildingSpecSchemaTest {

    private static final String SCHEMA_RESOURCE = "/synthoverseer/specs/building-spec.v1.json";
    private static final String SAMPLES_BASE = "/synthoverseer/specs/samples/";

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private JsonSchema loadSchema() {
        JsonSchemaFactory factory = JsonSchemaFactory.getInstance(SpecVersion.VersionFlag.V202012);
        InputStream in = BuildingSpecSchemaTest.class.getResourceAsStream(SCHEMA_RESOURCE);
        assertNotNull(in, "schema resource missing: " + SCHEMA_RESOURCE);
        SchemaValidatorsConfig config = new SchemaValidatorsConfig();
        config.setPathType(com.networknt.schema.PathType.JSON_POINTER);
        return factory.getSchema(in, config);
    }

    private JsonNode loadSample(String filename) {
        InputStream in = BuildingSpecSchemaTest.class.getResourceAsStream(SAMPLES_BASE + filename);
        assertNotNull(in, "sample resource missing: " + SAMPLES_BASE + filename);
        try {
            return MAPPER.readTree(in);
        } catch (Exception e) {
            fail("could not parse sample " + filename + ": " + e.getMessage());
            return null;
        }
    }

    @Test
    void validTudorShedSamplePasses() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("valid-tudor-shed.json"));
        assertTrue(errors.isEmpty(),
                "expected valid sample to pass; got errors: "
                        + errors.stream().map(ValidationMessage::getMessage).collect(Collectors.joining("; ")));
    }

    @Test
    void missingWallsPrimaryIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-missing-walls-primary.json"));
        assertHasErrorAt(errors, "/walls",
                "expected a validation error pointing at /walls (missing required 'primary')");
    }

    @Test
    void footprintOverHardCapIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-footprint-too-big.json"));
        assertHasErrorAt(errors, "/footprint/length",
                "expected a validation error pointing at /footprint/length (12 > maximum 7)");
    }

    @Test
    void unknownOpeningTypeIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-unknown-opening-type.json"));
        assertHasErrorAt(errors, "/openings/0/type",
                "expected a validation error pointing at /openings/0/type (unknown enum 'skylight')");
    }

    @Test
    void nonStringStyleLabelIsRejected() {
        Set<ValidationMessage> errors = loadSchema().validate(loadSample("invalid-non-string-style-label.json"));
        assertHasErrorAt(errors, "/style/label",
                "expected a validation error pointing at /style/label (number, not string)");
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
