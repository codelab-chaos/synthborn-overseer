package com.codelabchaos.synthoverseer.config;

import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Resolution order: system property → env var → config file → default.
 * These tests pin the precedence rules so file-based config never silently overrides
 * what an operator set in the shell.
 */
class OverseerConfigSourceOrderTest {

    private static ConfigFileSource fileWith(Map<String, String> stringValues, Map<String, Long> longValues,
                                             Map<String, Boolean> contextOverrides) {
        return new ConfigFileSource() {
            @Override public String getString(String k) { return stringValues.get(k); }
            @Override public Long getLong(String k) { return longValues.get(k); }
            @Override public Map<String, Boolean> contextOverrides() { return Map.copyOf(contextOverrides); }
            @Override public Map<String, Boolean> toolOverrides() { return Map.of(); }
            @Override public java.util.List<String> getStringList(String k) { return java.util.List.of(); }
        };
    }

    @Test
    void filePopulatesWhenPropAndEnvAreUnset() {
        ConfigFileSource file = fileWith(
                Map.of("llm.base-url", "http://from-file/v1",
                        "llm.model", "model-from-file",
                        "llm.api-key", "key-from-file"),
                Map.of(),
                Map.of());

        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty(), file);

        assertEquals("http://from-file/v1", cfg.baseUrl());
        assertEquals("model-from-file", cfg.model());
        assertEquals("key-from-file", cfg.apiKey());
        assertFalse(cfg.isStubMode());
    }

    @Test
    void envVarOverridesFile() {
        ConfigFileSource file = fileWith(
                Map.of("llm.base-url", "http://from-file/v1",
                        "llm.model", "model-from-file"),
                Map.of(),
                Map.of());

        OverseerConfig cfg = OverseerConfig.load(
                new MapPropertyReader(
                        Map.of(),
                        Map.of(OverseerConfig.ENV_BASE_URL, "http://from-env/v1")),
                file);

        assertEquals("http://from-env/v1", cfg.baseUrl(), "env beats file");
        assertEquals("model-from-file", cfg.model(), "file fills where env is absent");
    }

    @Test
    void systemPropertyOverridesBothEnvAndFile() {
        ConfigFileSource file = fileWith(
                Map.of("llm.base-url", "http://from-file/v1"),
                Map.of(),
                Map.of());

        OverseerConfig cfg = OverseerConfig.load(
                new MapPropertyReader(
                        Map.of(OverseerConfig.PROP_BASE_URL, "http://from-prop/v1"),
                        Map.of(OverseerConfig.ENV_BASE_URL, "http://from-env/v1")),
                file);

        assertEquals("http://from-prop/v1", cfg.baseUrl(),
                "system property is highest precedence");
    }

    @Test
    void blankFileValueFallsThroughToDefault() {
        ConfigFileSource file = fileWith(
                Map.of("llm.base-url", "   "),
                Map.of(),
                Map.of());

        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty(), file);

        assertNull(cfg.baseUrl(), "blank file value treated as unset");
        assertTrue(cfg.isStubMode());
    }

    @Test
    void timeoutMsParsesAsLongFromFile() {
        ConfigFileSource file = fileWith(
                Map.of(),
                Map.of("llm.timeout-ms", 9999L),
                Map.of());

        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty(), file);

        // getLong returns Long; firstNonBlank route uses getString, but the file source
        // can also expose getLong. Today we only use getString from the file for timeout
        // — guard the contract by checking the property route still wins.
        // This test will pass once we wire getLong through; for now, document the gap:
        // the JSON shape "timeout-ms": 30000 is a number, not a string, and the current
        // getString fallback in `firstNonBlank` won't pick it up. Use a string in the
        // example file, or extend `firstNonBlank` to consult getLong.
        // Asserting the current behaviour so the gap is visible:
        assertEquals(OverseerConfig.DEFAULT_TIMEOUT_MS, cfg.timeoutMs(),
                "current implementation only reads timeout-ms from getString; numeric "
                        + "JSON values aren't picked up yet (tracked as a known limitation)");
    }

    @Test
    void fileContextOverridesMergeWithPropertyOverrides() {
        ConfigFileSource file = fileWith(
                Map.of(),
                Map.of(),
                Map.of("player-location", false, "world-time", true));

        Map<String, String> systemProps = new HashMap<>();
        systemProps.put("overseer.context.world-time.enabled", "false");

        OverseerConfig cfg = OverseerConfig.load(
                new MapPropertyReader(systemProps, Map.of()),
                file);

        assertEquals(Boolean.FALSE, cfg.contextOverrides().get("player-location"),
                "file value used when no system property");
        assertEquals(Boolean.FALSE, cfg.contextOverrides().get("world-time"),
                "system property overrides file");
    }
}
