package com.ccnef.synthoverseer;

import com.ccnef.synthoverseer.commands.OsCommand;
import com.ccnef.synthoverseer.config.ConfigFileSource;
import com.ccnef.synthoverseer.config.JsonConfigFileSource;
import com.ccnef.synthoverseer.config.OverseerConfig;
import com.ccnef.synthoverseer.config.SystemPropertyReader;
import com.ccnef.synthoverseer.context.ContextProvider;
import com.ccnef.synthoverseer.context.ContextRegistry;
import com.ccnef.synthoverseer.context.PromptBuilder;
import com.ccnef.synthoverseer.context.providers.PlayerInfoProvider;
import com.ccnef.synthoverseer.llm.LlmClient;
import com.ccnef.synthoverseer.llm.OpenAiClient;
import com.ccnef.synthoverseer.llm.StubLlmClient;
import com.hypixel.hytale.server.core.plugin.JavaPlugin;
import com.hypixel.hytale.server.core.plugin.JavaPluginInit;

import javax.annotation.Nonnull;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;

/**
 * SynthOverseer entry point. Current state:
 *   0.1 Plugin Skeleton                  ✓ closed
 *   0.2 OverseerConfig                    ✓ closed
 *   0.3 LlmClient + StubLlmClient         ✓ closed
 *   1.1 OpenAiClient + executor scaffold  ✓ closed (this commit; 0.4 folded in)
 *   1.2 PromptBuilder + ctx providers     — next
 *   1.3 /os command                       — next
 *
 * Picks the LLM client at {@code setup()}: real {@link OpenAiClient} if configuration is
 * complete, otherwise {@link StubLlmClient}. A single-threaded daemon executor named
 * {@code Overseer-LLM} hosts LLM calls so they never block the world thread (the
 * {@code OsCommand} in 1.3 will hop on/off it via {@code world.execute(...)}).
 *
 * See {@code design.md} for the full picture and {@code overseer-sprint-board.md} for the
 * active backlog.
 */
public class SynthOverseerPlugin extends JavaPlugin {

    private static SynthOverseerPlugin instance;

    private OverseerConfig config;
    private LlmClient llmClient;
    private ScheduledExecutorService executor;
    private ContextRegistry contextRegistry;
    private PromptBuilder promptBuilder;

    public SynthOverseerPlugin(@Nonnull JavaPluginInit init) {
        super(init);
    }

    public static SynthOverseerPlugin get() {
        return instance;
    }

    @Nonnull
    public OverseerConfig config() {
        return config;
    }

    @Nonnull
    public LlmClient llmClient() {
        return llmClient;
    }

    @Nonnull
    public ScheduledExecutorService executor() {
        return executor;
    }

    @Nonnull
    public ContextRegistry contextRegistry() {
        return contextRegistry;
    }

    @Nonnull
    public PromptBuilder promptBuilder() {
        return promptBuilder;
    }

    @Override
    protected void setup() {
        instance = this;

        Path configPath = getFile().getParent().resolve("synthoverseer/overseer-config.json");
        ConfigFileSource fileSource = JsonConfigFileSource.fromPath(configPath);
        boolean fileLoaded = Files.isRegularFile(configPath);

        config = OverseerConfig.load(SystemPropertyReader.INSTANCE, fileSource);
        llmClient = OpenAiClient.fromConfig(config).orElseGet(StubLlmClient::new);
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Overseer-LLM");
            t.setDaemon(true);
            return t;
        });

        // Context plugin harness — register every provider here. Order = order they land in
        // the system prompt. New providers: implement ContextProvider, add to this list.
        List<ContextProvider> providers = List.of(
                new PlayerInfoProvider()
        );
        contextRegistry = new ContextRegistry(providers);
        promptBuilder = new PromptBuilder(contextRegistry);

        getCommandRegistry().registerCommand(new OsCommand(this));

        String mode = config.isStubMode() ? "stub" : "live";
        String model = config.model() == null ? "<unset>" : config.model();
        String fileNote = fileLoaded ? "config-file=" + configPath.getFileName() : "config-file=<absent>";
        String providerNames = contextRegistry.providers().stream()
                .map(ContextProvider::name)
                .reduce((a, b) -> a + "," + b)
                .orElse("<none>");
        getLogger().at(Level.INFO).log(
                "SynthOverseer setup complete (mode=" + mode + ", model=" + model
                        + ", " + fileNote + ", context-providers=[" + providerNames
                        + "]). /os command registered.");
    }

    @Override
    protected void start() {
        getLogger().at(Level.INFO).log("SynthOverseer started.");
    }

    @Override
    protected void shutdown() {
        getLogger().at(Level.INFO).log("SynthOverseer shutting down.");
        if (executor != null) {
            executor.shutdownNow();
            try {
                executor.awaitTermination(2, TimeUnit.SECONDS);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
        }
        executor = null;
        llmClient = null;
        config = null;
        contextRegistry = null;
        promptBuilder = null;
        instance = null;
    }
}
