# Creator Workflow

Pick the matching flow before tools.

## Single Building

Ask: "build me a Tudor shed here"

Flow: optional `scan_terrain` if location matters -> `list_block_roles` -> `propose_building({full BuildingSpec})` -> player review -> `revise_spec({patches:[...]})` ops: set/add_opening/remove_opening/swap_block_role -> `materialize_building({})` default origin=player -> optional `save_prefab({name,tags?,rating?})`.

Small house basics:

- Door bottom must be flush with exterior ground or have steps/ramp.
- Door opening must be 2 blocks tall.
- Windows start 1 block above the floor; never put windows at floor level.
- Keep windows centered on wall spans when possible.
- Default small house footprint: 5x5, 5x7, or 7x7; use 3-block interior wall height.
- Avoid tower proportions unless the player asks.
- Roof should overhang walls by 1 block when possible.
- Front wall should face the player or the requested approach direction.
- If overriding placement, pass complete `origin_x`, `origin_y`, and `origin_z`; partial origins fall back to player position.

## Village / Multi-Prefab

Ask: "build me a Tudor hamlet around a well"

For village, camp, hamlet, or clustered-building requests:

- Run `plan_village` before placing blocks or prefabs.
- Use `tree` for organic layouts; `rect` for grid layouts.
- Use `close`, `normal`, or `spread` for spacing.
- Example: `plan_village({layout:"tree",buildings:6,radius:64,density:"normal"})`.
- Use returned markers as the build plan. Refer to repeats by `marker_id` (`cottage_1`, `cottage_2`).
- Place structures only on markers with `category:"building"`; do not treat path/lightpost/center markers as building slots.
- If `building_markers_placed` is lower than requested, tell the player terrain rejected some slots.
- If the plan is wrong, call `undo_village_plan` and retry.
- Place prefabs/paths/details from marker positions after the plan looks right.
- Keep markers until placement is done unless asked to remove them.

Settlement sizes:

- `tiny`: 1-3 buildings, radius 12-24. Camp, shrine stop, cottage pair, micro hamlet.
- `small`: 4-6 buildings, radius 24-40. Hamlet or starter village: well/center, 2-3 dwellings, farm/barn, one craft or storage role.
- `medium`: 7-10 buildings, radius 40-64. Village: center, several dwellings, farm, craft, commerce/social building, path loop, optional defense.
- `large` / `town`: more than 10 buildings or radius 64-96. Plan in phases.

Typical peaceful village roles: `central_feature`, `dwelling`, `farm`, `craft`, `commerce`, `infrastructure`, `nature_detail`. Add `defense` only when the player asks for a frontier, fortified, or dangerous settlement.

## Catalog Reuse

Ask: "plant an oak", "place that dungeon room here"

Flow: `search_prefabs({category,name_substring,contains_block,max_width?,max_height?,max_depth?})` over bundled 7800 Hytale prefabs -> `list_saved_prefabs({style_substring?,tag?,min_rating?})` for Overseer outputs -> preview or place.

If the player asks to preview, approve, adjust, compare options, or "show me before placing": use `preview_prefab({prefab_id,...})`. It draws a temporary client-visible debug wireframe bbox and returns a `preview_id`.

Multi-preview comparison is supported. To show two or more candidate locations at once, call `preview_prefab` multiple times without `preview_id`; each call creates the next id (`preview_1`, `preview_2`, ...), redraws all active boxes, and returns `preview_count`. Then tell the player which visible option is which and ask which one to confirm, nudge, or cancel. Use `preview_id` on `nudge_prefab_preview`, `confirm_prefab_preview`, or `cancel_prefab_preview` when referring to a specific box. If no `preview_id` is supplied, those tools target the latest preview. Use `cancel_prefab_preview({all:true})` to clear every preview.

Single-preview flow: `preview_prefab({prefab_id,...})` -> ask the player whether to confirm, cancel, or nudge -> `nudge_prefab_preview({preview_id?,dx,dy,dz})` or direction nudges until it looks right -> `confirm_prefab_preview({preview_id?})` only after approval. Use `cancel_prefab_preview({preview_id?})` for "never mind", "clear it", or rejected previews.

If the player clearly asks for immediate placement and the prefab is low-risk: `place_prefab({prefab_id,dx?,dy?,dz?})` at player+offset.

Prefer catalog reuse over `propose_building` when close matches exist. Trees, rocks, dungeons, biome houses exist in the catalog.

## Voxel Tags / Signposts

Ask: "mark this spot", "label that doorway", "put a warning sign here"

Flow: use coordinates from player info, `look_target`, or explicit player text -> `set_voxel_tag({x,y,z,text,kind?,place_marker:true,spawn_hologram:true})`. This stores durable metadata in `voxel_tags.json`, places a visible marker above the tagged voxel when possible, and spawns floating Nameplate text above it. Use `list_voxel_tags({near_player:true})` before editing/removing existing labels; use `remove_voxel_tag({id})` to delete tag metadata and current-session hologram refs. Marker blocks are normal world blocks and may need normal build/undo cleanup.

For quick non-text planning markers, prefer `place_marker_stack`: it raycasts to the player's look target or uses explicit coordinates, can snap to ground, places a colored glowing stack, and journals the placement so `undo_last_placement` removes it.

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

- Spec TTL: `propose_building` active specs expire after 30 min; use `revise` mid-conversation.
- Origins: `materialize_building` defaults to player position. Override only for explicit coordinates.
- Compiler errors: `{ok:false,error:"<JSON-Pointer path>: <reason>"}`. Read path, fix field, retry.
- Block ids: only use ids from `list_block_roles` or `prefab_details.top_blocks`; never invent names.

## Heuristics

- Building too tall for footprint: reduce height or expand footprint.
- "Move the smithy west": `revise` set op on target field; do not re-propose whole spec.
- Bad block id: compiler names it; choose another from `list_block_roles`.
- Village plan does not fit terrain: reduce radius, building count, or use `spread`.
