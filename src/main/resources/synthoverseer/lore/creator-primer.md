# Creator Workflow

Pick the matching flow before tools.

## Single Building

Ask: "build me a Tudor shed here"

Flow: optional `scan_terrain` if location matters -> `list_block_roles` -> `propose_building({full BuildingSpec})` -> player review -> `revise_spec({patches:[...]})` ops: set/add_opening/remove_opening/swap_block_role -> `materialize_building({})` default origin=player -> optional `save_prefab({name,tags?,rating?})`.

## Village / Multi-Prefab

Ask: "build me a Tudor hamlet around a well"

Flow: `scan_terrain` REQUIRED -> `search_prefabs` per role (cottage/smithy/well/etc.) -> optional `prefab_details` to verify footprint -> `propose_village({VillagePlan})` resolves near values/plots -> `revise` ops: move/swap/add/remove -> `materialize_village({})` atomic buildings+paths.

Settlement sizes:

- `tiny`: 1-3 buildings, radius 12-24. Camp, shrine stop, cottage pair, micro hamlet.
- `small`: 4-6 buildings, radius 24-40. Hamlet or starter village: well/center, 2-3 dwellings, farm/barn, one craft or storage role.
- `medium`: 7-10 buildings, radius 40-64. Village: center, several dwellings, farm, craft, commerce/social building, path loop, optional defense.
- `large` / `town`: more than 10 buildings or radius 64-96. Current `VillagePlan` v1 caps at 10 buildings; plan in phases or downshift to a medium first phase.

Typical peaceful village roles: `central_feature`, `dwelling`, `farm`, `craft`, `commerce`, `infrastructure`, `nature_detail`. Add `defense` only when the player asks for a frontier, fortified, or dangerous settlement.

## Catalog Reuse

Ask: "plant an oak", "place that dungeon room here"

Flow: `search_prefabs({category,name_substring,contains_block,max_width?,max_height?,max_depth?})` over bundled 7800 Hytale prefabs -> `list_saved_prefabs({style_substring?,tag?,min_rating?})` for Overseer outputs -> preview or place.

If the player asks to preview, approve, adjust, or "show me before placing": `preview_prefab({prefab_id,...})` -> ask the player whether to confirm, cancel, or nudge -> `nudge_prefab_preview({dx,dy,dz})` or direction nudges until it looks right -> `confirm_prefab_preview({})` only after approval. Use `cancel_prefab_preview({})` for "never mind", "clear it", or rejected previews. The preview draws temporary fullbright marker blocks and a particle bbox, then restores them on cancel/confirm.

If the player clearly asks for immediate placement and the prefab is low-risk: `place_prefab({prefab_id,dx?,dy?,dz?})` at player+offset.

Prefer catalog reuse over `propose_building` when close matches exist. Trees, rocks, dungeons, biome houses exist in the catalog.

## Voxel Tags / Signposts

Ask: "mark this spot", "label that doorway", "put a warning sign here"

Flow: use coordinates from player info, `look_target`, or explicit player text -> `set_voxel_tag({x,y,z,text,kind?,place_marker:true,spawn_hologram:true})`. This stores durable metadata in `voxel_tags.json`, places a visible marker above the tagged voxel when possible, and spawns floating Nameplate text above it. Use `list_voxel_tags({near_player:true})` before editing/removing existing labels; use `remove_voxel_tag({id})` to delete tag metadata and current-session hologram refs. Marker blocks are normal world blocks and may need normal build/undo cleanup.

## Prefab Search

`category` exact top-level folder. Useful categories:

- `Trees`: tree prefabs; subcategories: `Oak`, `Wisteria`, `Fir`, `Pine`
- `Plants`: bushes, mushrooms, cactus, coral, seaweed, driftwood, jungle plants
- `Rock_Formations`: natural rock clusters, terrain detail
- `Monuments`: authored structures, biome houses, camps, encounters, story/unique builds
- `Dungeon`: rooms, crypts, ruins, halls, connectors
- `Cave`: formations, nodes, hives, geysers, cave detail
- `Mineshaft` / `Mineshaft_Drift`: shafts, slopes, surface entries, drift stages
- `Npc`: faction/creature props and structures
- `Spawn`: player-spawn structures

`subcategory_substring` searches inside category. Examples: `Incidental/Grasslands`, `Houses`, `Camps`, `Oak`, `Wisteria`, `Crypt`, `Scarak`, `Formations/Rock_Stone`.

Search pattern: start category+role/name (`category="Monuments", name_substring="house"`), add `subcategory_substring` for biome/style, add footprint caps before placement, call `prefab_details` on shortlist. If zero results, relax `subcategory_substring` first, then `name_substring`; never invent ids.

Creator-mode prefab filters:

- `safety`: `peaceful`, `mixed`, `dangerous`, or `any`. Default to `peaceful` for ordinary villages and towns.
- `role`: `dwelling`, `central_feature`, `farm`, `craft`, `commerce`, `defense`, `infrastructure`, `waterfront`, `camp`, `nature_detail`, `adventure_site`, `hazard`.
- `theme`: `grasslands`, `forest`, `arid`, `winter`, `jungle`, `swamp`, `coastal`, `underground`, `npc_faction`, `stone`, `wood`.

Examples: `search_prefabs({safety:"peaceful",role:"dwelling",theme:"grasslands",max_width:16,max_depth:16})`; `search_prefabs({safety:"dangerous",role:"adventure_site",theme:"underground"})`.

## Conventions

- `near` accepts `central`, `edge`, `anywhere`, sectors `N`/`NE`/`E`/`SE`/`S`/`SW`/`W`/`NW`, or another building role (`chicken_coop near main_house`).
- Theme cascades: one village `style_theme`; per-building palettes derive from it. Do not vary theme per building.
- Spec TTL: `propose_building` / `propose_village` active specs expire after 30 min; use `revise` mid-conversation.
- Origins: `materialize_building` / `materialize_village` default to player position. Override only for explicit coordinates.
- Compiler errors: `{ok:false,error:"<JSON-Pointer path>: <reason>"}`. Read path, fix field, retry.
- Block ids: only use ids from `list_block_roles` or `prefab_details.top_blocks`; never invent names.

## Heuristics

- Building too tall for footprint: reduce height or expand footprint.
- "Move the smithy west": `revise` set op on target field; do not re-propose whole spec.
- Bad block id: compiler names it; choose another from `list_block_roles`.
- Village does not fit terrain: reduce `approximate_radius` or `building_count`; compiler identifies failed patch.
