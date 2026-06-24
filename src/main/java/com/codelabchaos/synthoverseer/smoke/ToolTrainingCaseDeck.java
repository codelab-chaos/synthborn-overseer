package com.codelabchaos.synthoverseer.smoke;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;
import java.util.List;

/** Focused one-tool prompt cases for iterative Overseer tool training. */
public final class ToolTrainingCaseDeck {

    private static final List<Entry> ENTRIES = List.of(
            new Entry(
                    "eyesight.sonar.basic",
                    "query_surroundings",
                    "Use query_surroundings exactly once as sonar sight to scan what is immediately around me. "
                            + "Then answer with one or two concrete observations from the tool result. "
                            + "Do not call any other tool and do not use raycast, lidar, pointing, "
                            + "highlighting, or status behavior for this case.")
    );

    private ToolTrainingCaseDeck() {}

    @Nonnull
    public static List<Entry> entries() {
        return ENTRIES;
    }

    @Nullable
    public static Entry forTool(@Nonnull String toolName) {
        for (Entry entry : ENTRIES) {
            if (entry.toolName().equals(toolName)) return entry;
        }
        return null;
    }

    @Nonnull
    public static String[] toolNames() {
        String[] out = new String[ENTRIES.size()];
        for (int i = 0; i < ENTRIES.size(); i++) {
            out[i] = ENTRIES.get(i).toolName();
        }
        return out;
    }

    public record Entry(@Nonnull String id, @Nonnull String toolName, @Nonnull String prompt) {}
}
