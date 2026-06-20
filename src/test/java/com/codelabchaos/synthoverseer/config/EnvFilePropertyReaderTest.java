package com.codelabchaos.synthoverseer.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

class EnvFilePropertyReaderTest {

    @Test
    void missingFileLeavesReaderUnwrapped(@TempDir Path tmp) {
        PropertyReader base = MapPropertyReader.empty();
        PropertyReader reader = EnvFilePropertyReader.overlay(base, tmp.resolve(".env"));

        assertSame(base, reader);
    }

    @Test
    void readsDotenvValues(@TempDir Path tmp) throws IOException {
        Path env = tmp.resolve(".env");
        Files.writeString(env, """
                # comments ignored
                OVERSEER_LLM_BASE_URL=https://openrouter.ai/api/v1
                OVERSEER_LLM_MODEL="qwen/qwen3-coder-flash"
                OVERSEER_LLM_API_KEY='sk-test'
                export OVERSEER_LLM_TIMEOUT_MS=45000 # trailing comment
                """);

        PropertyReader reader = EnvFilePropertyReader.overlay(MapPropertyReader.empty(), env);

        assertEquals("https://openrouter.ai/api/v1", reader.getEnv(OverseerConfig.ENV_BASE_URL));
        assertEquals("qwen/qwen3-coder-flash", reader.getEnv(OverseerConfig.ENV_MODEL));
        assertEquals("sk-test", reader.getEnv(OverseerConfig.ENV_API_KEY));
        assertEquals("45000", reader.getEnv(OverseerConfig.ENV_TIMEOUT_MS));
    }

    @Test
    void realEnvBeatsDotenvAndSystemPropertyStillBeatsBoth(@TempDir Path tmp) throws IOException {
        Path env = tmp.resolve(".env");
        Files.writeString(env, """
                OVERSEER_LLM_MODEL=model-from-dotenv
                OVERSEER_LLM_BASE_URL=http://from-dotenv/v1
                """);
        PropertyReader reader = EnvFilePropertyReader.overlay(
                new MapPropertyReader(
                        Map.of(OverseerConfig.PROP_BASE_URL, "http://from-prop/v1"),
                        Map.of(OverseerConfig.ENV_MODEL, "model-from-env")),
                env);
        ConfigFileSource file = new ConfigFileSource() {
            @Override public String getString(String k) {
                return switch (k) {
                    case "llm.base-url" -> "http://from-file/v1";
                    case "llm.model" -> "model-from-file";
                    default -> null;
                };
            }
            @Override public Long getLong(String k) { return null; }
            @Override public Map<String, Boolean> contextOverrides() { return Map.of(); }
            @Override public Map<String, Boolean> toolOverrides() { return Map.of(); }
            @Override public java.util.List<String> getStringList(String k) { return java.util.List.of(); }
        };

        OverseerConfig cfg = OverseerConfig.load(reader, file);

        assertEquals("http://from-prop/v1", cfg.baseUrl());
        assertEquals("model-from-env", cfg.model());
    }

    @Test
    void invalidLinesAreIgnored(@TempDir Path tmp) throws IOException {
        Path env = tmp.resolve(".env");
        Files.writeString(env, """
                not a value
                1BAD=value
                GOOD=value
                """);

        PropertyReader reader = EnvFilePropertyReader.overlay(MapPropertyReader.empty(), env);

        assertNull(reader.getEnv("not a value"));
        assertNull(reader.getEnv("1BAD"));
        assertEquals("value", reader.getEnv("GOOD"));
    }
}
