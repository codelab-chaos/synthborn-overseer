# Worldgen 2 Research

Last updated: 2026-06-09

## Scope

This note captures what we currently know about Hytale Worldgen 2 from the official blog post, local SDK references, extracted SDK assets, and public community/GitHub docs. Treat this as a starting map for building Overseer tooling around world generation, not as a complete implementation plan.

## Sources Checked

- Official Hytale article: <https://hytale.com/news/2026/1/the-future-of-world-generation>
- Community docs/tutorial: <https://hytalemodding.dev/en/docs/official-documentation/worldgen/worldgen-tutorial/README>
- Community docs repo: <https://github.com/HytaleModding/site/tree/main/content/docs/en/official-documentation/worldgen>
- Local clone of those docs:
  - `../synthborn-basecamp/docs/external/hytale-modding-site/content/docs/en/official-documentation/worldgen/`
- Local SDK references:
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.builtin.hytalegenerator.plugin.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.builtin.hytalegenerator.plugin.editor.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.builtin.hytalegenerator.assets.*.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.builtin.worldgen.modifier*.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.server.core.universe.world.worldgen.provider.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.server.worldgen.loader*.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.server.core.command.commands.world.worldgen.md`
  - `../synthborn-basecamp/docs/sdk-reference/com.hypixel.hytale.builtin.hytalegenerator.commands.md`
- Extracted asset examples:
  - `../synthborn-basecamp/_Assets/Server/HytaleGenerator/`

## Official Direction

The official Hytale post says V2 has been in development since 2021, will replace V1 when ready, and is the generator Hytale intends to support going forward. V2 is described as both curated and procedural: designers get high control over terrain, materials, props, zones, and biome transitions while still using procedural systems.

Confirmed from the article:

- V2 supports code mods that plug into vanilla and modded worldgen features.
- Worldgen APIs are intended to work with the node editor.
- The API direction includes multithreaded execution and read access to surrounding world context.
- Creators can edit worldgen directly in a visual node editor.
- Worldgen changes can live-reload in-game.
- Terrain, material providers, props, biomes, and zones are core authoring surfaces.
- Props use placement rules/pattern scanning. The article gives examples such as trees that only spawn above caves and bridges that search for two shores.

## Current SDK Shape

### Runtime Provider Chain

The local SDK points to this rough runtime chain:

```text
IWorldGenProvider
  -> HytaleGenerator HandleProvider
  -> IWorldGen Handle
  -> HytaleGenerator
  -> ChunkRequest / StagedChunkGenerator
  -> GeneratedChunk
```

Key classes from `com.hypixel.hytale.builtin.hytalegenerator.plugin`:

- `HytaleGenerator extends JavaPlugin`
  - `getAssetManager()`
  - `submitChunkRequest(ChunkRequest)`
  - `createStagedChunkGenerator(profile, WorldStructureAsset, SettingsAsset)`
  - `getSpawnPositions(...)`
  - `setup()`
- `HandleProvider implements IWorldGenProvider`
  - holds a `HytaleGenerator`
  - has a `worldStructureName`
  - has an optional `seedOverride`
  - returns a generator through `getGenerator()`
- `Handle implements IWorldGen`
  - exposes `generate(...)`
  - exposes spawn provider/points and timings

The platform-level provider interface is in `com.hypixel.hytale.server.core.universe.world.worldgen.provider`. It has `IWorldGenProvider.CODEC` and `getGenerator()`, with built-in providers such as flat and void worlds also present.

### Asset-Driven Generator

The extracted assets under `Server/HytaleGenerator` strongly suggest Worldgen 2 authoring is asset-first. Important folders:

- `Assignments/` - prop assignment graphs, often biome-specific.
- `Biomes/` - biome root graphs containing terrain, materials, props, runtime/environment, and tint-style logic.
- `BlockMasks/` - reusable block/material masks.
- `Density/` - density/noise/math graphs referenced by other assets.
- `Graphs/` - reusable graph examples.
- `Positions/` - point/position providers.
- `PropDistributions/` - distribution logic for props.
- `Props/` - prop graph definitions.
- `Settings/` - generator settings.
- `WorldStructures/` - high-level biome/world structure selection.

Common JSON/node graph markers:

- `Type`
- `Skip`
- `ExportAs`
- `$Title`
- `$Position`
- `$NodeId`
- `$NodeEditorMetadata`
- `Inputs`

Examples:

- `WorldStructures/Default.json` uses `Type: "NoiseRange"`, `DefaultBiome`, `Density`, and a `Framework` section with spawn positions.
- `WorldStructures/Zone1_Plains1.json` maps density ranges to biome IDs such as `Plains1_Oak`, `Plains1_River`, and `Oceans`.
- `Assignments/Plains1/Plains1_Oak_Trees.json` is a graph using `FieldFunction`, `SimplexNoise2D`, weighted assignments, prefabs, directionality, scanner logic, floor patterns, and material/block masks.
- `Biomes/Examples/Example_Prop.json` and `Example_Runtime.json` show biome root assets containing terrain density, material providers, props, and runtime/environment-style sections.

### Editor And UI Hook

The SDK references include an explicit editor package: `com.hypixel.hytale.builtin.hytalegenerator.plugin.editor`.

Important classes:

- `BiomeEditor`
  - `setupAssets(Config)`
  - `setupViewport(Config, playerRef)`
  - `createAssetFromTemplate(...)`
  - `createWorldGenProvider()`
- `BiomeEditorPage extends InteractiveCustomUIPage<BiomeEditor.Config>`
  - builds a custom UI page
  - handles data events
  - has dropdown helpers
  - has static `open(ref)`
- `AssetPackUtil`
  - `getOrCreatePack(...)`
  - `exportAsset(...)`
  - `getStorePath(...)`

This is the strongest local evidence that worldgen UI is wired through the same Custom UI / interactive page system we are already using for Overseer. The editor appears to create or modify asset-pack JSON/BSON and then configure a viewport/provider so the player can preview changes.

Community docs also say the node editor is accessible in-game from the Content Creation menu, then the asset editor dropdown. They describe opening biome assets from:

```text
/Server/HytaleGenerator/Biomes/
```

### Commands And Reload/Preview

SDK command references show two relevant command groups:

- `com.hypixel.hytale.builtin.hytalegenerator.commands`
  - `WorldGenCommand`
  - `CreateCommand`
  - `ViewportCommand`
- `com.hypixel.hytale.server.core.command.commands.world.worldgen`
  - `WorldGenCommand`
  - `WorldGenReloadCommand`
  - `WorldGenBenchmarkCommand`

Community docs mention `/viewport --radius 5` for a live-reloading preview region, and `/instances spawn <instance>` to visit an instance using a specific generator setup.

### Instance Hook

Community docs show the instance config surface for selecting HytaleGenerator:

```json
{
  "WorldGen": {
    "Type": "HytaleGenerator",
    "WorldStructure": "Basic",
    "playerSpawn": {
      "X": 123,
      "Y": 480,
      "Z": 10000,
      "Pitch": 0,
      "Yaw": 0,
      "Roll": 0
    }
  }
}
```

This matches the SDK-side `HandleProvider` fields (`WorldStructure`, seed override, generator handle). We should verify the exact casing and asset path against a live/known-good instance before generating these ourselves.

### Asset Pack Hook

The local docs say worldgen assets must live inside an asset pack or mod asset pack, and creators should not edit base assets directly. An asset pack can be a folder or zip with a `manifest.json`. Assets created through the in-game Asset Editor currently land under the current world's `mods` folder, while reusable packs should be copied to the user `Mods` folder.

This matters for Overseer-generated worldgen:

- Generated assets should go into a named generated/scratch asset pack, not the base `_Assets` tree.
- The pack must include a manifest.
- New assets should use the expected server asset layout, especially:
  - `/Server/HytaleGenerator/Biomes/`
  - `/Server/HytaleGenerator/WorldStructure/` in the docs, though extracted SDK assets use `WorldStructures/`; this path mismatch needs validation.
  - `/Server/HytaleGenerator/Density/`
  - `/Server/HytaleGenerator/Assignments/`
  - `/Server/Instances/`
- Existing assets can be overridden by placing assets at the same path inside a loaded asset pack.

### Modifier API

The `com.hypixel.hytale.builtin.worldgen.modifier` package looks like a supported asset-driven way to patch existing worldgen content.

Key types:

- `WorldGenModifier`
  - has `id`, `priority`, `target`, and operations.
  - operations are grouped by content type.
- `Target`
  - matches a root and/or rule.
- `EventHandler`
  - loads modifiers from a path.
  - handles `ModifyEvent<T>`.
- `ModifyEvent<T>`
  - exposes seed, content type, source file context, entries, and loader.
- Operations:
  - `AddOp`
  - `RemoveOp`
  - `LogOp`
- Content:
  - `FileContent`
  - typed codec support for block/fluid IDs and ranges.

This may be the safest first modding path for Overseer-created worldgen changes: generate additive/removal modifiers rather than rewriting full biome graphs.

## What Is Confirmed Vs Inferred

Confirmed by local SDK/assets:

- HytaleGenerator has a Java plugin runtime and a provider implementation.
- Worldgen assets are organized under `Server/HytaleGenerator`.
- Extracted examples are JSON graph assets with node-editor metadata.
- There are SDK classes for a Biome Editor custom UI page.
- There are worldgen reload, benchmark, create, and viewport commands.
- There is a `worldgen.modifier` system for add/remove/log operations over generated content.

Confirmed by official/community docs:

- V2 is node-editor driven.
- Creator-facing edits are intended to live-reload in-game.
- Biomes, terrain, material providers, props, and zones are primary concepts.
- Instance config can point at `WorldGen.Type = HytaleGenerator` with a named `WorldStructure`.

Inferred and needs validation:

- `HandleProvider.worldStructureName` is the runtime field behind `WorldStructure` in instance configs.
- The editor page can be opened or reused directly by a mod without hidden permission/context requirements.
- Generated JSON with correct codecs and node metadata can be accepted without manually opening the node editor.
- The modifier API is stable enough for first-class Overseer authoring.

## Public GitHub / Example Status

There are public docs in `HytaleModding/site`, but I did not find many working worldgen plugin repos with real generator assets. The useful public material is mostly documentation and tutorials:

- `HytaleModding/site` contains worldgen technical docs for density, assignments, props, positions, material providers, and block masks.
- The docs link a downloadable example asset pack, but that is hosted on Drive rather than GitHub.
- Search results also show unpacked SDK/server references, but those are mostly mirrors of class/method surfaces, not clean authoring examples.

For practical implementation, the best examples currently appear to be the local extracted `_Assets/Server/HytaleGenerator` tree rather than public GitHub repositories.

## Local Docs Inventory

The local clone has more useful detail than the public tutorial page alone. It contains these Worldgen 2.0 topic files:

- Pack/tutorial:
  - `pack-tutorial/asset-packs.mdx`
  - `worldgen-tutorial/README.mdx`
  - `worldgen-tutorial/density-generation-concepts.mdx`
  - `worldgen-tutorial/materials-generation-concepts.mdx`
  - `worldgen-tutorial/prop-generation-concepts.mdx`
  - `worldgen-tutorial/optimization-wip.mdx`
- Technical HytaleGenerator docs:
  - `assignments.mdx`
  - `block-mask.mdx`
  - `curves.mdx`
  - `density.mdx`
  - `material.mdx`
  - `material-providers.mdx`
  - `patterns.mdx`
  - `positions-provider.mdx`
  - `prop-distributions.mdx`
  - `props.mdx`
  - `scanners.mdx`
  - `vector-provider.mdx`
  - `world-structure.mdx`

The technical docs give a useful node vocabulary for training/retrieval. Examples:

- Assignment nodes: `Constant`, `FieldFunction`, `Sandwich`, `Weighted`, `Imported`.
- Density nodes: `Constant`, `SimplexNoise2D`, `SimplexNoise3D`, `WhiteNoise`, `PositionsCellNoise`, `Distance`, shape nodes, `CurveMapper`, `Mix`, `MultiMix`, `YSampled`, `Cache`, `DistanceToBiomeEdge`, `BaseHeight`, `Imported`, `Exported`.
- Material providers: `Constant`, `Transparent`, `Solidity`, `Queue`, `SimpleHorizontal`, `Striped`, `Weighted`, `FieldFunction`, `SpaceAndDepth`, `Condition`, `Layer`, `Imported`.
- Patterns: `BlockType`, `BlockSet`, `Offset`, `Rotator`, `Floor`, `Ceiling`, `Wall`, `Surface`, `Gap`, `Cuboid`, boolean combinators, `FieldFunction`, `Imported`.
- Positions: grids, jitter, clusters, list, anchor/bound, field function, occurrence, offset, base height, union, cache, imported.
- Props: `Cuboid`, `Manual`, `Locator`, `Orienter`, `Queue`, `Mask`, rotators, density selectors, `Prefab`, `Union`, `Offset`, `Weighted`, `PondFiller`, `Imported`.
- Scanners: `Origin`, `Linear`, `Random`, `Radial`, `Queue`, `Imported`.
- Vector providers: constants, setters, math, random, normalization, projections, density gradient, cache, exported/imported.
- World structure fields: `DefaultBiome`, `Density`, `Biomes`, `DefaultTransitionDistance`, `MaxBiomeEdgeDistance`, `SpawnPositions`, `Framework`.

This local doc tree should become the first retrieval source for a future `worldgen.docs(topic)` tool.

## Performance Notes From Local Docs

The optimization page changes how we should think about Overseer-generated worldgen. The generator prints performance reports to logs after configurable sample-size intervals. The docs recommend comparing reports with at least 500 sampled chunks and using the same seed/location when comparing asset changes.

Important stage-cost notes:

- `BiomeStage` is affected by the world structure's biome-map density.
- `BiomeDistanceStage` is affected by `DefaultTransitionDistance` and `MaxBiomeEdgeDistance`.
- `TerrainStage` is affected by biome transition distances, each biome's terrain density, and each biome's material provider.
- `PropStage #` is affected by prop runtimes with the matching index in each biome.
- `TintStage` and `EnvironmentStage` are affected by tint/environment providers.
- Prop output size is currently called out as a major contributor to output-size cost.

Optimization rules worth encoding into Overseer guidance:

- Keep `DefaultTransitionDistance` and `MaxBiomeEdgeDistance` no larger than needed.
- Prefer `Mix` for switching expensive density fields on/off, because unused branches do not need to be calculated the same way as broad `Sum`/`Min`/`Max` compositions.
- Use `YSampled` where full vertical density precision is not visible.
- Use `Cache` nodes where repeated coordinate or position queries make it worthwhile.
- Consider `SingleInstance` on exported density/vector providers when multiple imports should share the same underlying node tree.
- In generated land previews, record seed, player/location, sample count, and changed asset IDs so performance comparisons are meaningful.

## Suggested Overseer Starting Point

First read-only tools:

- `worldgen_asset_list(root?, type?)`
  - list known assets under `Server/HytaleGenerator`.
- `worldgen_asset_read(path_or_id)`
  - return sanitized JSON for a generator asset.
- `worldgen_asset_schema(type)`
  - summarize available SDK asset types and required fields from local examples.

First write tools:

- `worldgen_modifier_create(...)`
  - create additive/removal/log modifier assets, because this is narrower than editing full biome graphs.
- `worldgen_asset_copy_template(template_path, new_id, patch)`
  - copy known-good examples and apply structured patches.
- `worldgen_check_asset(json, expected_type)`
  - parse JSON, validate obvious required fields, and optionally call SDK codecs if we can wire them safely.

First run/preview tools:

- `worldgen_reload()`
  - wrapper around the server reload command/API.
- `worldgen_viewport(radius)`
  - wrapper around viewport preview.
- `worldgen_instance_spawn(instance_id)`
  - spawn or join an instance configured with HytaleGenerator.

## Speculation: Lua-Driven Worldgen Authoring

The Lua scripting interface could become a practical orchestration layer for Worldgen 2.0 without requiring the Overseer to immediately understand every low-level HytaleGenerator node type. The safest first model is: Lua scripts call high-level worldgen tools, and those tools create, patch, validate, reload, and preview worldgen assets.

In that model, Lua does not directly write arbitrary generator JSON by default. Instead it calls bridge functions like:

```lua
worldgen.copy_template("WorldStructures/Zone1_Plains1", "Synthborn_GreenHills")
worldgen.patch_asset("WorldStructures/Synthborn_GreenHills", {
  default_biome = "Plains1_Oak",
  biome_ranges = {
    { biome = "Plains1_Oak", min = -1.0, max = -0.45 },
    { biome = "Plains1_River", min = -0.45, max = -0.10 },
    { biome = "Oceans", min = 0.10, max = 2.0 }
  }
})
worldgen.reload()
worldgen.viewport(5)
```

That gives the Overseer a scriptable workflow while keeping validation and file layout inside Java-side tools. Lua becomes the planner/executor; Java remains the guardrail around SDK formats.

Possible bridge functions:

- `worldgen.list_assets(kind, prefix)`
  - list known generator assets, such as biomes, world structures, props, positions, assignments, material providers, and density graphs.
- `worldgen.read_asset(path_or_id)`
  - return a decoded/sanitized asset table.
- `worldgen.copy_template(template, new_id)`
  - clone a known-good asset from `_Assets` or the active pack.
- `worldgen.patch_asset(id, patch_table)`
  - apply a structured patch rather than letting Lua do raw string replacement.
- `worldgen.create_modifier(id, target, operations)`
  - create WorldGenModifier assets for add/remove/log operations.
- `worldgen.check_asset(id_or_table)`
  - run local structural checks and, if possible, SDK codec validation.
- `worldgen.save_asset(id, table)`
  - save only after validation passes.
- `worldgen.reload()`
  - reload worldgen assets.
- `worldgen.viewport(radius)`
  - open or refresh a preview viewport.
- `worldgen.spawn_instance(instance_id, world_structure, seed)`
  - test a named world structure in a controlled instance.

### Generating Different Lands

The first useful "land generator" should probably be template-plus-parameter based. The Overseer could choose from a small vocabulary of land archetypes, then fill parameters:

- `green_hills`
  - base terrain template: plains or forest biome.
  - parameters: hill amplitude, tree density, grass material mix, flower density, river frequency.
- `broken_highlands`
  - base terrain template: gorges/deeproot/volcanic-style assets.
  - parameters: cliff frequency, cave exposure, stone material bands, bridge/ruin prop frequency.
- `wetlands`
  - base terrain template: shore/river/ocean blend.
  - parameters: water height, mud/grass mix, reeds/trees, shallow pool frequency.
- `ancient_forest`
  - base terrain template: forest/taiga/boreal assets.
  - parameters: canopy density, old tree prefab weights, moss/leaf ground cover, clearings.
- `void_test_lab`
  - base terrain template: void/flat world.
  - parameters: platform size, block palette, prefab test pads, spawn positions.

Lua could then run a repeatable sequence:

```lua
local land = {
  archetype = "ancient_forest",
  id = "Synthborn_AncientForest_01",
  seed = "elderwood-a",
  tree_density = 0.82,
  clearing_frequency = 0.15,
  water = "low_streams",
  danger = "peaceful"
}

worldgen.generate_land(land)
worldgen.check_asset("WorldStructures/" .. land.id)
worldgen.reload()
worldgen.spawn_instance("wg_preview_" .. land.id, land.id, land.seed)
```

Under the hood, `generate_land` should expand into deterministic operations:

1. Pick templates for world structure, biome, density, assignments, and props.
2. Clone templates into a generated asset pack namespace.
3. Patch numeric ranges, prefab weights, material IDs, seeds, and spawn positions.
4. Save generated assets.
5. Validate all referenced asset IDs exist.
6. Reload and open a preview.

This is much more realistic than asking the Overseer to invent full node graphs at first. Once we have enough examples and validation, the Overseer can graduate from parameterized generation to graph composition.

### Training The Overseer Into A Worldgen 2.0 Expert

Yes, we can train the Overseer toward being a Worldgen 2.0 expert, but it should be done as a tool-backed expert, not a memory-only expert. The right pattern is retrieval plus examples plus validators.

Useful training assets:

- A compact worldgen API/reference document generated from SDK references.
- A catalog of known-good assets from `_Assets/Server/HytaleGenerator`.
- A set of named archetype recipes, each with input parameters and generated files.
- A troubleshooting guide for common validation failures.
- A before/after library of generated land specs and screenshots.
- A glossary of node types: density functions, material providers, prop distributions, scanners, positions, assignments, and world structures.

The Overseer should be able to ask its own tools for docs:

```lua
local docs = worldgen.docs("PropDistribution")
local example = worldgen.example("Assignments/Plains1/Plains1_Oak_Trees")
local schema = worldgen.schema("WorldStructure")
```

Then it can produce scripts with a loop like:

1. Read relevant docs and examples.
2. Draft a land specification.
3. Generate or patch assets through bridge functions.
4. Validate references and JSON shape.
5. Preview the land.
6. Summarize what changed and what to inspect in-game.

This gives us a feedback loop: every successful generated land becomes a new example the Overseer can retrieve later. Every failed validation becomes a rule or test.

### Safety Modes

The Lua bridge could expose worldgen work in modes:

- `read_only`
  - list/read/docs/schema only.
- `scratch_pack`
  - write generated assets only into a temporary/generated pack namespace.
- `preview`
  - write, reload, and spawn preview instances, but do not alter live/default instances.
- `commit`
  - promote generated assets into a named project pack.
- `yolo`
  - allow broad edits, direct patches, and live reloads after logging a full diff.

For now, `scratch_pack` plus `preview` is probably the right default. It gives the Overseer freedom to experiment without corrupting base assets.

### Main Risk

The main risk is pretending that Worldgen 2.0 is just JSON generation. The extracted files are node graphs backed by SDK codecs, asset maps, references, and editor metadata. A naive script can easily create valid JSON that is invalid worldgen.

The bridge should therefore prefer:

- template cloning over blank generation.
- structured patching over raw text editing.
- SDK codec validation where possible.
- reference checks before save.
- preview instances before promotion.

## Open Questions

- Where exactly are instance assets stored in our current project/server layout?
- Can our plugin call the HytaleGenerator create/viewport/reload logic directly, or should we route through commands?
- Can we access SDK codecs at runtime to validate generated asset JSON before saving it?
- Does the node editor require `$NodeEditorMetadata`, or are runtime fields enough?
- How does live reload behave with assets produced by a running server plugin?
- Are worldgen modifier assets loaded from normal asset packs, mod data, or a dedicated modifier path?
- What is the minimum valid worldgen asset pack we can generate and visit?

## Next Experiments

1. Locate a live `Server/Instances` asset in the current server/mod pack and confirm `WorldGen.Type = HytaleGenerator`.
2. Run or inspect `/worldgen reload`, `/viewport --radius 5`, and any HytaleGenerator create commands on `macbook-server`.
3. Build a tiny copied-template asset pack from local `_Assets` examples.
4. Try a non-destructive modifier asset first, ideally `LogOp`, to confirm load paths and targets.
5. Add read-only Overseer tools to list/read worldgen assets before adding write tools.
6. Add a validator that checks JSON shape locally, then investigate SDK codec validation.
