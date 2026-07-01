package com.codelabchaos.synthoverseer;

import com.codelabchaos.synthoverseer.commands.OsCommand;
import com.codelabchaos.synthoverseer.commands.OsHouseCommand;
import com.codelabchaos.synthoverseer.commands.OsListCommand;
import com.codelabchaos.synthoverseer.commands.OsMarkCommand;
import com.codelabchaos.synthoverseer.commands.OsPrefabPlaceCommand;
import com.codelabchaos.synthoverseer.commands.OsPrefabPreviewCommand;
import com.codelabchaos.synthoverseer.commands.OsPrefabSonarCommand;
import com.codelabchaos.synthoverseer.commands.OsSmokeCommand;
import com.codelabchaos.synthoverseer.commands.OsVillageCommand;
import com.codelabchaos.synthoverseer.commands.OsuCommand;
import com.codelabchaos.synthoverseer.config.ConfigFileSource;
import com.codelabchaos.synthoverseer.config.EnvFilePropertyReader;
import com.codelabchaos.synthoverseer.config.JsonConfigFileSource;
import com.codelabchaos.synthoverseer.config.OverseerConfig;
import com.codelabchaos.synthoverseer.config.PropertyReader;
import com.codelabchaos.synthoverseer.config.SystemPropertyReader;
import com.codelabchaos.synthoverseer.context.ContextProvider;
import com.codelabchaos.synthoverseer.context.ContextRegistry;
import com.codelabchaos.synthoverseer.context.PromptBuilder;
import com.codelabchaos.synthoverseer.context.providers.AdminPrimerProvider;
import com.codelabchaos.synthoverseer.context.providers.ConsoleCommandsPrimerProvider;
import com.codelabchaos.synthoverseer.context.providers.ConstructionBlocksPrimerProvider;
import com.codelabchaos.synthoverseer.context.providers.CreatorPrimerProvider;
import com.codelabchaos.synthoverseer.context.providers.HytaleLoreProvider;
import com.codelabchaos.synthoverseer.context.providers.OverseerAvatarProvider;
import com.codelabchaos.synthoverseer.context.providers.PlayerInfoProvider;
import com.codelabchaos.synthoverseer.context.providers.RuntimeContextProvider;
import com.codelabchaos.synthoverseer.context.providers.SavedPrefabContextProvider;
import com.codelabchaos.synthoverseer.context.providers.WorldInfoProvider;
import com.codelabchaos.synthoverseer.input.PlayerLookTracker;
import com.codelabchaos.synthoverseer.input.OverseerKeybindListener;
import com.codelabchaos.synthoverseer.commands.OsScriptCommand;
import com.codelabchaos.synthoverseer.commands.OsYoloCommand;
import com.codelabchaos.synthoverseer.lang.LabelResource;
import com.codelabchaos.synthoverseer.lang.LabelResolver;
import com.codelabchaos.synthoverseer.scene.ScriptCatalog;
import com.codelabchaos.synthoverseer.scene.ScriptTickScheduler;
import com.codelabchaos.synthoverseer.smoke.SmokeTestController;
import com.codelabchaos.synthoverseer.tools.scene.CheckScriptTool;
import com.codelabchaos.synthoverseer.tools.scene.DeleteScriptTool;
import com.codelabchaos.synthoverseer.tools.scene.ListTickScriptsTool;
import com.codelabchaos.synthoverseer.tools.scene.ListScriptsTool;
import com.codelabchaos.synthoverseer.tools.scene.LuaApiTool;
import com.codelabchaos.synthoverseer.tools.scene.ReadScriptTool;
import com.codelabchaos.synthoverseer.tools.scene.RunScriptTool;
import com.codelabchaos.synthoverseer.tools.scene.SaveScriptTool;
import com.codelabchaos.synthoverseer.tools.scene.StartTickScriptTool;
import com.codelabchaos.synthoverseer.tools.scene.StopTickScriptTool;
import com.codelabchaos.synthoverseer.llm.LlmClient;
import com.codelabchaos.synthoverseer.llm.OpenAiClient;
import com.codelabchaos.synthoverseer.llm.PromptPipeline;
import com.codelabchaos.synthoverseer.llm.StubLlmClient;
import com.codelabchaos.synthoverseer.tools.Tool;
import com.codelabchaos.synthoverseer.tools.ToolRegistry;
import com.codelabchaos.synthoverseer.tools.creator.BlockRoleCatalog;
import com.codelabchaos.synthoverseer.tools.creator.BlockRoleOverrides;
import com.codelabchaos.synthoverseer.tools.creator.CurrentSpecStore;
import com.codelabchaos.synthoverseer.tools.creator.ListBlockRolesTool;
import com.codelabchaos.synthoverseer.tools.creator.ListSavedPrefabsTool;
import com.codelabchaos.synthoverseer.tools.creator.MaterializeBuildingTool;
import com.codelabchaos.synthoverseer.tools.creator.ProposeBuildingTool;
import com.codelabchaos.synthoverseer.tools.creator.RatePrefabTool;
import com.codelabchaos.synthoverseer.tools.creator.ReviseSpecTool;
import com.codelabchaos.synthoverseer.tools.creator.SavePrefabTool;
import com.codelabchaos.synthoverseer.tools.creator.SavedPrefabCatalog;
import com.codelabchaos.synthoverseer.tools.builder.BuilderCommandsCatalog;
import com.codelabchaos.synthoverseer.tools.builder.ListBuilderCommandsTool;
import com.codelabchaos.synthoverseer.tools.builder.RunBuilderCommandTool;
import com.codelabchaos.synthoverseer.tools.catalog.SearchCatalogTool;
import com.codelabchaos.synthoverseer.tools.crafting.BenchRecipesTool;
import com.codelabchaos.synthoverseer.tools.crafting.CraftableFromInventoryTool;
import com.codelabchaos.synthoverseer.tools.crafting.LookupRecipeTool;
import com.codelabchaos.synthoverseer.tools.worldstate.GetTimeTool;
import com.codelabchaos.synthoverseer.tools.worldstate.GetWeatherTool;
import com.codelabchaos.synthoverseer.tools.worldstate.GetSpawnPointTool;
import com.codelabchaos.synthoverseer.tools.worldstate.SetTimeTool;
import com.codelabchaos.synthoverseer.tools.worldstate.TeleportPlayerTool;
import com.codelabchaos.synthoverseer.tools.memory.ForgetTool;
import com.codelabchaos.synthoverseer.tools.memory.ListMemoriesTool;
import com.codelabchaos.synthoverseer.tools.memory.MemoryStore;
import com.codelabchaos.synthoverseer.tools.memory.RecallTool;
import com.codelabchaos.synthoverseer.tools.memory.RememberTool;
import com.codelabchaos.synthoverseer.tools.memory.UpdateMemoryTool;
import com.codelabchaos.synthoverseer.tools.mob.DespawnMobTool;
import com.codelabchaos.synthoverseer.tools.mob.InspectMobTool;
import com.codelabchaos.synthoverseer.tools.mob.ListMobsTool;
import com.codelabchaos.synthoverseer.tools.mob.MobSpawnRegistry;
import com.codelabchaos.synthoverseer.tools.mob.MoveMobTool;
import com.codelabchaos.synthoverseer.tools.mob.SpawnMobGroupTool;
import com.codelabchaos.synthoverseer.tools.mob.SpawnMobTool;
import com.codelabchaos.synthoverseer.tools.overseer.MoveOverseerTool;
import com.codelabchaos.synthoverseer.tools.overseer.OverseerAvatarState;
import com.codelabchaos.synthoverseer.tools.overseer.OverseerStatusTool;
import com.codelabchaos.synthoverseer.tools.overseer.SetOverseerVisibilityTool;
import com.codelabchaos.synthoverseer.tools.overseer.SetYoloNextPromptTool;
import com.codelabchaos.synthoverseer.context.providers.MemoryIndexProvider;
import com.codelabchaos.synthoverseer.context.providers.RecentPlacementsProvider;
import com.codelabchaos.synthoverseer.tools.creator.village.PlanVillageTool;
import com.codelabchaos.synthoverseer.tools.creator.village.RemoveVillagePlanTool;
import com.codelabchaos.synthoverseer.tools.npc.NpcDetailReader;
import com.codelabchaos.synthoverseer.tools.npc.NpcDetailsTool;
import com.codelabchaos.synthoverseer.tools.npc.NpcSearchIndex;
import com.codelabchaos.synthoverseer.tools.npc.SearchNpcTool;
import com.codelabchaos.synthoverseer.tools.exec.CommandDenylist;
import com.codelabchaos.synthoverseer.tools.exec.ExecCommandPolicy;
import com.codelabchaos.synthoverseer.tools.exec.ExecCommandTool;
import com.codelabchaos.synthoverseer.tools.exec.ListCommandsTool;
import com.codelabchaos.synthoverseer.tools.logs.ReadServerLogTool;
import com.codelabchaos.synthoverseer.tools.loot.LookupLootTool;
import com.codelabchaos.synthoverseer.tools.place.ListPlacementsTool;
import com.codelabchaos.synthoverseer.tools.place.CancelPrefabPreviewTool;
import com.codelabchaos.synthoverseer.tools.place.ConfirmPrefabPreviewTool;
import com.codelabchaos.synthoverseer.tools.place.NudgePrefabPreviewTool;
import com.codelabchaos.synthoverseer.tools.place.PlaceBlocksTool;
import com.codelabchaos.synthoverseer.tools.place.PlaceMarkerStackTool;
import com.codelabchaos.synthoverseer.tools.place.PlacePrefabTool;
import com.codelabchaos.synthoverseer.tools.place.PlacementJournal;
import com.codelabchaos.synthoverseer.tools.place.PrefabPlacementSonarTool;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewGhostRenderer;
import com.codelabchaos.synthoverseer.tools.place.PrefabPreviewStore;
import com.codelabchaos.synthoverseer.tools.place.PreviewPrefabTool;
import com.codelabchaos.synthoverseer.tools.place.RemovePlacementTool;
import com.codelabchaos.synthoverseer.tools.place.UndoLastNPlacementsTool;
import com.codelabchaos.synthoverseer.tools.place.UndoLastPlacementTool;
import com.codelabchaos.synthoverseer.tools.highlight.ClearHighlightTool;
import com.codelabchaos.synthoverseer.tools.highlight.HighlightRegistry;
import com.codelabchaos.synthoverseer.tools.highlight.HighlightVolumeTool;
import com.codelabchaos.synthoverseer.tools.highlight.ListHighlightsTool;
import com.codelabchaos.synthoverseer.tools.lidar.LidarSphereTool;
import com.codelabchaos.synthoverseer.tools.prefab.PrefabCatalog;
import com.codelabchaos.synthoverseer.tools.prefab.PrefabDetailsTool;
import com.codelabchaos.synthoverseer.tools.prefab.SearchPrefabsTool;
import com.codelabchaos.synthoverseer.tools.scan.RoutePathTool;
import com.codelabchaos.synthoverseer.tools.scan.ScanTerrainTool;
import com.codelabchaos.synthoverseer.tools.surroundings.ProspectBlocksTool;
import com.codelabchaos.synthoverseer.tools.surroundings.SurroundingsTool;
import com.codelabchaos.synthoverseer.tools.tags.ListVoxelTagsTool;
import com.codelabchaos.synthoverseer.tools.tags.RemoveVoxelTagTool;
import com.codelabchaos.synthoverseer.tools.tags.SetVoxelTagTool;
import com.codelabchaos.synthoverseer.tools.tags.VoxelTagHologramRegistry;
import com.codelabchaos.synthoverseer.tools.tags.VoxelTagStore;
import com.codelabchaos.synthoverseer.ui.ConversationStore;
import com.codelabchaos.synthoverseer.yolo.YoloModeController;
import com.codelabchaos.synthoverseer.yolo.YoloPromptDeck;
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
    private ConversationStore conversationStore;
    private PlacementJournal placementJournal;
    private PrefabPreviewStore prefabPreviewStore;
    private PrefabPreviewGhostRenderer prefabPreviewGhostRenderer;
    private PrefabCatalog prefabCatalog;
    private HighlightRegistry highlightRegistry;
    private PlayerLookTracker playerLookTracker;
    private OverseerKeybindListener keybindListener;
    private ScriptCatalog scriptCatalog;
    private ScriptTickScheduler scriptTickScheduler;
    private YoloModeController yoloModeController;
    private SmokeTestController smokeTestController;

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

    @Nonnull
    public ConversationStore conversationStore() {
        return conversationStore;
    }

    /** Exposed for {@code /osu} + {@code /os-list} — fast undo/list without an LLM round-trip. */
    @Nonnull
    public PlacementJournal placementJournal() {
        return placementJournal;
    }

    /** Exposed for `/os-prefab-preview` -> `/os-prefab-place confirm`. */
    @Nonnull
    public PrefabPreviewStore prefabPreviewStore() {
        return prefabPreviewStore;
    }

    /** Exposed for temporary visible block shells around pending prefab previews. */
    @Nonnull
    public PrefabPreviewGhostRenderer prefabPreviewGhostRenderer() {
        return prefabPreviewGhostRenderer;
    }

    /** Exposed for dev/runtime preview paths that need prefab footprint metadata. */
    @Nonnull
    public PrefabCatalog prefabCatalog() {
        return prefabCatalog;
    }

    /** Exposed for direct preview hotkeys that need to clear an old pending highlight. */
    @Nonnull
    public HighlightRegistry highlightRegistry() {
        return highlightRegistry;
    }

    /** Overseer Scene DSL script catalog (<save>/mods/synthoverseer/scripts/). Backs /os-script. */
    @Nonnull
    public ScriptCatalog scriptCatalog() {
        return scriptCatalog;
    }

    /** Managed on_tick Lua script subscriptions. */
    @Nonnull
    public ScriptTickScheduler scriptTickScheduler() {
        return scriptTickScheduler;
    }

    @Nonnull
    public YoloModeController yoloModeController() {
        return yoloModeController;
    }

    @Nonnull
    public SmokeTestController smokeTestController() {
        return smokeTestController;
    }

    /** Exposed for direct preview hotkeys that should use the same client camera cache. */
    @Nonnull
    public PlayerLookTracker playerLookTracker() {
        return playerLookTracker;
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
        Path envPath = getFile().getParent().resolve("synthoverseer/.env");
        ConfigFileSource fileSource = JsonConfigFileSource.fromPath(configPath);
        boolean fileLoaded = Files.isRegularFile(configPath);
        boolean envFileLoaded = Files.isRegularFile(envPath);

        PropertyReader propertyReader = EnvFilePropertyReader.overlay(SystemPropertyReader.INSTANCE, envPath);
        config = OverseerConfig.load(propertyReader, fileSource);
        llmClient = OpenAiClient.fromConfig(config).orElseGet(StubLlmClient::new);
        executor = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "Overseer-LLM");
            t.setDaemon(true);
            return t;
        });

        // Saved prefab catalog sidecar (Story 4.8). Single JSON file at
        // <save>/mods/synthoverseer/prefab_catalog.json carrying our metadata (style label,
        // rating, comments, inlined BuildingSpec) for every Overseer-saved prefab.
        // Loaded here (before the context registry) because SavedPrefabContextProvider
        // (Story 4.9) reads it every turn to inject top-rated entries as design references.
        SavedPrefabCatalog savedPrefabCatalog = SavedPrefabCatalog.load(synthoverseerDir());

        // Persistent memory store (side-quest, 2026-05-29). File-backed MD files under
        // <save>/synthoverseer/memory/ — per-player + shared "world" namespace. Shared by
        // the 5 memory tools AND the always-on MemoryIndexProvider that injects the index
        // into every prompt. Declared here so MemoryIndexProvider can take it as a ctor arg.
        MemoryStore memoryStore = new MemoryStore(synthoverseerDir().resolve("memory"));
        conversationStore = new ConversationStore(synthoverseerDir().resolve("conversations"));

        // BuilderTools catalog (M8, 2026-05-29). Loaded from the bundled JSON resource. Shared
        // by run_builder_command (dispatcher) + list_builder_commands (browser). The catalog
        // is the curated v1 subset (~17 commands) covering selection / volume writes /
        // clipboard / transform / undo / shape builders — the "make me a thing" loop.
        BuilderCommandsCatalog builderCatalog = BuilderCommandsCatalog.load();
        ExecCommandPolicy execCommandPolicy = ExecCommandPolicy.fromConfig(config);

        // Context plugin harness — register every provider here. Order = order they land in
        // the system prompt. New providers: implement ContextProvider, add to this list.
        //
        // Ordering rationale:
        //   1. HytaleLoreProvider FIRST — establishes mental model + vocabulary up front so
        //      the LLM reads subsequent context segments through the right lens.
        //   2. PlayerInfoProvider second — concrete "who/where am I talking to" facts.
        //   3. CreatorPrimerProvider — Creator-tier tool sequencing primer. Teaches the LLM
        //      which tool to call when (propose → revise → materialize → save loop, village
        //      flow ordering, catalog-first reuse). ~150 tokens; saves MAX_TOOL_ROUNDS budget.
        //   4. SavedPrefabContextProvider — catalog-primed generation memory (Story 4.9).
        //      Compact list of top-rated saved buildings the LLM should riff on. Always-on;
        //      empty catalog produces no segment.
        // Per-player rolling journal of every placement (blocks, prefabs, buildings, villages,
        // paths). Shared between the placement/undo tools (writes + pop) AND the always-on
        // RecentPlacementsProvider below, so the LLM sees its own builds each turn. Created here
        // (ahead of the provider list) because the provider takes it as a ctor arg. In-memory
        // only — mirrors Hytale's own BuilderTools undo stack, which also resets on restart.
        placementJournal = new PlacementJournal();
        prefabPreviewStore = new PrefabPreviewStore();
        prefabPreviewGhostRenderer = new PrefabPreviewGhostRenderer();
        playerLookTracker = new PlayerLookTracker(this);
        playerLookTracker.register();
        OverseerAvatarState overseerAvatarState = new OverseerAvatarState();
        LabelResource labelResource = new LabelResource();

        List<ContextProvider> providers = List.of(
                new HytaleLoreProvider(),
                new WorldInfoProvider(),
                new PlayerInfoProvider(playerLookTracker),
                new CreatorPrimerProvider(),
                new ConstructionBlocksPrimerProvider(),
                new AdminPrimerProvider(),
                new ConsoleCommandsPrimerProvider(execCommandPolicy),
                // Operator-authored files under <save>/mods/synthoverseer/context/.
                // Hot-read every prompt turn so prefab/style/placement guidance can evolve
                // while the server is running.
                new RuntimeContextProvider(synthoverseerDir().resolve("context")),
                new SavedPrefabContextProvider(savedPrefabCatalog),
                new MemoryIndexProvider(memoryStore),
                new OverseerAvatarProvider(overseerAvatarState),
                // Always-on journal of what the Overseer has placed for this player — stops it
                // denying its own builds and lets it undo/locate them without a tool call first.
                new RecentPlacementsProvider(placementJournal),
                // Sparse always-on lidar (45° resolution, ~34 rays, ~2KB/turn) — gives the
                // LLM constant compass + elevation awareness without needing a tool call.
                new com.codelabchaos.synthoverseer.context.providers.LidarContextProvider()
        );
        contextRegistry = new ContextRegistry(providers);
        promptBuilder = new PromptBuilder(contextRegistry);

        // Tool plugin harness — register every active tool here. Order doesn't matter (LLM picks
        // by name). Tools default on unless an operator opts out with
        // overseer.tool.<name>.enabled or "tool": { "<name>": { "enabled": true|false } } in
        // overseer-config.json. Worldgen remains intentionally unregistered for now.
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
        MobSpawnRegistry mobSpawnRegistry = new MobSpawnRegistry();
        // Console-command tools — shared denylist read once from config (default-allow).
        CommandDenylist execDenylist = CommandDenylist.fromConfig(config);

        // Hytale prefab catalog — single in-memory index loaded from the bundled JSON resource.
        // Shared by search_prefabs + prefab_details. Basecamp owns generation; refresh this
        // packaged tool-data copy via tools/refs/prefabs/index-hytale-prefabs.js --plugin-json-out.
        prefabCatalog = PrefabCatalog.load();

        // (placementJournal is created earlier, just before the context-provider list, because
        // RecentPlacementsProvider needs it as a ctor arg.)

        // Per-player active-highlight tracker — backs highlight_volume + list_highlights +
        // clear_highlight. Cap of 6 with FIFO eviction so the world never accumulates
        // dozens of markers. In-memory only; restart clears all highlights.
        highlightRegistry = new HighlightRegistry();

        VoxelTagStore voxelTagStore = new VoxelTagStore(synthoverseerDir());
        VoxelTagHologramRegistry voxelTagHolograms = new VoxelTagHologramRegistry();

        // Structural role catalog for M4. Story 4.10: auto-harvest from the live
        // BlockType registry, then merge operator overrides from
        // <save>/mods/synthoverseer/block_roles_overrides.json. Hand-seeded JSON resource
        // (Story 4.2) survives as the fallback for environments where BlockType.getAssetMap()
        // is empty or throws — keeps `list_block_roles` useful even when something is wrong
        // upstream.
        BlockRoleCatalog blockRoleCatalog = buildBlockRoleCatalog();

        // Per-player active BuildingSpec store for the M4 design loop (Story 4.5).
        // Shared between propose_building (writes) and revise_spec / materialize_building
        // / save_prefab (reads). In-memory only with a 30-minute TTL since last touch.
        CurrentSpecStore currentSpecStore = new CurrentSpecStore();

        // Scene DSL script catalog (overseer-docs/dsl-research.md §12.6,
        // src/main/resources/synthoverseer/lua-sdk-reference.md).
        // JSON-wrapped Lua scripts under <save>/mods/synthoverseer/scripts/ — the Overseer's own
        // create-and-reuse folder. Created (empty) if absent; bundled samples seed on first load.
        // Built here (ahead of the tool list) because the *_script tools take it as a ctor arg.
        scriptCatalog = ScriptCatalog.load(synthoverseerDir().resolve("scripts"));
        scriptTickScheduler = new ScriptTickScheduler(placementJournal);
        yoloModeController = new YoloModeController(this,
                YoloPromptDeck.load(synthoverseerDir().resolve("yolo-prompts.json")));
        smokeTestController = new SmokeTestController(this);
        SurroundingsTool surroundingsTool = new SurroundingsTool(playerLookTracker, overseerAvatarState);

        List<Tool> tools = List.of(
                new OverseerStatusTool(overseerAvatarState),
                new SetOverseerVisibilityTool(overseerAvatarState),
                new MoveOverseerTool(overseerAvatarState, surroundingsTool),
                new SetYoloNextPromptTool(yoloModeController),
                new SearchNpcTool(npcIndex),
                new NpcDetailsTool(npcIndex, npcReader),
                new LookupLootTool(npcIndex, npcReader),
                new ListMobsTool(mobSpawnRegistry),
                new SpawnMobTool(mobSpawnRegistry),
                new SpawnMobGroupTool(mobSpawnRegistry),
                new InspectMobTool(mobSpawnRegistry),
                new MoveMobTool(mobSpawnRegistry),
                new DespawnMobTool(mobSpawnRegistry),
                surroundingsTool,
                new ProspectBlocksTool(),
                new ScanTerrainTool(),
                new RoutePathTool(placementJournal),
                new PlaceBlocksTool(placementJournal),
                new PlaceMarkerStackTool(placementJournal),
                new PrefabPlacementSonarTool(prefabCatalog),
                new PreviewPrefabTool(),
                new NudgePrefabPreviewTool(),
                new ConfirmPrefabPreviewTool(),
                new CancelPrefabPreviewTool(),
                new PlacePrefabTool(prefabCatalog, placementJournal),
                new SearchPrefabsTool(prefabCatalog),
                new PrefabDetailsTool(prefabCatalog),
                new ListPlacementsTool(placementJournal),
                new UndoLastPlacementTool(placementJournal),
                new UndoLastNPlacementsTool(placementJournal),
                new RemovePlacementTool(placementJournal),
                // Highlight tools — non-destructive particle pulses at the corners of a bbox
                // for the "select that house over there?" / "show me what you mean" flow.
                // Per-player active-highlight registry with FIFO eviction at cap = 6, 10-color
                // override palette + auto-rotation.
                new HighlightVolumeTool(this, placementJournal, highlightRegistry),
                new ListHighlightsTool(highlightRegistry),
                new ClearHighlightTool(highlightRegistry),
                new SetVoxelTagTool(voxelTagStore, voxelTagHolograms),
                new ListVoxelTagsTool(voxelTagStore),
                new RemoveVoxelTagTool(voxelTagStore, voxelTagHolograms),
                // Full-sphere voxel lidar (2026-05-30). Complements query_surroundings (BFS
                // sonar): BFS samples nearby reachable surfaces densely; lidar gives uniform
                // 360°x180° coverage out to 128 blocks. Default 5° resolution = 2700 rays
                // / ~35ms; LLM can dial denser for scrutiny.
                new LidarSphereTool(),
                new ListBlockRolesTool(blockRoleCatalog),
                new ProposeBuildingTool(currentSpecStore),
                new ReviseSpecTool(currentSpecStore),
                new MaterializeBuildingTool(currentSpecStore, placementJournal),
                new PlanVillageTool(placementJournal),
                new RemoveVillagePlanTool(placementJournal),
                new SavePrefabTool(currentSpecStore, savedPrefabCatalog),
                new ListSavedPrefabsTool(savedPrefabCatalog),
                new RatePrefabTool(savedPrefabCatalog),
                // Persistent memory tools (side-quest, 2026-05-29). See MemoryStore + the
                // MemoryIndexProvider for the always-on index segment that pairs with these.
                new RememberTool(memoryStore),
                new RecallTool(memoryStore),
                new ListMemoriesTool(memoryStore),
                new UpdateMemoryTool(memoryStore),
                new ForgetTool(memoryStore),
                // Worldgen surfaces are intentionally disabled while the V2 workflow is being reworked.
                // Scene DSL tools (2026-06-07). Full read/write/run CRUD over the Overseer's own
                // Lua script catalog, backed by the isolated com.codelabchaos.lua sandbox. Gated
                // by overseer.luascript.enabled (default on) AND each tool's own toggle. lua_api is
                // the live SDK reference (what's callable from Lua) — see LuaApiCatalog.
                new LuaApiTool(),
                new ListScriptsTool(scriptCatalog),
                new ReadScriptTool(scriptCatalog),
                new SaveScriptTool(scriptCatalog),
                new CheckScriptTool(scriptCatalog),
                new RunScriptTool(scriptCatalog, placementJournal),
                new StartTickScriptTool(scriptCatalog, scriptTickScheduler),
                new ListTickScriptsTool(scriptTickScheduler),
                new StopTickScriptTool(scriptTickScheduler),
                new DeleteScriptTool(scriptCatalog),
                new SearchCatalogTool(labelResource),
                // Crafting tools (B-1, 2026-05-29). Read-only; cross-reference
                // CraftingRecipe.getAssetMap() and the player's inventory.
                new LookupRecipeTool(),
                new BenchRecipesTool(),
                new CraftableFromInventoryTool(),
                // World-state verbs (B-1.5, 2026-05-29). Structured-API path via
                // WorldTimeResource / WeatherResource / Teleport+PendingTeleport — no
                // slash-command dispatch.
                new GetSpawnPointTool(),
                new GetTimeTool(),
                new SetTimeTool(),
                new GetWeatherTool(),
                new TeleportPlayerTool(),
                // BuilderTools bridge (M8, 2026-05-29). Single dispatcher + browser; the
                // catalog itself lives in the bundled JSON resource.
                new RunBuilderCommandTool(builderCatalog, placementJournal),
                new ListBuilderCommandsTool(builderCatalog),
                // Fulladmin console bridge. Default-on, still bounded by the calling player's
                // Hytale permissions and the configured exec head-word denylist.
                new ListCommandsTool(execCommandPolicy),
                new ExecCommandTool(execDenylist, execCommandPolicy),
                new ReadServerLogTool(getFile().toAbsolutePath().getParent().getParent().resolve("Logs"))
        );
        toolRegistry = new ToolRegistry(tools);

        // Hytale id → display-name substitution. Loaded from a bundled subset of
        // Server/Languages/en-US/server.lang; PromptPipeline runs it post-LLM, pre-completion
        // so both /os and /os ui show "Crude Hatchet" instead of Tool_Hatchet_Crude.
        labelResolver = new LabelResolver(labelResource);

        pipeline = new PromptPipeline(this);
        keybindListener = new OverseerKeybindListener(this);
        keybindListener.register();

        getCommandRegistry().registerCommand(new OsCommand(this));
        getCommandRegistry().registerCommand(new OsYoloCommand(this));
        getCommandRegistry().registerCommand(new OsSmokeCommand(this));
        getCommandRegistry().registerCommand(new OsVillageCommand(this));
        getCommandRegistry().registerCommand(new OsuCommand(this));
        getCommandRegistry().registerCommand(new OsListCommand(this));
        // Experimental procedural-house spike. Useful for dev validation of gaze picking,
        // placement journaling, and per-block rotations; not a supported Creator feature.
        getCommandRegistry().registerCommand(new OsHouseCommand(this));
        getCommandRegistry().registerCommand(new OsMarkCommand(this));
        getCommandRegistry().registerCommand(new OsScriptCommand(this));
        getCommandRegistry().registerCommand(new OsPrefabSonarCommand(this));
        getCommandRegistry().registerCommand(new OsPrefabPreviewCommand(this));
        getCommandRegistry().registerCommand(new OsPrefabPlaceCommand(this));

        String mode = config.isStubMode() ? "stub" : "live";
        String model = config.model() == null ? "<unset>" : config.model();
        String fileNote = fileLoaded ? "config-file=" + configPath.getFileName() : "config-file=<absent>";
        String envNote = envFileLoaded ? "env-file=" + envPath.getFileName() : "env-file=<absent>";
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
                        + ", " + fileNote + ", " + envNote + ", context-providers=[" + providerNames
                        + "], tools=[" + toolNames + "]). /os command registered.");
    }

    /**
     * Story 4.10: build the role catalog from the live {@code BlockType} registry, merging
     * operator overrides. Falls back to the bundled hand-seeded resource (Story 4.2) if the
     * SDK call throws or returns nothing — keeps {@code list_block_roles} useful even when
     * upstream registration is incomplete.
     */
    @Nonnull
    private BlockRoleCatalog buildBlockRoleCatalog() {
        try {
            java.util.Set<String> ids = com.hypixel.hytale.server.core.asset.type.blocktype.config.BlockType
                    .getAssetMap().getAssetMap().keySet();
            if (ids == null || ids.isEmpty()) {
                getLogger().at(Level.WARNING).log(
                        "[block-roles] BlockType.getAssetMap() returned no ids — "
                                + "falling back to bundled hand-seeded catalog");
                return BlockRoleCatalog.load();
            }
            BlockRoleOverrides overrides = BlockRoleOverrides.load(synthoverseerDir());
            return BlockRoleCatalog.harvest(ids, overrides);
        } catch (Throwable t) {
            getLogger().at(Level.WARNING).withCause(t).log(
                    "[block-roles] auto-harvest failed — falling back to bundled hand-seeded catalog");
            return BlockRoleCatalog.load();
        }
    }

    @Override
    protected void start() {
        getLogger().at(Level.INFO).log("SynthOverseer started.");
    }

    @Override
    protected void shutdown() {
        getLogger().at(Level.INFO).log("SynthOverseer shutting down.");
        if (keybindListener != null) {
            keybindListener.shutdown();
            keybindListener = null;
        }
        if (playerLookTracker != null) {
            playerLookTracker.shutdown();
            playerLookTracker = null;
        }
        if (scriptTickScheduler != null) {
            scriptTickScheduler.shutdown();
            scriptTickScheduler = null;
        }
        if (yoloModeController != null) {
            yoloModeController.shutdown();
            yoloModeController = null;
        }
        if (smokeTestController != null) {
            smokeTestController.shutdown();
            smokeTestController = null;
        }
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
        conversationStore = null;
        prefabPreviewGhostRenderer = null;
        prefabPreviewStore = null;
        instance = null;
    }
}
