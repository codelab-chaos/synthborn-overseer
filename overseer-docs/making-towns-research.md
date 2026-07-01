# Making Towns Research

Date: 2026-06-04

Focus: a creator-mode tool that can pseudo-randomly determine good building placements and paths for hamlets, villages, and towns from high-level parameters. This is intended as a fallback planner and as a probable-task helper for the Overseer when the player asks for "a village," "a little town," "a fishing hamlet," etc.

## Short Answer

Build a deterministic stochastic planner, not a pure noise generator.

Noise is useful for local variety, density bias, and avoiding a grid-stamped look. The actual planner should be constraint-first: scan terrain, score buildable cells, generate candidate plots, assign building roles, route paths with terrain costs and path reuse, score several candidate layouts, then return the best ranked plan.

The closest research fit is progressive village growth on arbitrary terrain: seed a building, connect it to the road network, update accessibility/interest maps, then seed the next building. That maps cleanly onto SynthOverseer because we already have terrain scanning, plot grids, prefab placement, placement journals, and path routing.

## Current SynthOverseer Baseline

Existing village pipeline:

- `propose_village`: LLM authors a complete `VillagePlan`.
- `VillagePlanCompiler`: deterministic resolver from `VillagePlan + BuildableArea` to concrete plot assignments.
- `PlotGrid`: fixed-size plot cells, currently default 8x8, filtered by buildability ratio.
- `materialize_village`: scans terrain, compiles plan, resolves prefabs, places each building, then routes paths.
- `PathRouter`: A-style path routing over terrain cells.
- `highlight_volume`: now enabled in the creator profile, useful for previewing proposed footprints before placement.

Gap:

The LLM is currently doing too much spatial planning itself. It must pick building roles, prefab ids, rough layout relations, radius, paths, and central feature in one pass. A planner tool can take over the spatial part and return a proposed `VillagePlan` or ranked layout candidates.

## Research Notes

### 1. Progressive Settlement Growth

Emilien, Bernhardt, Peytavie, Cani, and Galin's "Procedural Generation of Villages on Arbitrary Terrains" is the most relevant paper. It frames villages as sparse, non-urban settlements that emerge from terrain convenience, safety, sunlight, farming/fishing access, and progressive road growth. The paper's three-step process is:

1. Generate settlement seeds and connecting roads using dynamic interest maps.
2. Segment parcels around seeds.
3. Generate slope-adapted building geometry.

For us, the key part is the first step: alternate building seeding with road creation. Each new building changes the accessibility map, because nearby roads make future settlement more attractive. The paper also describes useful interest criteria: sociability, worship/central attraction, accessibility, slope, water proximity, fortification, and geographical domination.

SynthOverseer adaptation:

- Treat each possible plot as a candidate settlement seed.
- After selecting a plot, route a path to the existing road/center and discount future path cost near that route.
- Update accessibility and sociability scores before choosing the next plot.
- Skip parcel generation initially; Hytale blocks/prefabs make parcel ownership less urgent than "can the player see a plausible town?"

Source: https://paperzz.com/doc/8025874/procedural-generation-of-villages-on-arbitrary-terrains--...

### 2. Road-First City Modeling

Parish and Muller's "Procedural Modeling of Cities" is less village-specific but useful as a pipeline model: input maps feed road generation, roads define lots, lots receive buildings. It also separates global goals from local constraints. That separation is useful for an Overseer planner:

- Global goals: size band, density, theme, central feature, danger level, water affinity, road style.
- Local constraints: slope, collisions, water/lava avoidance, prefab footprint fit, spacing, path cost.

For Hytale, city-scale L-systems are likely too much for a first implementation. The valuable idea is the pipeline: roads and plots are separate data structures, and later systems should consume those rather than re-derive them from placed blocks.

Source: https://people.eecs.berkeley.edu/~sequin/CS285/PAPERS/Parish_Muller01.pdf

### 3. Tensor Fields for Street Direction

Chen et al.'s "Interactive Procedural Street Modeling" uses tensor fields to guide street networks. This is useful later for large towns, plazas, grids, radial streets, riverside settlements, and player-authored "brush" controls. For the first tool, tensor fields are probably overkill, but a simplified version is attractive:

- `road_pattern=organic`: follow terrain/path cost with noise wobble.
- `road_pattern=radial`: connect buildings to center and add 1-2 ring/shortcut paths.
- `road_pattern=linear`: bias roads along a preferred axis, useful for rivers/coasts/ridges.
- `road_pattern=grid`: only for larger towns or player requests.

The tool could expose these as high-level path styles without implementing a full tensor field engine.

Source: https://asu.elsevierpure.com/en/publications/interactive-procedural-street-modeling/

### 4. Terrain-Aware Shortest Paths

Galin, Peytavie, Marechal, and Guerin's road generation work uses a weighted anisotropic shortest path where the road minimizes cost over slope and obstacles such as rivers, lakes, mountains, and forests. We already have a smaller version of this in `PathRouter`.

Adaptation:

- Extend `PathRouter` costs for town planning:
  - slope/change in Y
  - collision with building footprints
  - water/lava/unsafe blocks
  - vegetation or dense obstacle penalty
  - existing path reuse discount
  - small seeded noise term for organic variation
- Route required roads first, then optional shortcuts.
- Keep path reuse cheap so networks merge instead of producing one private road per building.

Source: https://perso.liris.cnrs.fr/eric.galin/Articles/2010-roads.pdf

### 5. Hierarchical Roads

Galin et al.'s "Authoring Hierarchical Road Networks" connects cities, towns, and villages with multiple road classes and user-controlled density/pattern. We do not need a region-scale hierarchy yet, but the concept maps well to town sizes:

- tiny/small: footpaths only
- medium: main path plus side paths
- large: main street, side streets, plazas, maybe gates/bridges

Source: https://diglib.eg.org/items/33f74b9d-6792-4d51-8c32-c1d6c1824ea0

### 6. Blue Noise / Poisson Disk Placement

Poisson disk and blue-noise sampling are useful because points are random but separated. That is exactly what "organic but not clumped into nonsense" building placement needs. Jones describes efficient Poisson-disk sampling patterns and their blue-noise properties; multi-class variants can support different role spacing.

Adaptation:

- Use candidate plots from `PlotGrid` or terrain cells.
- Enforce a role-specific minimum distance:
  - houses: close but not overlapping
  - farms: farther out
  - dangerous/ruined structures: edge or separate
  - civic/market/well: central
- Use seeded randomness so the same prompt/seed returns the same layout.

Source: https://people.csail.mit.edu/thouis/JonesPoissonPreprint.pdf

### 7. Semantic Town Principles

Bulbul's "Procedural generation of semantically plausible small-scale towns" is interesting because town layout is guided by high-level principles such as security, privacy, sustainability, social life, economy, and beauty. This is very close to how a player talks to the Overseer.

Adaptation:

- Convert natural language into weighted planning principles:
  - cozy/social: compact, more central clustering
  - defensive: high ground, edge watchposts, fewer exposed paths
  - farming: flat arable plots, barns/farms toward edge
  - mercantile: central plaza, main street, storefront roles
  - dangerous: ruins/dungeons/monster props separated from peaceful homes
- Let the tool accept these weights directly so the LLM can delegate.

Source: https://www.sciencedirect.com/science/article/pii/S1524070323000012

## Proposed Tool

Name options:

- `plan_settlement`
- `plan_town_layout`
- `propose_settlement_layout`

Preferred: `plan_settlement`.

Reason: "settlement" covers hamlet, village, town, camp, outpost, and ruin without forcing urban assumptions.

### Purpose

Given a player/world anchor and high-level parameters, generate ranked layout candidates containing:

- selected prefab refs for roles
- concrete world positions
- approximate bbox for each building
- planned path cells
- role adjacency explanations
- safety/collision/terrain scores
- optional `VillagePlan` that can be stored as the active plan

This tool should not place blocks. It should be a planner/preview step. Placement remains `materialize_village` or a later `materialize_settlement`.

### Inputs

Suggested schema:

```json
{
  "anchor_x": 0,
  "anchor_y": 64,
  "anchor_z": 0,
  "size": "tiny|small|medium|large",
  "settlement_type": "hamlet|village|town|camp|outpost|ruin|mixed",
  "theme_tags": ["rustic", "agrarian"],
  "safety": "peaceful|mixed|dangerous",
  "radius": 48,
  "building_count": 6,
  "required_roles": ["well", "cottage", "barn"],
  "forbidden_roles": [],
  "central_feature": "auto|well|plaza|tree|monument|none",
  "path_style": "organic|radial|linear|grid|none",
  "terrain_preference": "flat|gentle_slope|ridge|coast|waterfront|forest_edge|any",
  "seed": "optional stable string",
  "candidate_count": 3,
  "preview_highlights": true
}
```

Notes:

- `radius` and `building_count` can default from `size`.
- `seed` should be optional; absent means derive from player UUID + anchor + prompt hash.
- `preview_highlights` could use `highlight_volume` for top candidate bboxes.

### Output

Suggested response:

```json
{
  "ok": true,
  "selected": 0,
  "candidates": [
    {
      "score": 0.87,
      "summary": "small agrarian village around a well, 5 homes, barn, and market stall",
      "radius": 40,
      "buildings": [
        {
          "role": "well",
          "prefab_ref": "Monuments/...",
          "origin": [-440, 132, -110],
          "bbox": [-442, 132, -112, -438, 136, -108],
          "reason": "central feature on flattest central plot"
        }
      ],
      "paths": {
        "style": "organic",
        "block": "Rubble_Stone",
        "cells": [[-440, 132, -110]]
      },
      "scores": {
        "terrain": 0.91,
        "fit": 1.0,
        "path_cost": 0.78,
        "role_adjacency": 0.84,
        "theme_match": 0.82,
        "safety": 1.0
      },
      "village_plan": {}
    }
  ],
  "warnings": []
}
```

## Algorithm Proposal

### Phase 0: Normalize Intent

Resolve defaults from `size`, `settlement_type`, and `safety`.

Example defaults:

| Size | Radius | Buildings | Shape |
|---|---:|---:|---|
| tiny | 12-24 | 1-3 | cluster/camp |
| small | 24-40 | 4-7 | hamlet |
| medium | 40-72 | 8-14 | village |
| large | 72-96 | 15-24 | town |

Current `VillagePlan` caps at 10 buildings and radius 96, so first implementation should cap medium/large down to what existing materialization can handle or produce phases.

### Phase 1: Scan And Score Terrain

Use `scan_terrain` / `TerrainScanner` / `VillageTerrainPreScanner` to build:

- buildable cells
- slope/span map
- water/danger/obstacle map
- top-block histogram
- unloaded chunk mask
- centrality map

For each candidate plot cell, compute:

```text
plot_score =
  terrain_fit * terrain_weight
  + flatness * flatness_weight
  + theme_affinity * theme_weight
  + water_affinity * water_weight
  + centrality_or_edge_affinity * role_weight
  - obstacle_penalty
  - unloaded_penalty
```

### Phase 2: Pick Candidate Prefabs

Use improved prefab lookup:

- filter by peaceful/dangerous
- filter by role
- filter by theme/path category
- filter by footprint max
- keep 3-8 candidates per role

For v1, the LLM can still provide required roles and the tool can use `search_prefabs`/`prefab_details` style logic internally. Longer term, enrich the Basecamp-generated prefab index with tags before packaging it into Overseer tool data.

### Phase 3: Generate Candidate Building Seeds

Use seeded weighted blue-noise sampling over buildable plots:

1. Always reserve a central candidate if central feature exists.
2. Place required civic/center roles first.
3. Place residences with multi-class minimum spacing.
4. Place farms/fields/outbuildings toward edge and flatter land.
5. Place dangerous/ruined/monster structures at edge or isolated sectors unless `safety=dangerous`.

Pseudo-code:

```text
for restart in 1..N:
  rng = seeded(anchor, seed, restart)
  claimed = []
  dynamicRoads = []
  for role in orderedRoles:
    candidates = buildablePlots
      .filter(fitsPrefab(role))
      .filter(spacingFrom(claimed, role.minSpacing))
      .score(staticTerrain + roleAffinity + dynamicAccessibility + noiseJitter)
    chosen = weightedPickTopK(candidates, k=8, rng)
    path = routeToNetwork(chosen, dynamicRoads or central)
    if path ok:
      claimed.add(chosen)
      dynamicRoads.add(path)
      updateAccessibilityMap(path)
  score full layout
return top candidates
```

Key detail: road routing happens during placement, not after all buildings are picked. That lets roads attract future plots and gives a more village-like growth pattern.

### Phase 4: Route Paths

Use `PathRouter`, but add planning-specific costs:

- existing path reuse discount
- avoid future/claimed building bboxes
- slope penalty
- water/lava penalty
- optional vegetation penalty
- seeded noise wobble, small enough not to fight terrain

Then add optional cycles:

- tiny/small: none or one shortcut
- medium: one or two shortcuts
- large: ring/side street candidates

Cycles should be selected only if they reduce travel cost significantly and do not cross bboxes.

### Phase 5: Score Full Layouts

Candidate layout score:

```text
score =
  0.25 * terrainFit
  + 0.20 * prefabFit
  + 0.15 * pathEfficiency
  + 0.15 * roleAdjacency
  + 0.10 * visualComposition
  + 0.10 * themeMatch
  + 0.05 * safetyPolicy
```

Use hard failures for:

- unresolved prefab
- no path to central/network when paths required
- footprint collision
- unloaded essential chunks
- unsafe block under peaceful structure

### Phase 6: Preview And Commit

First version can return a `VillagePlan` and optionally highlight bboxes:

- `highlight_volume` candidate bboxes
- chat/UI summary with score and role placements
- player says "yes, build it"
- `materialize_village`

Later version can add `store_as_active=true` so `plan_settlement` writes the active village store directly.

## Size Vocabulary For The Overseer

Use these as creator-primer defaults.

| Name | Radius | Buildings | Typical Contents |
|---|---:|---:|---|
| tiny camp | 8-16 | 1-2 | tent, campfire, crate, tree/rock detail |
| tiny hamlet | 12-24 | 2-3 | cottage, shed, well/tree |
| small village | 24-40 | 4-7 | 2-4 cottages, barn, well, garden, market stall |
| medium village | 40-72 | 8-14 | cottages, farms, smithy, tavern, shrine, storage, plaza/well |
| large village / small town | 72-96 | 15-24 | main street, plaza, mixed shops, homes, civic/religious building, walls/watchpost optional |
| town | 96+ | 25+ | districts, road hierarchy, multiple plazas, gates/bridges; out of current v1 cap |

Immediate implementation note: current schema caps buildings at 10. "Medium" and "large" should either be planned in phases or downshifted with a note until the cap changes.

## Peaceful vs Dangerous Prefab Categories

Start with simple tags in the prefab index:

Peaceful:

- houses, cottages, farms, barns
- wells, plazas, market stalls
- trees, plants, gardens
- docks, paths, bridges
- non-hostile camps

Dangerous:

- dungeon, crypt, boss, arena
- monster faction structures
- traps, spikes, cages
- corrupted/ruined/haunted variants
- lava/geyser/lightning hazard pieces

Mixed:

- ruins
- watchposts
- caves/mineshafts
- military camps
- portals/shrines
- faction props

Search tool improvements:

- `safety`: `peaceful|mixed|dangerous|any`
- `role`: `house|farm|shop|civic|religious|defense|path|nature|dungeon|hazard`
- `theme`: free string or enum tags from path/material metadata
- `settlement_size`: footprint caps and role defaults

This would make `search_prefabs` much more useful for town planning than name/category substring alone.

## Implementation Plan

### Story A: Research-to-Tool Shell

Add `plan_settlement` as a read-only creator tool.

Inputs: anchor, size, settlement_type, safety, theme_tags, building_count, required_roles, path_style, seed.

Output: candidate layouts with bboxes, path cells, scores, and a generated `VillagePlan`.

No placement yet.

### Story B: Internal Prefab Role Index

Extend `prefabs-index.json` generation with derived tags:

- safety
- role
- theme keywords
- footprint class
- top-level category and subcategory

Keep heuristics transparent and overrideable.

### Story C: Terrain-Weighted Plot Selection

Reuse `VillageTerrainPreScanner` and `PlotGrid`, but add:

- plot scores
- role affinity
- seeded weighted selection
- multi-class spacing

### Story D: Road-Reuse Routing

Extend or wrap `PathRouter` with:

- existing path discount
- bbox avoidance
- role path endpoints
- optional cycle creation

### Story E: Preview Flow

Use `highlight_volume` to show selected bboxes.

Add `list_layout_candidates` only if we decide candidates should persist; otherwise `plan_settlement` can return enough JSON for the LLM/UI.

### Story F: Commit Flow

Either:

- emit `VillagePlan` and call existing `propose_village`, then `materialize_village`, or
- allow `plan_settlement({store_as_active:true})` to write `CurrentVillageStore`.

Prefer the first for initial safety: the planner remains pure/read-only.

## Acceptance Criteria

Functional:

- Same seed + same terrain + same inputs yields same layout.
- Different seeds visibly vary layout without violating constraints.
- Tiny/small villages generate in under 250 ms after scan data is available.
- The tool returns at least one ranked candidate or a clear reason why none fit.
- Peaceful requests do not choose dangerous prefabs.
- Dangerous/mixed requests can place dangerous prefabs at edge/isolated plots.
- Paths connect all required buildings when `path_style != none`.
- No building bbox overlaps another building bbox.
- No path crosses a building bbox.

Player-facing:

- The Overseer can say "I found a good small village layout: well in the center, cottages north/east, barn at the edge, paths joining them."
- The player can preview highlighted bboxes before materialization.
- If planning fails, the answer should suggest concrete parameter changes: smaller radius, fewer buildings, different anchor, relax waterfront/flat preference.

Testing:

- Unit tests with synthetic buildable areas:
  - flat square terrain
  - narrow ridge
  - water/blocked center
  - sparse buildable patches
  - role adjacency constraints
  - deterministic seed replay
- Live tests in `overseer-test`:
  - tiny hamlet
  - small peaceful village
  - dangerous ruin cluster
  - waterfront/fishing layout if terrain allows

## Recommended First Cut

Do not start with a full city generator. Start with a "best layout for this small settlement" tool:

1. `size=tiny|small|medium`, cap `building_count <= 10`.
2. Use current `PlotGrid`.
3. Add role scoring and seeded weighted choice.
4. Use existing `PathRouter`.
5. Return a generated `VillagePlan`.
6. Use `highlight_volume` for preview.

This gets us 80% of the creator-mode value without introducing a complex simulation engine. The larger-town work can come later as phased districts or hierarchical roads.

## Open Questions

- Should `plan_settlement` be read-only forever, or should it optionally store the active village?
- Do we want one planner that chooses prefabs, or two layers: `select_settlement_prefabs` then `plan_settlement_layout`?
- Should town size definitions live in the creator primer, a JSON config, or both?
- Should dangerous/peaceful prefab tags be generated heuristically at build time or stored as an overrideable sidecar?
- How much terrain modification is allowed later? Current tools mostly avoid bulk terrain edits, so the planner should prefer natural fit over flattening.

## Source List

- Arnaud Emilien, Adrien Bernhardt, Adrien Peytavie, Marie-Paule Cani, Eric Galin. "Procedural Generation of Villages on Arbitrary Terrains." The Visual Computer, 2012. https://paperzz.com/doc/8025874/procedural-generation-of-villages-on-arbitrary-terrains--...
- Yoav I. H. Parish, Pascal Muller. "Procedural Modeling of Cities." SIGGRAPH 2001. https://people.eecs.berkeley.edu/~sequin/CS285/PAPERS/Parish_Muller01.pdf
- Guoning Chen, Gregory Esch, Peter Wonka, Pascal Muller, Eugene Zhang. "Interactive Procedural Street Modeling." ACM Transactions on Graphics, 2008. https://asu.elsevierpure.com/en/publications/interactive-procedural-street-modeling/
- Eric Galin, Adrien Peytavie, Nicolas Marechal, Eric Guerin. "Procedural Generation of Roads." Computer Graphics Forum, 2010. https://perso.liris.cnrs.fr/eric.galin/Articles/2010-roads.pdf
- Eric Galin, Adrien Peytavie, Eric Guerin, Bedrich Benes. "Authoring Hierarchical Road Networks." Computer Graphics Forum, 2011. https://diglib.eg.org/items/33f74b9d-6792-4d51-8c32-c1d6c1824ea0
- Thouis R. Jones. "Efficient Generation of Poisson-Disk Sampling Patterns." Journal of Graphics Tools, 2006. https://people.csail.mit.edu/thouis/JonesPoissonPreprint.pdf
- Abdullah Bulbul. "Procedural generation of semantically plausible small-scale towns." Graphical Models, 2023. https://www.sciencedirect.com/science/article/pii/S1524070323000012
