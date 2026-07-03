# Overseer The Creator

## Vision

The Overseer should be able to:

1. **Design** a building with a chosen style and palette, given a one-sentence intent ("a small shack near my home, mostly wood").
2. **Build** it in the world from those constraints.
3. **Accept feedback** from the player ("too tall, swap stone for wood, add a window facing south") and iterate the design.
4. **Save** the result as a prefab in a catalog with metadata (style, palette, dimensions, rating, comments).
5. **Recall and reuse** prefabs from the catalog — placing them, rotating them, composing them into clusters.
6. **Scale up** the same mechanism to villages and towns: lay paths, allocate plots, place prefabs with spacing rules, vary palettes to suggest neighbourhoods.

This is the north-star use case for the Overseer's write-side tools. Everything we've built so far (sonar, prospect_blocks, place_blocks, exec_command, label resolver, lore primer) feeds into it.

## Why This Is Hard (And What Works With LLMs)

LLMs don't author block coordinates well. Asking "place blocks for a 5x5 shack" yields confidently-wrong (x,y,z) lists with overlapping voxels, off-by-one walls, and roofs that float. The trick is **not letting the LLM author primitives** — let it author *intent at the right level of abstraction*, and let the plugin code translate that intent into real block placements.

Techniques that translate well to LLM-driven construction:

### 1. Structured Intermediate Representation

The LLM emits a **BuildingSpec** JSON, not block coordinates. Schema-constrained so the LLM can't author garbage — every field is typed, every choice comes from an enum.

```json
{
  "name": "victorian_corner_townhouse",
  "style": {
    "label": "Late Victorian",
    "description": "Two-story brick base with wood upper, steep front gable, dormer window above the door, vertical trim accents",
    "vibe_tags": ["urban","ornate","historical"]
  },
  "footprint": { "length": 5, "width": 5 },
  "height": 7,
  "walls":   { "primary": "Rock_Stone_Brick", "accent": "Wood_Plank_Oak" },
  "floor":   "Wood_Plank_Oak",
  "roof":    { "shape": "gabled", "block": "Rock_Stone_Brick", "pitch_blocks": 3 },
  "openings": [
    { "type": "door",   "wall": "south", "offset": 2, "block": "Door_Iron" },
    { "type": "window", "wall": "south", "offset": 0, "size": 1, "block": "Glass_Clear", "y_from_floor": 1 },
    { "type": "window", "wall": "south", "offset": 4, "size": 1, "block": "Glass_Clear", "y_from_floor": 1 },
    { "type": "window", "wall": "south", "offset": 2, "size": 1, "block": "Glass_Clear", "y_from_floor": 5 }
  ]
}
```

> *Block ids in the JSON examples throughout this document are illustrative — they show the shape the LLM emits, not the live registry. Real ids (e.g. `Wood_Softwood_Planks`, `Rock_Sandstone_Brick`, `Furniture_Crude_Door`) come from `<plugin>/block_roles.json` (Story 4.2), with the live `BlockType.getAssetMap()` as the source of truth. SpecCompiler (Story 4.3) validates every id at materialise time.*

The `style` block is the LLM's interpretation captured as data. Future tools (catalog search, variation generators, village planners) reason over the `label` + `description` + `vibe_tags`, not over a hard-coded palette id.

A pure renderer takes this spec → calls `place_blocks` (or a future bulk-build tool) → buildings come out predictable, bounded, validated. The LLM's job is to pick coherent values, not to do voxel math.

### 2. Styles Are LLM-Interpreted, Not Pre-Authored

A **style** is whatever the player says it is — "Victorian", "Tudor", "Brutalist", "Cottagecore", "post-apocalyptic shack", "Elven outpost". The Overseer interprets the term using its training (steep gables for Victorian, exposed timber for Tudor, board-and-batten for Cottagecore, …) and picks blocks from the live Hytale catalog that fit. We do **not** pre-author a styles/*.json palette file for every aesthetic the universe contains.

What we DO pre-author is a **block role catalog** — a structural categorisation that helps the LLM keep grid-aligned regardless of style:

```json
{
  "wall_blocks":      ["Wood_Plank_Oak","Rock_Stone","Rubble_Stone","Rock_Stone_Brick","Wood_Trunk_Oak", ...],
  "roof_blocks":      ["Wood_Plank_Oak","Rock_Stone_Brick","Roof_Shingle_Clay", ...],
  "floor_blocks":     ["Wood_Plank_Oak","Rock_Stone","Carpet_Wool_Red", ...],
  "door_blocks":      ["Door_Crude","Door_Iron","Door_Wood_Tudor", ...],
  "window_blocks":    ["Glass_Clear","Glass_Stained_Blue", ...],
  "decorative_blocks":["Furniture_Chest_Crude_Small","Candle_Wax", ...]
}
```

The role catalog is harvested once from `BlockType.getAssetMap()` and refreshed when Hytale ships new blocks. The LLM picks `{walls: "Rock_Stone_Brick", roof: "Roof_Shingle_Clay", door: "Door_Iron"}` for "Victorian" because *it knows what Victorian looks like* and *those are the closest matches in the wall/roof/door buckets*. We validate the block ids exist; we don't second-guess the LLM's aesthetic.

This is the key shift from "operator pre-defines aesthetics" to **"the LLM's cultural knowledge becomes a usable design surface as long as we constrain it to real placeable blocks in the right structural role."**

The style **interpretation** the LLM produces becomes the artifact we store on the prefab (see the catalog schema below) — natural-language description plus the extracted feature notes, so future generations can riff on the same aesthetic without re-deriving it.

### 3. Iterative Refinement Loop

Single-shot generation rarely produces what the player wanted. The loop is the feature:

```
1. Player: "build me a small shack here"
2. Overseer: proposes BuildingSpec (no blocks placed yet)
3. Player: reviews — accept / reject / "make it shorter / change palette / add a window"
4. Overseer: emits revised spec
5. Loop 3-4 until accepted
6. Overseer: materializes the spec (places blocks)
7. Player can still: "actually move it 2 blocks east", "undo", "save it as prefab"
```

This loop wants two new tools:
- `propose_building({intent, location, constraints?}) → BuildingSpec` — design only, no placement.
- `materialize_building({spec, origin}) → {placed_blocks, undo_handle}` — places.

Plus a built-in conversation mode where the LLM remembers the current `BuildingSpec` across turns until the player commits or cancels.

### 4. Tool-Decomposition With Undo

Place-then-iterate is risky in a voxel world. Two mitigations:

- **Dry-run preview**: `propose_building` returns a textual + bounding-box summary the player can mentally check before any blocks land.
- **Undo handles**: every materialisation records the prior block state for the affected region (Hytale's `BlockSelection.place` is documented as undo-able). Player says "undo" → revert.

### 5. Symmetry Primitives

Buildings have repetition. Author one quadrant, mirror it. Author one wall pattern, rotate it 4×. The LLM specifies the unique part; the renderer expands.

Spec fields like `"mirror_along": "z"` and `"rotational_symmetry": 4` save tokens AND produce more coherent geometry than the LLM authoring 4 wall lists manually.

### 6. Prefab Catalog As Memory

Once a build is good, save it. The catalog is more than storage — it's the Overseer's **learned preferences**:

```json
{
  "id": "victorian_corner_townhouse_v1",
  "saved_at": "2026-05-28T20:14:32",
  "saved_by": "Gigantomancer",
  "style": {
    "label": "Late Victorian",
    "description": "Two-story brick base with wood upper, steep front gable, dormer window above the door, vertical trim accents",
    "vibe_tags": ["urban","ornate","historical"]
  },
  "footprint": [5, 5],
  "height": 7,
  "blocks_used": 187,
  "tags": ["residence","two_story","historical"],
  "rating": 5,
  "comments": [
    "The dormer above the door is the move. Wouldn't change anything."
  ],
  "prefab_path": "synthoverseer/buildings/victorian_corner_townhouse_v1.prefab.json"
}
```

Note: `style` is stored as the full interpretation block, not just an id. This lets the catalog be searched by label ("show me my Victorian builds"), by tag ("urban"), or by free-text description ("anything with steep gables"). The original `BuildingSpec` is also kept (see `spec` field below) so future variants can riff on the same intent.

Catalog file: `<save>/mods/synthoverseer/prefab_catalog.json`. Append-only history, rating modifies in place. Comments accumulate.

The LLM can be primed with the top-rated entries each turn (small token cost: id + style + tags + summary) so it suggests proven designs first. **This is how the Overseer "learns" without retraining**: prompts grounded in the operator-rated catalog.

### 7. Composition Rules For Villages

Once the catalog has a few buildings, scaling to a village is mostly:

- **Plot allocation** — given a region, divide into building plots with paths between.
- **Style coherence** — pick a "village style" (e.g. `rustic_mixed` primary, `crude_stone` for watchposts), restrict prefab choices to that style.
- **Spacing rules** — minimum gap between buildings, path connections, plaza in centre.
- **Variation** — rotate prefabs, mirror, vary palette accent per building so the village doesn't look stamped.

This becomes a higher-level tool — `plan_village({center, radius, style, building_count, plot_size?})` — that emits a *plan* (list of prefab placements with origins + rotations + per-building palette overrides) which then runs through the same materialize pipeline.

## Two-Layer Storage: Hytale Native Prefabs + Our Spec Sidecar

The realized building (the actual block placements) is stored in **Hytale's native prefab format** — not a custom format we invent. That gives us four things for free:

1. **Editor compatibility** — `/prefab list`, `/prefab paste`, `/editprefab` all work on what the Overseer saves. Players can edit our outputs with the stock tools.
2. **Future-proof serialisation** — when Hytale updates the format, our saves migrate alongside the official prefabs.
3. **Massive seed catalog** — `_Assets/Server/Prefabs/` ships **7,825** native prefabs already authored by Hypixel (cave formations, blocksets, geysers, hives, …). We can ingest a subset as starter catalog entries with style interpretations we tag onto them, and the LLM riffs on real Hytale aesthetic from day one.
4. **No coordinate format reinvented** — the on-disk block list is small, append-only, and Hytale-validated.

The actual on-disk file is shaped like (real example from `_Assets/Server/Prefabs/Cave/Formations/Rock_Sandstone/Ceiling/...`):

```json
{
  "version": 8,
  "blockIdVersion": 11,
  "anchorX": 1, "anchorY": 20, "anchorZ": 1,
  "blocks": [
    { "x": -1, "y": 8,  "z": 0, "name": "Rock_Sandstone" },
    { "x": -1, "y": 9,  "z": 0, "name": "Rock_Sandstone" },
    ...
  ]
}
```

Block list with coordinates relative to an anchor. Simple, complete.

Our `BuildingSpec` is therefore **not the storage format** — it's the **intent layer the LLM authors and revises**. It lives only:

- In conversation memory during the iteration loop (per-player current spec)
- Inlined in the catalog sidecar (so future variants can re-derive from the original intent, not re-extract intent from placed blocks)

The flow at save time:

```
BuildingSpec ──(materialize)──▶ BlockSelection ──(PrefabStore.saveServerPrefab)──▶ <save>/Prefabs/synthoverseer/<id>.prefab.json
                                       │
                                       └──(metadata write)─▶ <save>/mods/synthoverseer/prefab_catalog.json (includes spec, style, rating, comments, pointer to the .prefab.json above)
```

At load time, `PrefabStore.getServerPrefab(id)` retrieves the blocks; our catalog sidecar provides the style description, rating, and original spec for variation work.

### Seeding from Hytale's Built-In Catalog

A one-time ingestion script can:

1. Walk `_Assets/Server/Prefabs/` (or a subset like `Structures/` once we identify which subtree is most building-like).
2. For each `.prefab.json`, derive: bounding box, block count, dominant materials.
3. **Have the Overseer LLM, in batch mode, write a `style: {label, description, vibe_tags}` interpretation for each prefab** based on its block composition and category path (`Cave/Formations/Rock_Volcanic` → "volcanic cave formation, jagged, dark"; `Structures/Village/...` → whatever Hytale ships).
4. Insert each as a read-only catalog entry tagged `source: "hytale_builtin"`.

Now Phase 5 (catalog-primed generation) has thousands of professionally-authored reference points immediately. The Overseer says "I'll start from `cave_volcanic_chamber_004` and add a doorway" rather than designing a cave chamber from scratch.

## Catalog Schema

Two files per prefab:

- **`<save>/Prefabs/synthoverseer/<id>.prefab.json`** — Hytale's native format (block list + anchor). Written by `PrefabStore.saveServerPrefab(...)`. Editor-compatible.
- **`<save>/mods/synthoverseer/prefab_catalog.json`** — our sidecar metadata: style interpretation, rating, comments, original `BuildingSpec`, pointer to the .prefab.json above.

The sidecar shape:

```json
{
  "version": 1,
  "prefabs": [
    {
      "id": "victorian_corner_townhouse_v1",
      "style": {
        "label": "Late Victorian",
        "description": "Two-story brick base with wood upper, steep front gable, dormer window above the door, vertical trim accents",
        "vibe_tags": ["urban","ornate","historical"]
      },
      "footprint": [5, 5],
      "height": 7,
      "blocks_used": 187,
      "tags": ["residence","two_story","historical"],
      "rating": 5,
      "comments": [
        { "by": "Gigantomancer", "at": "2026-05-28T20:14:32", "text": "The dormer above the door is the move." }
      ],
      "saved_at": "2026-05-28T20:14:32",
      "saved_by": "Gigantomancer",
      "prefab_path": "synthoverseer/buildings/victorian_corner_townhouse_v1.prefab.json",
      "spec": { "...the original BuildingSpec for re-derivation..." }
    }
  ]
}
```

Notes:
- `spec` is the original BuildingSpec — keeping it lets future variants riff on the same design without re-deriving from the placed blocks.
- `prefab_path` is the Hytale-native serialised prefab (whatever `PrefabStore.saveServerPrefab` writes).
- `tags` are the LLM's surface for catalog search — "find me a shelter prefab" matches by tag.

## Scaling Up: From Buildings To Villages To Regions

The same authoring pattern (LLM emits high-level intent → plugin compiles deterministically → multi-layer validation → patch-based iteration) repeats at every scope. Only the vocabulary changes:

| Scope | LLM authors (intent) | Plugin compiles to (placements) | LLM's job is mostly | Plugin's job is mostly |
|---|---|---|---|---|
| **Building** | `BuildingSpec` — footprint, style, openings | Hytale `.prefab.json` block list | Choosing materials, openings, style interpretation | Mechanical wall/floor/roof generation, schema validation |
| **Village** | `VillagePlan` — buildings, theme, plaza, paths | List of `(prefab_id, origin, rotation, palette_override)` placements + path block lists | Composition, theme coherence, naming, role assignment | Terrain analysis, plot allocation, path routing, collision avoidance |
| **Region / biome** | `RegionTheme` — village count, road network, biome-cultural mapping | List of villages + connecting roads + landmark prefabs | Where cultures live, road topology intent | Long-distance pathfinding, biome-respecting placement |

At the village level the LLM stops authoring walls and starts authoring **roles + relative positions + style coherence**. It says "smithy in the NE, well in the centre, three cottages around the well, a barn at the south edge" — and the plugin's compiler handles "where exactly does the smithy fit given the slope, how does the path from the cottages to the well route around it, what rotation faces the cottages toward the plaza."

### VillagePlan sketch

```json
{
  "name": "eldermill",
  "intent": "small farming hamlet around a central well",
  "style_theme": {
    "label": "Late Medieval Wattle",
    "description": "wattle-and-daub walls, thatched roofs, exposed timber, rough-hewn paths",
    "vibe_tags": ["rural","historical","wattle"]
  },
  "anchor_position": [-145, 121, 158],
  "approximate_radius": 30,
  "central_feature": { "kind": "well", "prefab_ref": "well_round_stone_v1" },
  "buildings": [
    { "role": "main_house",   "prefab_ref": "wattle_cottage_2story_v1", "near": "central", "facing": "central",  "min_spacing": 8 },
    { "role": "barn",         "prefab_ref": "wattle_barn_v1",           "near": "NE",      "facing": "central",  "min_spacing": 10 },
    { "role": "chicken_coop", "prefab_ref": "coop_small_v1",            "near": "main_house", "min_spacing": 4 },
    { "role": "smithy",       "prefab_ref": "smithy_stone_v2",          "near": "edge",    "facing": "central",  "min_spacing": 8 }
  ],
  "paths": { "kind": "auto", "block": "Rubble_Stone" }
}
```

Note what the LLM *doesn't* author: exact coordinates, rotation degrees, path waypoints. Those are computed.

What the LLM *does* author: roles, prefab choices, relative directions ("NE", "near main_house", "edge"), facing intent ("face the central plaza"), style coherence theme that cascades to per-building palette decisions.

### Terrain awareness as compiler input

Before the village compiler picks plot positions, it runs a **terrain pre-scan** of the anchor region — basically `query_surroundings` (sonar) + per-column floor-height extraction over the village radius. The output is:

- Buildable area: flat-enough patches with no water / no slope
- Avoid-zones: water, cliffs, existing structures, the player's home if marked
- Path-friendly corridors: low-grade connections between buildable patches

The LLM never sees raw voxel data at village scope. It sees structured terrain features ("there's a 12×8 flat area to the NE, slope rises to the W, water 8 blocks south"). That's authored as part of the village compiler's pre-flight, and surfaces to the LLM if the proposed plan doesn't fit ("the smithy you placed near 'edge SE' doesn't fit — the only flat area there is 5×5 and the smithy footprint is 7×6. Want me to swap to `smithy_compact_v1` (5×5) or move it?").

### Plot grid as scaffolding

Free-form coordinate placement is hostile to LLM reasoning. Plot grids aren't:

1. Compiler divides the buildable area into a grid of plot cells (size = max prefab footprint + min spacing).
2. Each cell is identified by `(grid_x, grid_y)` and tagged with metadata (slope, buildable, adjacent to path, …).
3. LLM places buildings by picking cells, not coordinates. "Smithy in (2, 0)", "well in (0, 0)".
4. Compiler resolves cell → world coords + rotation → prefab placement.

This is identical in spirit to how the building-level compiler resolves a `BuildingSpec` opening (`{wall: south, offset: 2}`) into world coordinates — the LLM's intent stays in a human-scale coordinate system and the compiler does the math.

### Iteration patterns at village scope

The same patch-based feedback model:

- "Move the smithy two cells south" → patch the plan, recompile path routing.
- "Replace the barn with a bigger one" → swap `prefab_ref`, re-fit, possibly fail back to the LLM if the new footprint conflicts.
- "Add a tavern in the SE corner" → LLM picks a tavern prefab, compiler tries to place it.
- "This village feels too crowded" → increase global `min_spacing`, recompile layout.
- "Make it more medieval" → update `style_theme.description`; per-building palette variation re-derives on next render.

### Region-level (future)

`RegionTheme` is the same pattern again at biome scope: the LLM authors "three villages along a river, a port at the coast, a watchtower on the hill, road network connecting them"; the compiler does the long-distance pathfinding and per-village placement. We don't need to think about this layer until the village layer is comfortable. But knowing the pattern repeats means the village work won't paint us into a corner.

---

## Phased Rollout (Start Small)

The user's instinct is right — start tiny, lock in the loop, then scale. Suggested phases, each a sprint-board story:

### Phase 1: Block Role Catalog

- Harvest the live block registry via `BlockType.getAssetMap()` and bucket every block id by structural role: `wall_blocks`, `roof_blocks`, `floor_blocks`, `door_blocks`, `window_blocks`, `decorative_blocks`.
- Persist at `<save>/mods/synthoverseer/block_roles.json`; regenerate on plugin startup if the asset map differs from the cached version (i.e. after a Hytale update).
- Add a `list_block_roles({role?})` tool so the LLM can pull "what's available as a wall block?" without dumping 4254 ids into its prompt.
- No style files. Styles are free-text interpretations; the role catalog is what keeps the LLM's block choices grid-aligned and structurally sane.

### Phase 2: Single-Building Tool With Schema-Constrained Spec

- `propose_building({intent, style, max_footprint})` — LLM authors a BuildingSpec.
- `materialize_building({spec, origin, rotation?})` — renders the spec into block placements.
- v0 shapes only: rectangular footprint, flat or single-pitch roof, one door, optional 1-2 windows.
- Hard caps: 7×7 footprint, 6 high, 200 blocks total. We're testing the loop, not the architecture.

### Phase 3: Feedback Conversation Mode

- Per-player in-memory `current_spec` while a build conversation is active.
- Tools: `revise_spec(diff)` (delta to current spec), `commit_spec()` (materialize), `cancel_spec()` (drop without placing).
- Player conversational UI: "shorter, swap the stone for wood, add a window" → LLM emits a `revise_spec` call.

### Phase 4: Save And Recall

- `save_prefab({name, region})` → writes prefab + catalog entry with the spec inlined.
- `list_prefabs({style?, tag?})` → catalog search.
- `place_prefab({id, origin, rotation?})` → instantiate.
- `rate_prefab({id, rating, comment?})` → feedback into the catalog.

### Phase 5: Catalog-Primed Generation

- When the player says "build me a Victorian house", a pre-step searches the catalog by `style.label`, `style.description`, and `vibe_tags` for the top-rated matches (semantic match optional — substring is fine for v0).
- The LLM gets those entries (id, style label, description, footprint, rating, top comment) injected into the prompt as "here's what's worked before for this style."
- LLM either reuses an existing prefab (and maybe tweaks), or designs a new one with the prior style descriptions as inspiration. The original `BuildingSpec` of any reused prefab is available for derivation.
- Low-rated entries get filtered out so the LLM isn't pulled toward known-bad patterns. The Overseer effectively learns style preferences through operator ratings.

### Phase 6: Variations And Symmetry

- Mirror, rotate, palette-substitute (`replace_block_in_spec({from, to})`) — cheap ways to multiply the catalog without authoring new specs.
- "Five variants of the starter shack" becomes a one-tool call, not five generation rounds.

### Phase 7: Composition (Village Layout)

- `plan_village({center, radius, style, building_count})` → list of `{prefab_id, origin, rotation, palette_override}`.
- Spacing rules and pathfinding done in plain code; LLM picks the prefabs and the style coherence.
- Materialise with the same pipeline as single buildings.

### Phase 8: Catalog Browser UI

- `/os ui` panel mode: list prefabs with previews (block-count, footprint), in-page rate/comment controls.
- Spec history view: see all revisions of a given prefab.

## What's Already In Place

- `place_blocks` — single, row, column, wall, always-overwrite write tool. Foundation for the renderer.
- `prospect_blocks` — finds resources, useful for "is there enough stone nearby to build this?"
- `query_surroundings` — sonar tells us ground level + nearby walls so we can place buildings on plausible terrain.
- `exec_command` — dispatches `/prefab` and other Hytale built-ins; we can hook into the editor flow if useful.
- `read_server_log` — diagnostic loop when something goes wrong during a build.
- Label resolver covers 4254 item/role names — substitutes ids → display names in any conversation about a build.
- **Prefab API + 7,825 built-in prefabs** (Spike 3.9): `PrefabStore.getServerPrefab`, `BlockSelection.place`, `PrefabStore.saveServerPrefab`. Hytale's native `.prefab.json` format is what we use for storage — no custom serialisation. Built-ins under `_Assets/Server/Prefabs/` are a massive seed catalog we can ingest with Overseer-authored style interpretations to give Phase 5 a head start.

## Open Design Questions

Before code, decide:

- **Where do styles live?** File on disk (operator edits) vs hard-coded in the plugin vs LLM-authored? Lean toward files on disk so operators can add palettes without recompiling.
- **How does the LLM see the block catalog?** Per-style palette (small) or full registry (huge)? Per-style only — keeps prompts tight.
- **Spec storage location**: `prefab_catalog.json` is one file, gets unwieldy at 100+ entries. Maybe shard per-style or per-month.
- **Per-player vs server-wide catalog?** Probably server-wide for v0 (one save = one Overseer's memory); add per-player scoping if multiple players are doing creative work on the same world.
- **Rating drift**: if one player rates a prefab 1 star and another rates 5, what shows? Average vs newest vs per-player. Probably average + count for v0.
- **Conversation mode UX**: chat-driven (every `/os` carries the current spec) vs `/os ui` modal (the spec lives in the page state). Probably `/os ui` once we have proper conversation persistence — chat-only loses state between disconnects.

## Risks And Mitigations

- **LLM hallucinates block ids not in the palette.** Mitigation: hard-validate every block id in the spec against the chosen style's palette before placement. Reject the spec with a structured error the LLM can recover from.
- **Buildings clip into existing terrain or each other.** Mitigation: pre-flight check — read voxels at the target region, refuse if non-air present (or operator override `--overwrite-terrain`).
- **Player loses their last build.** Mitigation: every materialise records an undo snapshot, kept for N minutes or until the next materialise.
- **Catalog grows unmanageable.** Mitigation: prune by rating (drop entries below threshold N days old), tag-based search.
- **Village layout produces nonsense (overlapping buildings, paths through walls).** Mitigation: the village planner is plain code with grid-based plot allocation; LLM picks the *contents* of each plot, not the *layout*.

## Next Concrete Steps

1. **Harvest the block role catalog** from `BlockType.getAssetMap()` and bucket by structural role; write `<save>/mods/synthoverseer/block_roles.json`. ~half day (includes deciding the role taxonomy).
2. **Define the BuildingSpec JSON schema** in `mods/SynthOverseer/specs/building-spec.v1.json` with the `style: {label, description, vibe_tags}` block as the LLM's interpretation surface. ~1 hour.
3. **Implement `propose_building` + `materialize_building`** as new tools, hard-capped to 7×7×6 and one architectural shape (single-room with optional door/window). The LLM authors the spec including the style interpretation; the renderer validates block ids against the role catalog. ~half day.
4. **Test the iterative loop** in the existing `/os ui` page: ask for a Tudor shack, then a Victorian shack, then "make it more cottagecore", and see whether the same renderer + role catalog produces visually distinct results. ~half day.
5. **Then** decide whether catalog / saving / villages comes next or if the loop needs more iteration first.

Phases 1-4 are the minimum viable "the Overseer can build a shack in whatever style the player names with feedback." Phases 5-8 build the village vision on top of a working foundation.
