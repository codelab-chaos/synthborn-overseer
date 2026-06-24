package com.codelabchaos.synthoverseer.config;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class OverseerConfigTest {

    @Test
    void emptyReaderProducesStubModeWithDefaults() {
        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty());

        assertTrue(cfg.isStubMode(), "no base-url or model → stub");
        assertNull(cfg.baseUrl());
        assertEquals("", cfg.apiKey());
        assertNull(cfg.model());
        assertEquals(OverseerConfig.DEFAULT_TIMEOUT_MS, cfg.timeoutMs());
        assertEquals("", cfg.activeProfile());
        assertTrue(cfg.toolDefaultEnabled());
        assertTrue(cfg.contextOverrides().isEmpty());
    }

    @Test
    void providerRoutingDefaultsToNoPinningAndFallbacksAllowed() {
        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty());
        assertTrue(cfg.providerOrder().isEmpty(), "no pinning by default");
        assertTrue(cfg.allowFallbacks(), "OpenRouter default is fallbacks allowed");
    }

    @Test
    void providerRoutingParsesFromSystemProperties() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_PROVIDER_ORDER, " Alibaba , SiliconFlow ",
                        OverseerConfig.PROP_ALLOW_FALLBACKS, "false"),
                Map.of()));

        assertEquals(java.util.List.of("Alibaba", "SiliconFlow"), cfg.providerOrder(),
                "comma-separated order is trimmed into a clean list");
        assertFalse(cfg.allowFallbacks());
    }

    @Test
    void execProtectedHeadsDefaultAndPropertyOverride() {
        OverseerConfig defaults = OverseerConfig.load(MapPropertyReader.empty());
        assertEquals(OverseerConfig.DEFAULT_EXEC_PROTECTED_HEADS, defaults.execProtectedHeads());

        OverseerConfig custom = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_EXEC_PROTECTED_HEADS, " foo , bar-* "),
                Map.of()));
        assertEquals(java.util.List.of("foo", "bar-*"), custom.execProtectedHeads());
    }

    @Test
    void systemPropertyTakesPrecedenceOverEnvVar() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_BASE_URL, "http://prop:1234/v1"),
                Map.of(OverseerConfig.ENV_BASE_URL, "http://env:5678/v1")));

        assertEquals("http://prop:1234/v1", cfg.baseUrl());
    }

    @Test
    void envVarFillsWhenSystemPropertyAbsent() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(),
                Map.of(
                        OverseerConfig.ENV_BASE_URL, "http://env:5678/v1",
                        OverseerConfig.ENV_MODEL, "kokoro-v1",
                        OverseerConfig.ENV_API_KEY, "sk-test")));

        assertEquals("http://env:5678/v1", cfg.baseUrl());
        assertEquals("kokoro-v1", cfg.model());
        assertEquals("sk-test", cfg.apiKey());
        assertFalse(cfg.isStubMode(), "base-url + model present → live mode");
    }

    @Test
    void blankValuesAreTreatedAsUnset() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(
                        OverseerConfig.PROP_BASE_URL, "   ",
                        OverseerConfig.PROP_MODEL, ""),
                Map.of(
                        OverseerConfig.ENV_BASE_URL, "http://env/v1",
                        OverseerConfig.ENV_MODEL, "fallback-model")));

        assertEquals("http://env/v1", cfg.baseUrl(), "blank prop falls through to env");
        assertEquals("fallback-model", cfg.model());
    }

    @Test
    void liveModeRequiresBothBaseUrlAndModel() {
        OverseerConfig urlOnly = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_BASE_URL, "http://x/v1"),
                Map.of()));
        OverseerConfig modelOnly = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_MODEL, "m"),
                Map.of()));

        assertTrue(urlOnly.isStubMode(), "base-url alone is not enough");
        assertTrue(modelOnly.isStubMode(), "model alone is not enough");
    }

    @Test
    void timeoutParsesAndIgnoresInvalidValues() {
        OverseerConfig valid = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_TIMEOUT_MS, "5000"),
                Map.of()));
        assertEquals(5000L, valid.timeoutMs());

        OverseerConfig bogus = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_TIMEOUT_MS, "not-a-number"),
                Map.of()));
        assertEquals(OverseerConfig.DEFAULT_TIMEOUT_MS, bogus.timeoutMs(),
                "non-numeric falls back to default rather than crashing");

        OverseerConfig negative = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_TIMEOUT_MS, "-5"),
                Map.of()));
        assertEquals(OverseerConfig.DEFAULT_TIMEOUT_MS, negative.timeoutMs(),
                "non-positive falls back to default");
    }

    @Test
    void contextOverridesParsedFromSystemProperties() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(
                        "overseer.context.player-location.enabled", "true",
                        "overseer.context.nearby-entities.enabled", "false",
                        "overseer.context.malformed", "true"),       // missing .enabled suffix, ignored
                Map.of()));

        assertEquals(Map.of(
                "player-location", true,
                "nearby-entities", false), cfg.contextOverrides());
    }

    @Test
    void isContextProviderEnabledHonoursOverrideAndDefault() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of("overseer.context.nearby-entities.enabled", "false"),
                Map.of()));

        assertFalse(cfg.isContextProviderEnabled("nearby-entities", true),
                "explicit override beats default");
        assertTrue(cfg.isContextProviderEnabled("unset-provider", true),
                "absent override returns supplied default");
        assertFalse(cfg.isContextProviderEnabled("another-unset", false),
                "absent override returns supplied default (off case)");
    }

    @Test
    void selectedProfilePopulatesToolOverridesAndTopLevelToolWins() {
        ConfigFileSource file = new ConfigFileSource() {
            @Override public String getString(String k) {
                return "active-profile".equals(k) ? "creator" : null;
            }
            @Override public Long getLong(String k) { return null; }
            @Override public Map<String, Boolean> contextOverrides() { return Map.of(); }
            @Override public Map<String, Boolean> toolOverrides() {
                return Map.of("clear_highlight", false);
            }
            @Override public Map<String, Boolean> profileToolOverrides(String profileName) {
                if (!"creator".equals(profileName)) return Map.of();
                return Map.of(
                        "highlight_volume", true,
                        "clear_highlight", true);
            }
            @Override public java.util.List<String> getStringList(String k) { return java.util.List.of(); }
        };

        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty(), file);

        assertEquals("creator", cfg.activeProfile());
        assertTrue(cfg.isToolEnabled("highlight_volume", false));
        assertFalse(cfg.isToolEnabled("clear_highlight", true),
                "explicit top-level tool override beats the profile bundle");
    }

    @Test
    void toolDefaultEnabledCanDisableUnspecifiedTools() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(OverseerConfig.PROP_TOOL_DEFAULT_ENABLED, "false"),
                Map.of()));

        assertFalse(cfg.toolDefaultEnabled());
        assertFalse(cfg.isToolEnabled("query_surroundings", true),
                "global tool default false turns default-on tools into explicit opt-in");
        assertFalse(cfg.isToolEnabled("high_risk_default_off", false));
    }

    @Test
    void explicitToolOverrideBeatsGlobalToolDefault() {
        OverseerConfig cfg = OverseerConfig.load(new MapPropertyReader(
                Map.of(
                        OverseerConfig.PROP_TOOL_DEFAULT_ENABLED, "false",
                        "overseer.tool.query_surroundings.enabled", "true"),
                Map.of()));

        assertFalse(cfg.toolDefaultEnabled());
        assertTrue(cfg.isToolEnabled("query_surroundings", true),
                "explicit per-tool true re-enables only that tool in training mode");
        assertFalse(cfg.isToolEnabled("scan_terrain", true));
    }

    @Test
    void contextOverridesMapIsImmutable() {
        OverseerConfig cfg = OverseerConfig.load(MapPropertyReader.empty());
        assertThrows(UnsupportedOperationException.class,
                () -> cfg.contextOverrides().put("x", true));
    }

    private static <T extends Throwable> T assertThrows(Class<T> expected, Runnable r) {
        return org.junit.jupiter.api.Assertions.assertThrows(expected, r::run);
    }
}
