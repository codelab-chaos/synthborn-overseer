package com.codelabchaos.synthoverseer.yolo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class YoloPromptDeckTest {

    @TempDir
    Path tempDir;

    @Test
    void loadCreatesDefaultDeckWhenMissing() {
        Path file = tempDir.resolve("yolo-prompts.json");

        YoloPromptDeck deck = YoloPromptDeck.load(file);

        assertTrue(Files.isRegularFile(file));
        assertFalse(deck.entries().isEmpty());
        assertTrue(deck.entries().stream().anyMatch(e -> e.id().equals("creative_world_detail")));
    }

    @Test
    void pickOptionsReturnsDistinctChoices() {
        YoloPromptDeck deck = new YoloPromptDeck(List.of(
                new YoloPromptDeck.Entry("a", 1, "A"),
                new YoloPromptDeck.Entry("b", 1, "B"),
                new YoloPromptDeck.Entry("c", 1, "C"),
                new YoloPromptDeck.Entry("d", 1, "D")
        ), new Random(1));

        List<YoloPromptDeck.Entry> options = deck.pickOptions(3);

        assertEquals(3, options.size());
        assertEquals(3, options.stream().map(YoloPromptDeck.Entry::id).distinct().count());
    }

    @Test
    void emptyDeckFallsBackToDefaults() {
        YoloPromptDeck deck = new YoloPromptDeck(List.of(), new Random(1));

        assertFalse(deck.entries().isEmpty());
        assertEquals(3, deck.pickOptions(3).size());
    }
}
