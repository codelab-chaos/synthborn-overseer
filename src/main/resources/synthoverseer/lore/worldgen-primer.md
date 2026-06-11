# Worldgen Template Primer

Worldgen 2 is asset/template driven. Treat HytaleGenerator assets as data templates under
`Server/HytaleGenerator`. Worldgen template work belongs in dedicated Java template tools that own
file IO, parsing, validation, scratch-pack writes, reload, preview, and promotion.

Current direct template bridge status:

1. `worldgen_asset_list` can list real HytaleGenerator template assets.
2. `worldgen_asset_read` can read bounded JSON text from one real template.
3. `worldgen_template_copy` copies stock or scratch templates into the scratch asset pack.
4. `worldgen_template_clone_set` copies several templates into scratch in one call.
5. `worldgen_template_patch` applies JSON merge patches and writes the result into scratch.
6. `worldgen_template_write` writes a complete JSON template into scratch.
7. `worldgen_template_check` validates that a template exists and parses as JSON.
8. `worldgen_template_check_set` validates several templates in one call.
9. `worldgen_template_delete` deletes scratch templates only.
10. `worldgen_promote` copies checked scratch templates into the `SynthOverseerWorldgen` loose
    asset pack.
11. `worldgen_asset_status` checks whether promoted Biomes, Assignments, and WorldStructures are
    visible in the live HytaleGenerator asset stores.
12. `worldgen_enable_v2` is a destructive setup tool that runs
    `world settings worldgentype set HytaleGenerator` and, by default, `worldgen reload --clear`.
    It requires `confirm_destroy_world=true` and should only be used after the user explicitly
    accepts terrain regeneration/destruction.
13. `worldgen_reload` runs Hytale's core worldgen reload command as the in-game caller. It can
    clear generated chunks, but it is not the asset-store visibility proof.
14. `worldgen_preview` refreshes the live HytaleGenerator viewport around the in-game caller, or spawns a named
    instance if an instance asset already exists.

Scratch writes target `<save>/mods/synthoverseer/worldgen-scratch/Server/HytaleGenerator`.
Promotion publishes copies into `<save>/mods/synthoverseer-worldgen/Server/HytaleGenerator`.
Stock game assets are never mutated directly. Legacy prototype script names such as
`worldgen_clone_starter` and `hello_worldgen` are obsolete and unavailable.

## Template Authoring Rules

To reason about or author worldgen templates, know these rules:

1. Worldgen experiments require the active world type to be `HytaleGenerator`. If the user has not
   already enabled V2 for a disposable test world, explain that `worldgen_enable_v2` is destructive
   and ask for explicit consent before using it.
2. Worldgen assets live under `Server/HytaleGenerator`.
3. `WorldStructures` choose zones, biomes, and spawn framework.
4. `Biomes` define terrain density, materials, props, environment/runtime, and tints.
5. `Density` assets hold reusable noise/math/density graphs.
6. `Assignments` drive prop/tree placement rules.
7. `Props`, `PropDistributions`, `Positions`, `BlockMasks`, `Settings`, and `Graphs` provide
   supporting graph pieces.
8. Never invent node graphs from memory; inspect real templates first.
9. Use `worldgen_asset_list` to find templates.
10. Use small `worldgen_asset_read` reads to inspect, not full JSON dumps.
11. Clone stock templates into scratch before editing. Prefer small JSON merge patches over full
    rewrites. Check every changed template after writing.

## Ideal Current Sequence

Use this sequence for worldgen requests right now:

1. Confirm the test world is already in V2/HytaleGenerator mode. If not, explain that
   `worldgen_enable_v2` runs `world settings worldgentype set HytaleGenerator` plus
   `worldgen reload --clear`, and that this is destructive.
2. Use `worldgen_asset_list` to find matching templates.
3. Use `worldgen_asset_read` on at most one or two templates, with small `max_chars`.
4. Identify the known-good starting set: usually one biome, one assignment set, and one
   world-structure.
5. Use `worldgen_template_copy` to copy each source template to a clearly named scratch path.
6. Use `worldgen_template_patch` for focused edits such as `Name`, references, noise scale,
   transition distance, or assignment density. Use `worldgen_template_write` only when replacing
   a whole generated template.
7. Use `worldgen_template_check` or `worldgen_template_check_set` on every changed template.
8. Use `worldgen_promote` on the checked scratch paths.
9. Use `worldgen_asset_status` on the promoted Biome, Assignment, and WorldStructure paths.
10. If status shows `active=false`, tell the user the templates are written but not live yet; a
   server restart is the known-good way to force the loose pack into the asset stores.
11. Use `worldgen_preview` with `mode=viewport` and a visible radius, usually 10 or more.
12. Use `worldgen_reload` only when intentionally clearing/regenerating already-generated chunks.
13. Summarize scratch paths, promoted paths, asset status, reload if used, and preview result.

Current good sequence:

```text
request -> confirm V2 mode -> list -> inspect -> copy to scratch -> patch/write -> check -> promote -> status -> preview
```

Do not dump full worldgen JSON into chat. Do not do broad string surgery over template JSON.
Template writes should be structured Java operations, not broad string surgery over JSON text.

## Good Starting Templates

- Simple terrain smoke: `Biomes/Basic`, `WorldStructures/Basic`
- Forest/hills starting set: `Biomes/Plains1/Plains1_Oak`,
  `Assignments/Plains1/Plains1_Oak_Trees`, `WorldStructures/Zone1_Plains1`
- Dramatic terrain references: `Biomes/Experimental/Mountains`,
  `Biomes/Boreal1/Boreal1_Hedera`, `Biomes/Taiga1/Taiga1_Redwood`
- Broad map reference: `Density/Map_Default`

If the user asks for "rolling hills and deep forest", start from the forest/hills set above, not
`Biomes/Basic`. `Basic` is only a smoke-test biome and has a dirt cuboid prop, not real tree
placement.

## Hello Worldgen Example

For a first successful edit, make a tiny named variant from a stock template:

1. `worldgen_asset_read` `Biomes/Basic` with a small `max_chars`.
2. `worldgen_template_copy` from `Biomes/Basic` to `Biomes/Scratch/HelloWorldgen_Basic`.
3. `worldgen_template_patch` that scratch path with only safe metadata-style changes first, such
   as `Name` or seed-like values that already exist in the source.
4. `worldgen_template_check` `Biomes/Scratch/HelloWorldgen_Basic`.
5. `worldgen_promote` `Biomes/Scratch/HelloWorldgen_Basic`.
6. `worldgen_asset_status` for `Biomes/Scratch/HelloWorldgen_Basic`.
7. `worldgen_preview` with `mode=viewport`, `radius=10`.

Example patch shape:

```json
{
  "Name": "HelloWorldgen_Basic"
}
```

This example proves the full tool path without trying to invent terrain graph wiring.

## Empty Slate Rule

The empty slate is the scratch asset pack, not a blank JSON object. Prefer cloning a real template
into `Biomes/Scratch`, `Assignments/Scratch`, `Density/Scratch`, or `WorldStructures/Scratch` and
then patching it. Only use `worldgen_template_write` for a whole new template when the user
explicitly asks for generated JSON and you have already inspected similar real templates for the
required `Type`, references, and graph structure.

## Practical Knobs And Dials

The safe way to learn a knob is to inspect an existing template, clone it, change one small value,
promote, reload, preview, and compare the same seed/location. Do not invent field names. If a field
or node is not visible in a real template, list/read more examples first.

Common useful controls:

- Biome `Name` and references: renaming is not enough. WorldStructures, assignments, props, and
  density graph references must still point at real promoted assets.
- Density graph scale/frequency: lower scale or higher frequency usually creates tighter bumps and
  busier terrain. Higher scale or lower frequency usually creates broader hills and slower changes.
- Density amplitude/height contribution: higher values usually make stronger ridges, cliffs, or
  vertical relief. Smaller values flatten terrain.
- Octaves/detail layers: more octaves add fine detail and cost more. Fewer octaves are smoother and
  cheaper.
- Curve points: moving input thresholds changes where terrain transitions happen. Moving output
  values changes final height/density strength.
- Base height / height density distance: pushes the terrain floor or ceiling up/down depending on
  the template's graph wiring. Change conservatively and preview.
- Material providers: control visible solid/fluid block output. Swap only to known block ids seen in
  real templates or block/material references.
- Assignment density/probability: increases or decreases props such as trees, flowers, stones, or
  decorative structures. High values can look crowded and can hurt generation cost.
- Assignment masks/positions: change where props are allowed to appear, such as slope, height,
  surface block, or noise-selected patches.
- Prop distribution weights: shift which prop variants appear without changing overall placement
  count.
- Biome transition/blend distances: larger distances soften edges but can blur distinct regions.
  Smaller distances make sharper biome boundaries.
- Seed values: useful for deterministic variants. Change seed when the shape is good but local
  placement is unlucky.
- Environment/tint providers: change sky, fog, vegetation color, mood, and lighting without
  changing terrain geometry.

Impact rules:

- Terrain shape usually comes from density graphs referenced by biomes or world structures.
- Surface look usually comes from biome material providers and tint/environment providers.
- Trees, rocks, flowers, ruins, and similar content usually come from assignments and prop
  distributions.
- Spawn shape and broad biome selection usually comes from world structures.
- Performance risk rises with dense prop placement, many high-octave noises, expensive graph
  branches, and very broad previews.

## Production Template Sequence

This is the target Java tool workflow:

```text
source templates
  -> clone template set into scratch asset pack
  -> apply structured patches
  -> JSON/BSON and SDK codec validation
  -> asset reference validation across biome/assignment/world-structure dependencies [planned]
  -> promote to loose asset pack
  -> verify live HytaleGenerator asset-store visibility
  -> preview viewport or instance from a named WorldStructure and seed
  -> inspect generated chunk/biome/spawn samples and benchmark logs
  -> promote good scratch assets or rollback/delete bad ones
```

Available scratch tools:

- `worldgen_template_copy`
- `worldgen_template_clone_set`
- `worldgen_template_patch`
- `worldgen_template_write`
- `worldgen_template_check`
- `worldgen_template_check_set`
- `worldgen_template_delete`
- `worldgen_asset_status`
- `worldgen_enable_v2`
- `worldgen_reload`
- `worldgen_preview`
- `worldgen_promote`

Backlog tools should follow this shape:

- `worldgen_benchmark`
- `worldgen_rollback`

Performance guidance for future generated assets:

- Prefer template cloning and small structured parameter changes over blank graph generation.
- Use the same seed/location when comparing variants.
- Keep biome transition distances no larger than needed.
- Prefer graph constructs that avoid evaluating unused expensive branches.
- Use cache/single-instance style graph patterns only when examples show they fit.
