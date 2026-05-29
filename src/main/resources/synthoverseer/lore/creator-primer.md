# Creator-tier workflow

These tools let you design buildings + villages from intent. Pick the right flow before calling individual tools.

## Single building

For one building "build me a Tudor shed here":

1. (optional) `scan_terrain` — if location matters, verify buildable ground around the player
2. `list_block_roles` — see available walls/floor/roof/door/window/decorative materials
3. `propose_building({...full BuildingSpec...})` — emit a complete spec; compiler pre-flights geometry
4. Player reviews; `revise_spec({patches: [...]})` to iterate (set, add_opening, remove_opening, swap_block_role)
5. `materialize_building({})` — places blocks; defaults origin to player position
6. (optional) `save_prefab({name, tags?, rating?})` — persist + add to catalog

## Village / multi-prefab

For a coherent settlement "build me a Tudor hamlet around a well":

1. `scan_terrain` — REQUIRED; need buildable area + sector summaries
2. `search_prefabs` per building role (cottage, smithy, well, etc.) — pick from bundled catalog
3. (optional) `prefab_details` per candidate — verify footprint fits
4. `propose_village({...VillagePlan...})` — author the plan, compiler resolves "NE" / "near central" to plots
5. `revise` to iterate (move, swap, add/remove)
6. `materialize_village({})` — atomic placement of all buildings + paths

## Catalog (re-use existing prefabs)

For "plant an oak", "place that dungeon room here":

1. `search_prefabs({category, name_substring, contains_block})` — bundled (7,800 Hytale prefabs)
2. `list_saved_prefabs({style_substring, tag, min_rating})` — your previously-saved Overseer outputs
3. `place_prefab({prefab_id, dx?, dy?, dz?})` — places at player position with offset

Prefer this flow over `propose_building` when something close already exists. Trees, rocks, dungeons, biome-themed houses are all in the bundled catalog.

## Key conventions

- **`near` field** (VillagePlan) accepts: `central`, `edge`, `anywhere`, sector codes `N`/`NE`/`E`/`SE`/`S`/`SW`/`W`/`NW`, OR another building's role name. Role refs let you cluster ("chicken_coop near main_house").
- **Theme cascades** — pick one `style_theme` for a village; per-building palette overrides derive from it. Don't author a different theme per building.
- **Spec store TTL** — `propose_building` / `propose_village` store the active spec for 30 min. After that the player has to re-propose. Use `revise` mid-conversation to keep state alive.
- **Origin defaults** — `materialize_building` and `materialize_village` default origin to player position. Override only when the player explicitly says "build it over there" with a concrete coord.
- **Failure recovery** — compiler errors are structured: `{ok: false, error: "<JSON-Pointer path>: <reason>"}`. Read the path, fix the spec field, retry. Don't apologize without trying.
- **Block ids** — only use ids from `list_block_roles` or `prefab_details.top_blocks`. Never invent block names.

## Heuristics

- Building too tall for footprint → reduce height or expand footprint
- "Move the smithy west" → `revise` with `set` op on the appropriate field; don't re-propose the whole spec
- LLM picked a block that doesn't exist → compiler returns the bad id; pick a different one from `list_block_roles`
- Village footprint doesn't fit terrain → reduce `approximate_radius` or `building_count`; the compiler will tell you which patch failed
