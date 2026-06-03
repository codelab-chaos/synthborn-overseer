package com.codelabchaos.synthoverseer.context.providers;

import com.codelabchaos.synthoverseer.context.ContextSegment;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RuntimeContextProviderTest {

    @TempDir
    Path tmp;

    @Test
    void providerNameMatchesConfigKey() {
        RuntimeContextProvider provider = new RuntimeContextProvider(tmp);
        assertEquals("runtime-context", provider.name());
    }

    @Test
    void missingDirectoryProducesNoSegment() {
        RuntimeContextProvider provider = new RuntimeContextProvider(tmp.resolve("context"));
        assertNull(provider.gather(null, null));
    }

    @Test
    void readsSupportedTextAndJsonFiles() throws IOException {
        Files.writeString(tmp.resolve("placement.md"),
                "Prefer hamlets on flat ground near paths.", StandardCharsets.UTF_8);
        Files.writeString(tmp.resolve("prefabs.json"),
                "{\"prefer\":[\"Monuments/Incidental/Grasslands\"]}", StandardCharsets.UTF_8);
        Files.writeString(tmp.resolve("ignored.bin"), "not context", StandardCharsets.UTF_8);

        RuntimeContextProvider provider = new RuntimeContextProvider(tmp);
        ContextSegment segment = provider.gather(null, null);

        assertNotNull(segment);
        assertEquals("runtime-context", segment.providerName());
        assertTrue(segment.content().contains("[file: placement.md]"));
        assertTrue(segment.content().contains("Prefer hamlets"));
        assertTrue(segment.content().contains("[file: prefabs.json]"));
        assertTrue(segment.content().contains("Monuments/Incidental/Grasslands"));
        assertFalse(segment.content().contains("ignored.bin"));
    }

    @Test
    void fileEditsAreVisibleOnNextGather() throws IOException {
        Path note = tmp.resolve("prefab-choice.txt");
        Files.writeString(note, "Use compact sheds.", StandardCharsets.UTF_8);
        RuntimeContextProvider provider = new RuntimeContextProvider(tmp);

        ContextSegment first = provider.gather(null, null);
        assertNotNull(first);
        assertTrue(first.content().contains("Use compact sheds."));

        Files.writeString(note, "Use taller watchtowers.", StandardCharsets.UTF_8);
        ContextSegment second = provider.gather(null, null);
        assertNotNull(second);
        assertTrue(second.content().contains("Use taller watchtowers."));
        assertFalse(second.content().contains("Use compact sheds."));
    }

    @Test
    void emptySupportedFilesProduceNoSegment() throws IOException {
        Files.writeString(tmp.resolve("blank.txt"), "   \n", StandardCharsets.UTF_8);
        RuntimeContextProvider provider = new RuntimeContextProvider(tmp);
        assertNull(provider.gather(null, null));
    }
}
