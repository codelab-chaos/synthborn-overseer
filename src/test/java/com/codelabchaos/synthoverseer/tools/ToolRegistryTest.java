package com.codelabchaos.synthoverseer.tools;

import com.codelabchaos.synthoverseer.config.MapPropertyReader;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import org.junit.jupiter.api.Test;

import javax.annotation.Nonnull;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins the security contract of {@link ToolRegistry}: tools must be explicitly enabled,
 * disabled or unknown tools must surface as a polite error rather than executing anything,
 * and the wire format for the OpenAI {@code tools[]} array must omit disabled entries
 * entirely.
 */
class ToolRegistryTest {

    private static final class StubTool implements Tool {
        final String name;
        int calls = 0;

        StubTool(String name) { this.name = name; }

        @Override @Nonnull public String name() { return name; }
        @Override @Nonnull public String description() { return "stub " + name; }
        @Override @Nonnull public String parameterSchemaJson() { return "{\"type\":\"object\"}"; }

        @Override
        @Nonnull
        public String execute(@Nonnull ToolCallContext ctx, @Nonnull Map<String, Object> args) {
            calls++;
            return "ok " + name;
        }
    }

    private static OverseerConfig configWith(@Nonnull Map<String, String> props) {
        return OverseerConfig.load(new MapPropertyReader(props, Map.of()));
    }

    @Test
    void duplicateNamesRejectedAtConstruction() {
        assertThrows(IllegalStateException.class,
                () -> new ToolRegistry(List.of(new StubTool("a"), new StubTool("a"))));
    }

    @Test
    void explicitlyDisabled_omittedFromWire_refusedAtExecute() {
        // Tools default-enable now; opt-out is opt-IN to be silent. This test pins the explicit
        // disable path: setting enabled=false in config must hide the tool from the wire and
        // refuse execution.
        StubTool t = new StubTool("test_tool");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        OverseerConfig cfg = configWith(Map.of("overseer.tool.test_tool.enabled", "false"));

        // Wire: tool is hidden from the model entirely.
        assertEquals("[]", reg.toolsJsonForRequest(cfg));
        assertFalse(reg.hasEnabledTools(cfg));

        // Belt-and-suspenders: if the LLM somehow still tries to call it, we refuse and the
        // tool's execute() is NOT invoked.
        String result = reg.execute(cfg, "test_tool", "{}", null);
        assertTrue(result.toLowerCase().contains("disabled"),
                "disabled tool should refuse with 'disabled' in the message, got: " + result);
        assertEquals(0, t.calls, "disabled tool's execute() must not be invoked");
    }

    @Test
    void enabledByDefault_advertised_andCallable() {
        // Pin the new default-allow posture: a freshly registered tool with no config toggles
        // is visible on the wire and runs when called.
        StubTool t = new StubTool("default_on");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        OverseerConfig cfg = configWith(Map.of());

        assertTrue(reg.hasEnabledTools(cfg));
        String wire = reg.toolsJsonForRequest(cfg);
        assertTrue(wire.contains("\"name\":\"default_on\""), "expected default-enabled tool in wire: " + wire);

        String result = reg.execute(cfg, "default_on", "{}", null);
        assertEquals("ok default_on", result);
        assertEquals(1, t.calls);
    }

    @Test
    void globalDefaultOffHidesUnspecifiedTools() {
        StubTool t = new StubTool("training_subject");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        OverseerConfig cfg = configWith(Map.of("overseer.tool.default-enabled", "false"));

        assertFalse(reg.hasEnabledTools(cfg));
        assertEquals("[]", reg.toolsJsonForRequest(cfg));

        String result = reg.execute(cfg, "training_subject", "{}", null);
        assertTrue(result.toLowerCase().contains("disabled"), result);
        assertEquals(0, t.calls);
    }

    @Test
    void explicitEnableWorksWhenGlobalDefaultIsOff() {
        StubTool t = new StubTool("training_subject");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        OverseerConfig cfg = configWith(Map.of(
                "overseer.tool.default-enabled", "false",
                "overseer.tool.training_subject.enabled", "true"));

        assertTrue(reg.hasEnabledTools(cfg));
        assertTrue(reg.toolsJsonForRequest(cfg).contains("\"name\":\"training_subject\""));
        assertEquals("ok training_subject", reg.execute(cfg, "training_subject", "{}", null));
        assertEquals(1, t.calls);
    }

    @Test
    void enabledTool_advertised_andCallable() {
        StubTool t = new StubTool("my_tool");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        OverseerConfig cfg = configWith(Map.of("overseer.tool.my_tool.enabled", "true"));

        assertTrue(reg.hasEnabledTools(cfg));
        String wire = reg.toolsJsonForRequest(cfg);
        assertTrue(wire.contains("\"name\":\"my_tool\""), "expected name in wire JSON, got: " + wire);
        assertTrue(wire.contains("\"description\":\"stub my_tool\""), wire);

        String result = reg.execute(cfg, "my_tool", "{}", null);
        assertEquals("ok my_tool", result);
        assertEquals(1, t.calls);
    }

    @Test
    void unknownTool_surfacesError_notException() {
        ToolRegistry reg = new ToolRegistry(List.of());
        OverseerConfig cfg = configWith(Map.of());

        // Even with no registered tools, calling an unknown name returns a polite error string
        // — never throws. This is how the LLM sees a hallucinated tool: a tool-result message
        // explaining the mistake, conversation continues.
        String result = reg.execute(cfg, "nonexistent", "{}", null);
        assertTrue(result.toLowerCase().contains("no such tool"),
                "expected 'no such tool' in error, got: " + result);
    }

    @Test
    void malformedArgs_surfaceAsToolError_notException() {
        StubTool t = new StubTool("p");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        OverseerConfig cfg = configWith(Map.of("overseer.tool.p.enabled", "true"));

        String result = reg.execute(cfg, "p", "this is not json", null);
        assertTrue(result.toLowerCase().contains("not valid json")
                || result.toLowerCase().contains("expected"),
                "malformed args should surface a clear error, got: " + result);
        assertEquals(0, t.calls, "tool must not run with malformed args");
    }

    @Test
    void wireOmitsDisabledToolsButIncludesEnabled() {
        StubTool a = new StubTool("alpha");
        StubTool b = new StubTool("bravo");
        ToolRegistry reg = new ToolRegistry(List.of(a, b));
        // alpha rides the new default-allow; bravo is explicitly opted out.
        OverseerConfig cfg = configWith(Map.of("overseer.tool.bravo.enabled", "false"));

        String wire = reg.toolsJsonForRequest(cfg);
        assertTrue(wire.contains("\"name\":\"alpha\""), "alpha (default-enabled) must be in wire: " + wire);
        assertFalse(wire.contains("\"name\":\"bravo\""), "bravo (explicitly disabled) must NOT be in wire: " + wire);
    }

    @Test
    void allowlistFiltersAdvertisedToolsWithoutChangingConfigDefaults() {
        StubTool a = new StubTool("alpha");
        StubTool b = new StubTool("bravo");
        ToolRegistry reg = new ToolRegistry(List.of(a, b));
        OverseerConfig cfg = configWith(Map.of());

        String wire = reg.toolsJsonForRequest(cfg, java.util.Set.of("bravo"));
        assertFalse(wire.contains("\"name\":\"alpha\""), "alpha should be hidden by the request allowlist: " + wire);
        assertTrue(wire.contains("\"name\":\"bravo\""), "bravo should remain advertised: " + wire);
        assertTrue(reg.hasEnabledTools(cfg, java.util.Set.of("bravo")));
        assertFalse(reg.hasEnabledTools(cfg, java.util.Set.of("charlie")));
    }

    @Test
    void findReturnsRegisteredOrNull() {
        StubTool t = new StubTool("named");
        ToolRegistry reg = new ToolRegistry(List.of(t));
        assertNotNull(reg.find("named"));
        assertNull(reg.find("not-registered"));
    }
}
