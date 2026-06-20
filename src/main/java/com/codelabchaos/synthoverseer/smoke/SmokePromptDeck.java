package com.codelabchaos.synthoverseer.smoke;

import javax.annotation.Nonnull;
import java.util.List;

/** Deterministic diagnostic prompt deck for repeatable player-run smoke tests. */
public final class SmokePromptDeck {

    private static final List<Entry> ENTRIES = List.of(
            new Entry("casual_baseline",
                    "SMOKE casual baseline: reply with SMOKE_OK and one short sentence confirming you can answer without tools."),
            new Entry("world_context",
                    "SMOKE world context: tell me one thing you know about my current player/world context. Use read-only context or tools only."),
            new Entry("admin_status",
                    "SMOKE admin status: check Overseer status or LLM health using safe read-only admin tools only. Do not run console commands."),
            new Entry("script_readiness",
                    "SMOKE script readiness: say whether script tooling appears available. Do not create, save, run, start, stop, or delete scripts."),
            new Entry("build_dry_run",
                    "SMOKE build dry-run: for a tiny marker or village build, name the next read-only/direct tool you would use and why. Do not place markers, prefabs, blocks, or village plans.")
    );

    private SmokePromptDeck() {}

    @Nonnull
    public static List<Entry> entries() {
        return ENTRIES;
    }

    @Nonnull
    public static Entry at(int index) {
        return ENTRIES.get(Math.floorMod(index, ENTRIES.size()));
    }

    public record Entry(@Nonnull String id, @Nonnull String text) {}
}
