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
import static org.junit.jupiter.api.Assertions.assertTrue;

class JsonConfigFileSourceTest {

    @Test
    void missingFileReturnsEmptySource() {
        ConfigFileSource src = JsonConfigFileSource.fromPath(Path.of("/no/such/file.json"));
        assertSame(ConfigFileSource.EMPTY, src);
    }

    @Test
    void emptyJsonObjectProducesNoValues(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("c.json");
        Files.writeString(file, "{}");
        ConfigFileSource src = JsonConfigFileSource.fromPath(file);

        assertNull(src.getString("llm.base-url"));
        assertNull(src.getLong("llm.timeout-ms"));
        assertTrue(src.contextOverrides().isEmpty());
    }

    @Test
    void readsLlmFieldsByDottedKey(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("c.json");
        Files.writeString(file, """
                {
                  "llm": {
                    "base-url": "http://localhost:1234/v1",
                    "model": "test-model",
                    "api-key": "sk-test",
                    "timeout-ms": 12345
                  }
                }
                """);
        ConfigFileSource src = JsonConfigFileSource.fromPath(file);

        assertEquals("http://localhost:1234/v1", src.getString("llm.base-url"));
        assertEquals("test-model", src.getString("llm.model"));
        assertEquals("sk-test", src.getString("llm.api-key"));
        assertEquals(12345L, src.getLong("llm.timeout-ms"));
    }

    @Test
    void contextOverridesAreReadFromSubObjects(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("c.json");
        Files.writeString(file, """
                {
                  "context": {
                    "player-location": { "enabled": true },
                    "world-time":      { "enabled": false },
                    "malformed":       "not-an-object"
                  }
                }
                """);
        ConfigFileSource src = JsonConfigFileSource.fromPath(file);

        Map<String, Boolean> overrides = src.contextOverrides();
        assertEquals(Boolean.TRUE, overrides.get("player-location"));
        assertEquals(Boolean.FALSE, overrides.get("world-time"));
        assertEquals(2, overrides.size(), "malformed entries silently dropped, not exploded");
    }

    @Test
    void profileToolOverridesAreReadFromNamedProfile(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("c.json");
        Files.writeString(file, """
                {
                  "profiles": {
                    "creator": {
                      "tool": {
                        "highlight_volume": { "enabled": true },
                        "clear_highlight": false,
                        "malformed": "not-an-object"
                      }
                    }
                  }
                }
                """);
        ConfigFileSource src = JsonConfigFileSource.fromPath(file);

        Map<String, Boolean> overrides = src.profileToolOverrides("creator");
        assertEquals(Boolean.TRUE, overrides.get("highlight_volume"));
        assertEquals(Boolean.FALSE, overrides.get("clear_highlight"));
        assertEquals(2, overrides.size(), "malformed entries silently dropped, not exploded");
        assertTrue(src.profileToolOverrides("builder").isEmpty());
    }

    @Test
    void toolDefaultEnabledCanBeReadFromToolsNamespace(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("c.json");
        Files.writeString(file, """
                {
                  "tools": {
                    "default-enabled": false
                  }
                }
                """);
        ConfigFileSource src = JsonConfigFileSource.fromPath(file);

        assertEquals(Boolean.FALSE, src.getBoolean("tools.default-enabled"));
    }

    @Test
    void malformedJsonYieldsEmptySourceRatherThanCrash(@TempDir Path tmp) throws IOException {
        Path file = tmp.resolve("c.json");
        Files.writeString(file, "{ this is : not json");
        ConfigFileSource src = JsonConfigFileSource.fromPath(file);

        assertSame(ConfigFileSource.EMPTY, src,
                "parse failure must not propagate — plugin should still boot");
    }
}
