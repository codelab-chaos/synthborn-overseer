package com.ccnef.synthoverseer;

import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;

import javax.annotation.Nonnull;
import java.util.logging.Level;

/**
 * SynthOverseer entry point. M0 scaffold: lifecycle hooks only — no command, no LLM client,
 * no context providers yet. Subsequent stories layer those in:
 *   0.2 OverseerConfig
 *   0.3 LlmClient interface + StubLlmClient
 *   0.4 Threading scaffold (scheduled executor)
 *   1.1 OpenAiClient HTTP
 *   1.2 PromptBuilder + baseline context providers
 *   1.3 /os <prompt> command
 *   1.4 Startup health check
 *   1.5 /os status command
 *   1.6 README config surface
 *
 * See design.md for the full picture and overseer-sprint-board.md for the active backlog.
 */
public class SynthOverseerPlugin extends JavaPlugin {

    private static SynthOverseerPlugin instance;

    public SynthOverseerPlugin(@Nonnull JavaPluginInit init) {
        super(init);
    }

    public static SynthOverseerPlugin get() {
        return instance;
    }

    @Override
    protected void setup() {
        instance = this;
        getLogger().at(Level.INFO).log("SynthOverseer setup complete (M0 scaffold; /os not yet registered).");
    }

    @Override
    protected void start() {
        getLogger().at(Level.INFO).log("SynthOverseer started.");
    }

    @Override
    protected void shutdown() {
        getLogger().at(Level.INFO).log("SynthOverseer shutting down.");
        instance = null;
    }
}
