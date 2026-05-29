package com.codelabchaos.synthoverseer;

import com.codelabchaos.synthoverseer.commands.OsCommand;
import com.codelabchaos.synthoverseer.config.ConfigFileSource;
import com.codelabchaos.synthoverseer.config.JsonConfigFileSource;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.config.SystemPropertyReader;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextRegistry;
import com.codelabchaos.synthoverseer.context.PromptBuilder;
import com.codelabchaos.synthoverseer.context.providers.HytaleLoreProvider;
import com.codelabchaos.synthoverseer.context.providers.PlayerInfoProvider;
import com.codelabchaos.synthoverseer.lang.LabelResource;
import com.codelabchaos.synthoverseer.lang.LabelResolver;
import com.codelabchaos.synthoverseer.llm.LlmClient;
import com.codelabchaos.synthoverseer.llm.OpenAiClient;
import com.codelabchaos.synthoverseer.llm.PromptPipeline;
import com.codelabchaos.synthoverseer.llm.StubLlmClient;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolRegistry;
import com.codelabchaos.synthoverseer.tools.creator.BlockRoleCatalog;
import com.codelabchaos.synthoverseer.tools.creator.CurrentSpecStore;
import com.codelabchaos.synthoverseer.tools.creator.ListBlockRolesTool;
import com.codelabchaos.synthoverseer.tools.creator.MaterializeBuildingTool;
import com.codelabchaos.synthoverseer.tools.creator.ProposeBuildingTool;
import com.codelabchaos.synthoverseer.tools.npc.NpcDetailReader;
import com.codelabchaos.synthoverseer.tools.npc.NpcDetailsTool;
import com.codelabchaos.synthoverseer.tools.npc.NpcSearchIndex;
import com.codelabchaos.synthoverseer.tools.npc.SearchNpcTool;
import com.codelabchaos.synthoverseer.tools.exec.CommandDenylist;
import com.codelabchaos.synthoverseer.tools.exec.ExecCommandTool;
import com.codelabchaos.synthoverseer.tools.exec.ListCommandsTool;
import com.codelabchaos.synthoverseer.tools.logs.ReadServerLogTool;
import com.codelabchaos.synthoverseer.tools.place.ListPlacementsTool;
import com.codelabchaos.synthoverseer.tools.place.PlaceBlocksTool;
import com.codelabchaos.synthoverseer.tools.place.PlacePrefabTool;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.place.RemovePlacementTool;
import com.codelabchaos.synthoverseer.tools.place.UndoLastPlacementTool;
import com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog;
import com.codelabchaos.synthoverseer.tools.prefab.PrefabDetailsTool;
import com.codelabchaos.synthoverseer.tools.prefab.SearchPrefabsTool;
import com.codelabchaos.synthoverseer.tools.surroundings.ProspectBlocksTool;
import com.codelabchaos.synthoverseer.tools.surroundings.SurroundingsTool;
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
    private ToolRegistry toolRegistry;
    private LabelResolver labelResolver;
    private PromptPipeline pipeline;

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

    @Nonnull
    public ToolRegistry toolRegistry() {
        return toolRegistry;
    }

    @Nonnull
    public LabelResolver labelResolver() {
        return labelResolver;
    }

    @Nonnull
    public PromptPipeline pipeline() {
        return pipeline;
    }

    /**
     * Directory under the deployed save's {@code mods/synthoverseer/} where this plugin's
     * config, generated artefacts (e.g. {@code console-commands.md}), and per-player state
     * files live. Resolved from {@code getFile()} on first call.
     */
    @Nonnull
    public Path synthoverseerDir() {
        return getFile().toAbsolutePath().getParent().resolve("synthoverseer");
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
        //
        // Ordering rationale:
        //   1. HytaleLoreProvider FIRST — establishes mental model + vocabulary up front so
        //      the LLM reads subsequent context segments through the right lens.
        //   2. PlayerInfoProvider second — concrete "who/where am I talking to" facts.
        List<ContextProvider> providers = List.of(
                new HytaleLoreProvider(),
                new PlayerInfoProvider()
        );
        contextRegistry = new ContextRegistry(providers);
        promptBuilder = new PromptBuilder(contextRegistry);

        // Tool plugin harness — register every tool here. Order doesn't matter (LLM picks by
        // name). Tools are default-deny via config; enable per-tool with
        // overseer.tool.<name>.enabled=true (or "tool": { "<name>": { "enabled": true } } in
        // overseer-config.json).
        //
        // Two-tool NPC pattern (per user spec — terse index + on-demand details):
        //   - NpcSearchIndex: in-memory map of `id → source-JSON path`. Populated from
        //     AllNPCsLoadedEvent. ~40KB. Used by search_npc for fuzzy match.
        //   - NpcDetailReader: reads + parses one NPC's JSON on demand. No detail cache.
        //   - Both surfaces are mod-aware (mods that register roles contribute their own
        //     BuilderInfo entries with paths into the same event).
        NpcSearchIndex npcIndex = new NpcSearchIndex();
        npcIndex.subscribe(getEventRegistry());
        NpcDetailReader npcReader = new NpcDetailReader();
        // Console-command tools — shared denylist read once from config (default-allow).
        CommandDenylist execDenylist = CommandDenylist.fromConfig(config);

        // Hytale prefab catalog — single in-memory index loaded from the bundled JSON resource.
        // Shared by search_prefabs + prefab_details. Regenerate via tools/overseer/index-hytale-prefabs.js
        // when new prefabs ship.
        PrefabCatalog prefabCatalog = PrefabCatalog.load();

        // Per-player rolling journal of prefab placements. Shared between PlacePrefabTool
        // (writes) and ListPlacementsTool / UndoLastPlacementTool (reads + pop). In-memory
        // only — mirrors Hytale's own BuilderTools undo stack, which also resets on restart.
        PlacementJournal placementJournal = new PlacementJournal();

        // Structural role catalog for M4 (Story 4.2). Loaded from the bundled
        // synthoverseer/block_roles.json — small, hand-seeded for v1. Story 4.10 will
        // replace this with an auto-harvest + operator overrides; loader API is stable.
        BlockRoleCatalog blockRoleCatalog = BlockRoleCatalog.load();

        // Per-player active BuildingSpec store for the M4 design loop (Story 4.5).
        // Shared between propose_building (writes) and revise_spec / materialize_building
        // / save_prefab (reads). In-memory only with a 30-minute TTL since last touch.
        CurrentSpecStore currentSpecStore = new CurrentSpecStore();

        List<Tool> tools = List.of(
                new SearchNpcTool(npcIndex),
                new NpcDetailsTool(npcIndex, npcReader),
                new SurroundingsTool(),
                new ProspectBlocksTool(),
                new PlaceBlocksTool(),
                new PlacePrefabTool(prefabCatalog, placementJournal),
                new SearchPrefabsTool(prefabCatalog),
                new PrefabDetailsTool(prefabCatalog),
                new ListPlacementsTool(placementJournal),
                new UndoLastPlacementTool(placementJournal),
                new RemovePlacementTool(placementJournal),
                new ListBlockRolesTool(blockRoleCatalog),
                new ProposeBuildingTool(currentSpecStore),
                new MaterializeBuildingTool(currentSpecStore, placementJournal),
                new ListCommandsTool(),
                new ExecCommandTool(execDenylist),
                new ReadServerLogTool(getFile().toAbsolutePath().getParent().getParent().resolve("Logs"))
        );
        toolRegistry = new ToolRegistry(tools);

        // Hytale id → display-name substitution. Loaded from a bundled subset of
        // Server/Languages/en-US/server.lang; PromptPipeline runs it post-LLM, pre-completion
        // so both /os and /os ui show "Crude Hatchet" instead of Tool_Hatchet_Crude.
        labelResolver = new LabelResolver(new LabelResource());

        pipeline = new PromptPipeline(this);

        getCommandRegistry().registerCommand(new OsCommand(this));

        String mode = config.isStubMode() ? "stub" : "live";
        String model = config.model() == null ? "<unset>" : config.model();
        String fileNote = fileLoaded ? "config-file=" + configPath.getFileName() : "config-file=<absent>";
        String providerNames = contextRegistry.providers().stream()
                .map(ContextProvider::name)
                .reduce((a, b) -> a + "," + b)
                .orElse("<none>");
        String toolNames = toolRegistry.all().stream()
                .map(t -> t.name() + (t.enabled(config) ? "+" : "-"))
                .reduce((a, b) -> a + "," + b)
                .orElse("<none>");
        getLogger().at(Level.INFO).log(
                "SynthOverseer setup complete (mode=" + mode + ", model=" + model
                        + ", " + fileNote + ", context-providers=[" + providerNames
                        + "], tools=[" + toolNames + "]). /os command registered.");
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
        toolRegistry = null;
        labelResolver = null;
        pipeline = null;
        instance = null;
    }
}
