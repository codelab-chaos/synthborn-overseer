# Overseer Capabilities

## Purpose

This is the yes/no inventory of capabilities this project needs or already has.

Write capabilities from the player or operator perspective: what the Overseer can visibly do for a player or the server. Be concrete: name the specific surface (chat, `/os ui` page), the tool, the command, or the observable outcome. Internal concepts such as pipeline stages, threading model, prompt builders, registries, and codecs belong in `overseer-sprint-board.md` and `overseer-discoveries.md` unless the capability is specifically about exposing that concept to a player or operator.

Capability titles should carry most of the meaning. Keep body text short and descriptive. Detailed work notes, status updates, sprint history, SDK lessons, and UI gotchas belong in `overseer-sprint-board.md`, `overseer-discoveries.md`, `customui-learnings.md`, or `ui-basics.md`.

If a capability is not confirmed as implemented, keep it in `Needed Capabilities`. When it is confirmed, move it to `Implemented Capabilities` with a brief note about what exists or where it lives.

## Capability Guardrail

Tools default on so the Overseer can use the full implemented surface unless an operator opts out per tool. Worldgen remains disabled until that workflow is stable. Destructive tools should still require explicit confirmation in their own arguments, and world-write tools should be audit-logged where practical.

Do not write broad capability names such as "the Overseer can interact with the world" when the real capability is "the Overseer can place a `Rock_Stone` wall via `place_blocks`." Name the specific tool, command, surface, or observable outcome.

## Needed Capabilities

### [ ] Overseer Resolves Specific Entity Kinds Near The Player

`query_surroundings` currently returns `kind="Entity"` for non-player entities. Candles, torches, signs, NPC roles, and item drops should each resolve to a specific kind string so the LLM can answer "what's that thing in front of me?" precisely.

### [ ] Overseer Understands Mob Families, Difficulty Tiers, And Biomes

Add a compact mob-knowledge context/provider plus tool metadata so the Overseer can reason about mobs before it spawns or describes them. The knowledge layer should summarize friendly/passive animals, neutral wildlife, hostile mobs, faction NPCs, elites, mini-bosses, and big bosses; expected tier/difficulty bands; typical HP/damage/loadout ranges; normal biome/zone habitats; common drops/rewards; and whether the mob is appropriate for a peaceful village, wilderness encounter, dungeon room, defense scene, or boss arena.

This should not be hand-wavy prose only. `search_npc` and `npc_details` should eventually expose fields like `mob_family`, `disposition` (`friendly`, `passive`, `neutral`, `hostile`, `boss`), `difficulty_tier`, `encounter_role` (`ambient`, `guard`, `fodder`, `elite`, `mini_boss`, `boss`, `merchant`, `villager`, `animal`), `typical_biomes`, `drops_summary`, and `spawn_safety`. The LLM can then answer "what should live here?" or "what is a fair guard for this ruin?" without guessing from names alone.

Use this capability as the safety input for `spawn_mob`: peaceful creator mode should default to animals/villagers/guards; dangerous encounters may use hostile or elite mobs; mini-boss/boss categories should require explicit player confirmation and stricter count/placement caps.

### [ ] Operator Command Can Spawn And Configure A Test Mob/NPC

Add a mechanical, player-operable command first, before giving the LLM write access. Proposed surface: `/os-mob spawn <npc_id> [count] [near|at x y z] [hp] [weapon] [armor] [drop_item:count...] [attitude] [leash_radius]`.

Minimum useful v1: spawn a known NPC role at or near the player, assign a temporary tracking id, optionally set max/current HP, equip main-hand weapon, equip armor/off-hand shield, configure death drops from explicit item ids or a named droplist, and list/remove spawned mobs by id. All ids must be validated against real NPC/item/droplist catalogs. World writes must run on the world thread, be OP/permission gated, and audit-log exact spawn parameters.

This command is the runtime proof and safety valve for any later Overseer tool. It should make failure modes visible: unknown role, unloaded chunk, invalid item id, unsupported stat/equipment field, or drop configuration not supported by the SDK path.

### [ ] Overseer Tool Can Spawn And Configure Mobs/NPCs

After the command exists, expose a default-deny tool such as `spawn_mob({npc_id, count?, origin?, formation?, hp?, weapon?, armor?, offhand?, drops?, attitude?, leash_radius?, behavior_preset?, lifetime_seconds?})`. The tool should return spawned ids and resolved loadout/drops so the LLM can explain what it made.

Guardrails: hard cap count/radius, require exact ids from `search_npc` / `npc_details` / item lookup, refuse boss-scale HP unless explicitly enabled, refuse player-hostile spawns near uninvolved players, and always provide cleanup through `list_spawned_mobs` / `remove_spawned_mob` / `clear_spawned_mobs`.

### [ ] Overseer Can Intelligently Set Up An Encounter Or Defensive Scene

Player-facing capability: "make this ruin guarded", "put three weak slimes in that cave", "spawn a bandit with a sword who drops a key", or "add town guards around this gate." The Overseer should choose mob roles, count, placement, facing, leash radius, HP, weapons/armor, and drops from parameters such as difficulty, theme, safety, reward, and player position.

This should use the mechanical spawn tool, terrain/gaze context, `query_surroundings`, and prefab/placement journals. It should prefer preview/confirmation for dangerous or high-count setups and should keep spawned encounter ids so the player can remove the whole scene afterward.

### [ ] Overseer Reads Console Command Output Back Into The Reply

`exec_command` currently returns `{ok: true}` with no visibility into what the dispatched command actually said. A `BufferedCommandSender`-style wrap should capture the command's chat output and include it in the tool's JSON response so the LLM can read `/time query` results, `/synth list` output, etc.

### [ ] Overseer Streams LLM Replies As They Arrive

Replies today appear all at once after the full pipeline resolves. Streaming token-by-token to the chat or `/os ui` panel would feel responsive on slow models and let the player interrupt mid-reply.

### [ ] Overseer Can Save A Selected Area As A Reusable Prefab

The region-selection UX is already available through Hytale's creative Selection Tool. `save_selected_area({name, include_entities?, include_empty?, overwrite?})` should save the player's active BuilderTools Selection Tool region as a Hytale-native server prefab under `synthoverseer/<name>`, then add/update the Overseer's saved-prefab catalog so `list_saved_prefabs`, `prefab_details`, and `place_prefab` can reuse it later.

`save_area_as_prefab({name, min_x, min_y, min_z, max_x, max_y, max_z, include_entities?, include_empty?, overwrite?})` should save an explicit bbox, so the Overseer can turn a highlighted volume, a placement journal bbox, or a generated building footprint into a reusable prefab without requiring the player to manually use the creative Selection Tool. If the source is only a visual highlight, the tool must treat the highlight as coordinates, not as BuilderTools selection state.

The player-facing workflow is: highlight/select an area -> ask the player to approve the bounds -> save the area as a prefab -> reuse it in future creator/village workflows. Use SDK paths such as `BuilderToolsPlugin.computeSelectionCopy(...)`, `BlockSelection`, `PrefabStore.saveServerPrefab(...)`, or `PrefabSaver.savePrefab(...)` for richer save flags.

Later spike: make the selected building/area visible as a richer selected preview before saving, ideally showing the building inside the selected bounds rather than only a bbox outline.

### [~] Overseer Can Preview One Or More Prefabs Before Final Placement

`preview_prefab({prefab_id,...})` and `/os-prefab-preview` draw a client-visible debug wireframe bbox around a proposed prefab footprint without touching world blocks. Repeated `preview_prefab` calls create multiple visible options (`preview_1`, `preview_2`, ...); `nudge_prefab_preview`, `confirm_prefab_preview`, and `cancel_prefab_preview` accept `preview_id` to adjust, place, or dismiss one option, while `cancel_prefab_preview({all:true})` clears the comparison set. This is a practical v1 outline preview, not the final polished translucent prefab hologram.

### [ ] Overseer Can Use A Custom Blockbench Floating Card Signpost

Create a polished non-collidable signpost/card asset in Blockbench or prefab/blockymodel format, with an adjustable post and a floating card/text surface. The current SDK-native voxel tag implementation uses a normal block marker plus `Nameplate` hologram text; this future version should package the visual as a reusable mod-provided object/prefab and expose a cleaner "set text on floating card" surface if the asset/UI pipeline allows it.

### [x] Players Can Nudge A Pending Prefab Preview Before Confirming

`nudge_prefab_preview({preview_id?,dx,dy,dz})` and `/os-prefab-place nudge <dx> <dy> <dz>` move the stored pending preview and redraw active debug outlines without rerunning sonar. Player-friendly nudges are also supported via `nudge_prefab_preview({preview_id?,direction,blocks?})` or `/os-prefab-place left|right|forward|back|up|down [blocks]`; relative horizontal nudges use the player's current body yaw, while exact `dx/dy/dz` is deterministic.

### [ ] Overseer Can Warp The Player To Coordinates Or A Named Point

A `warp_player({x, y, z})` or `warp_player({named_point})` tool would let the Overseer respond to "take me to my house" by dispatching `/tp` or equivalent.

### [ ] Overseer Can Give The Player A Specific Item

A `give_item({item_id, count})` tool, OP-gated, audit-logged. The LLM would use this for "I need a torch" → places `Tool_Torch_Crude` in the player's inventory.

### [ ] Overseer Has Per-Player Rate Limiting

Today any player can spam `/os` and rack up OpenRouter cost. Per-player N-calls-per-minute limit with a configurable cap, defaulting to something sensible like 10/min.

### [ ] Startup Logs The Health Of The Configured LLM Connection

At plugin setup, ping the configured `base-url` (lightweight HEAD or short prompt) and log `ok` / `failed: <reason>`. Operator immediately knows whether the LLM endpoint is reachable without typing `/os hello` to find out.

### [ ] README Documents Every Config Key The Plugin Reads

The mod's README should enumerate the full set of `overseer.*` properties, env vars, and JSON keys with a one-line description and default. New tools / context providers should add a config entry to the README in the same change.

### [ ] Surroundings Scanner Is Reusable By Non-LLM Callers

The voxel scanner inside `query_surroundings` is hardwired to a `PlayerRef` for origin and rotation. An NPC, scripted observer, or telescope mount has no way to use the same sensor without going through the LLM pipeline. Extract a `SurroundingsScanner` that takes `{origin, rotation}` and reuse from the tool. See Spike 3.12.

### [ ] RCON Caller Can Act As A Specific In-Game Player

SynthRCON's `BufferedCommandSender` is synthetic — `playerEntity()` is null, so tools requiring a `PlayerRef` refuse. A `--as-player <uuid>` flag (or equivalent header) that wraps a real `PlayerRef` for the dispatch would let RCON drive every tool, not just the player-context-free subset.

### [ ] `/os ui` Appends New Messages Without Full Rebuild

The page currently calls `rebuild()` for every new message. Appending a single bubble via `cmd.appendInline("#MessageList", row)` + `sendUpdate(cmd)` would eliminate the flicker on each reply.

### [ ] Item Icons And Tooltips Render Inside `/os ui` Chat Bubbles

Assistant bubbles currently show tool metadata as an inline low-contrast `tools: ...` line. True hover tooltips and item/block icon rendering are still open.

`Message.raw` chat (the `/os` chat surface) is text-only by SDK contract — no inline icons or tooltips possible there. But `/os ui` is a `CustomUIPage` that CAN render `ItemGridSlot` elements inline. Resolve item ids the LLM emits into icon glyphs inside the bubble. See Spike 3.10.

### [ ] Always-On Overseer Launcher On Screen

A clickable button visible during gameplay that opens `/os ui` with one press. The SDK forbids this in the stock surface (HUDs can't take events, Pages are modal). Requires either HyUI (community lib) or a workaround like a world-anchored entity that opens the page on F-interact. Tracked as Spike 3.11.

## Implemented Capabilities

### [X] Player Types `/os <prompt>` And Gets An LLM Reply In Chat

The `/os` command sends the player's prompt to the configured LLM, the reply streams back via `[overseer] ...` chat messages, and tool calls happen transparently. See `OsCommand` and `PromptPipeline`.

### [X] Player Opens `/os ui` For A Modal Chat Panel

A right-docked 560px drawer page with a scrolling message list, prompt field, Send button, and Close button. Bubbles are coloured by role (user / assistant / system). The header reads `0verseer`, left-aligns the close hint beneath it, and assistant bubbles show which tools were used. See `OverseerPromptPage`.

### [X] Overseer Remembers Per-Player Conversation Context Across Turns

Every `/os` and `/os ui` prompt/reply is written to a per-player conversation log under `<save>/mods/synthoverseer/conversations/<player-uuid>.tsv`. The next prompt injects recent prior exchanges into the LLM request, including the tools used by prior assistant turns. See `ConversationStore` and `PromptPipeline`.

### [X] `/os ui` Restores History When Reopened

When a player opens `/os ui`, the page reloads recent persisted conversation entries for that player before rendering the current drawer, so dismissing and reopening the page keeps the session visible.

### [X] Operator Configures The LLM Endpoint Via JSON, Env, Or Properties

`overseer-config.json` ships in `<save>/mods/synthoverseer/`. System properties and env vars (`OVERSEER_LLM_BASE_URL`, `OVERSEER_LLM_MODEL`, `OVERSEER_LLM_API_KEY`, etc.) override file values. Stub-mode fallback when config is incomplete.

### [X] Operator Sees Current LLM Status With `/os status`

Prints the active mode (live/stub), base URL, model, masked API key state, timeout, and any context-provider overrides. Read-only diagnostic.

### [X] Overseer Tool: Searches The NPC Catalog By Name

`search_npc({query})` returns up to 10 matching NPC ids from the live `AllNPCsLoadedEvent` registry. Mod-aware — picks up NPCs registered by other plugins.

### [X] Overseer Tool: Returns Stats For A Specific NPC

`npc_details({id})` reads the role JSON on-demand for the requested NPC and returns max HP, attitude, role category, parent template, drops, and appearance.

### [X] Overseer Tool: Returns A Sonar Map Of The Open Space Around The Player

`query_surroundings({radius?, camera_distance?})` runs a BFS paint-fill through air voxels and reports the solid boundary the crawlers stop at. Notable boundary blocks (ore, wood-trunk, chest, bench, door, plant, fluid) include their full id. Includes a camera-view ray grid (lidar) of what the player is looking at, plus nearby entities.

### [X] Overseer Tool: Finds Buried Notable Blocks In A Cube Around The Player

`prospect_blocks({radius?, categories?})` exhaustively scans every voxel in a cube and returns only the notable categories (ore, wood-trunk, chest, etc.) with position lists. Complement to sonar — finds copper behind walls, chests in side rooms, etc.

### [X] Overseer Tool: Places A Block, Row, Column, Or Wall In Front Of The Player

`place_blocks({block, shape, dx?, dy?, dz?, length?, width?, height?, axis?})` overwrites blocks at the requested positions. Block ids validated against `BlockType.fromString`. Offsets clamped to ±16, total placement capped at 64 per call. Audit-logged.

### [X] Overseer Tool: Dispatches Curated Block And BuilderTools Commands

`list_builder_commands({category?, tag?, substring?})` browses the curated command catalog. The creator profile exposes the broad `blocks` bucket for native `/block`, `/blockselect`, and `/blockset` commands, plus the broad `buildertools` bucket for selection, clipboard, transforms, history, and area edits such as `pos1`, `pos2`, `set`, `walls`, `copy`, `paste`, `move`, `rotate`, `undo`, and `redo`. `run_builder_command({name,args})` dispatches only catalog-known commands through Hytale's `CommandManager`; it returns dispatch success/failure, while some native read commands still print details to player chat or logs.

Prompt guidance for these commands lives in `construction-blocks-primer.md` via the `construction-blocks-primer` context provider, so operators can disable the block-builder primer independently from the rest of creator mode.

### [X] Overseer Tool: Places A Hytale-Shipped Prefab At The Player's Location Or Exact Origin

`place_prefab({prefab_id, dx?, dy?, dz?, origin_x?, origin_y?, origin_z?, ground_snap?, bury_depth?, slope_strategy?})` resolves the id against the 7,825 bundled prefabs (asset-store first, then save-store), normalises both `.prefab.json`-suffixed and bare-path forms, materialises via `BlockSelection.place(...)`, and records the placement in `PlacementJournal` so it can be inspected or removed later. Exact origins can come directly from `prefab_placement_sonar.best_origin`; rotation is not implemented yet. Audit-logged. See `PlacePrefabTool`.

### [X] Overseer Tool: Lists The Calling Player's Recent Prefab Placements

`list_placements({limit?})` returns the player's recent `place_prefab` entries newest-first (prefab id, origin, size, timestamp). Read-only — pairs with `undo_last_placement` and `remove_placement` for stack and selective semantics. See `ListPlacementsTool`.

### [X] Overseer Tool: Undoes The Last Prefab Placement

`undo_last_placement()` wraps Hytale's native `/undo` scoped to the most recent `place_prefab` entry, then pops the corresponding `PlacementJournal` row so subsequent `list_placements` calls reflect reality. Surfaces the permission failure mode (`hytale:WorldEditor` missing) explicitly instead of the generic `exec_command` swallow. See `UndoLastPlacementTool`.

### [X] Overseer Tool: Removes A Specific Past Placement By Id

`remove_placement({id})` restores the original block snapshot for a journal entry, even if it isn't the most recent one. Lets the LLM revert the 10th-most-recent placement without reverting the nine between. Bounded by `PlacementJournal.MAX_SNAPSHOT_VOLUME` — very large prefabs skip the snapshot and must use `undo_last_placement` instead. See `RemovePlacementTool`.

### [X] Overseer Tool: Highlights A Cube, Rectangle, Or Volume In-World

`highlight_volume({min_x, min_y, min_z, max_x, max_y, max_z, label?, color?, duration_seconds?})` draws a pulsing particle wireframe around a bbox. A single cube is `min == max`; a rectangle is a one-block-thick bbox; a placed prefab can be highlighted by `journal_id`. Pairs with `list_highlights` and `clear_highlight` for confirmation loops. See `HighlightVolumeTool`.

### [X] Overseer Tool: Tags A Voxel With A Visible Signpost And Floating Text

`set_voxel_tag({x?, y?, z?, dx?, dy?, dz?, text, kind?, place_marker?, spawn_hologram?})` stores durable Overseer metadata for a voxel in `<save>/mods/synthoverseer/voxel_tags.json`, tries to place a visible sign/fence marker above the tagged voxel, and spawns a floating Hytale `Nameplate` hologram with the text. `list_voxel_tags` browses nearby tags and `remove_voxel_tag` deletes tag metadata plus current-session hologram refs. Marker blocks are normal world blocks and may need normal build/undo cleanup. See `SetVoxelTagTool`.

### [X] Overseer Tool: Evaluates A Prefab Footprint Before Placing It

`prefab_placement_sonar({prefab_id, center_x?, center_z?, search_radius?, margin?, candidate_step?, max_candidates?})` scans the surface under and around a prefab footprint, reports ground height, slope, collision risk, and ranked candidate origins. Its `best_origin` is directly usable by `place_prefab` with `origin_x`, `origin_y`, and `origin_z`. See `PrefabPlacementSonarTool`.

### [X] Overseer Tool: Runs A Prefab Preview Approval Loop

`preview_prefab({prefab_id,...})` runs `prefab_placement_sonar`, stores a named per-player preview (`preview_1`, `preview_2`, ...), draws active debug wireframe bbox previews, and returns the proposed origin. Calling it repeatedly without `preview_id` adds multiple visible comparison options. `nudge_prefab_preview({preview_id?,dx,dy,dz})` or `{preview_id?,direction,blocks?}` moves one. `confirm_prefab_preview({preview_id?})` places the chosen preview at its origin. `cancel_prefab_preview({preview_id?})` dismisses one; `cancel_prefab_preview({all:true})` clears all. These tools let `/os` and `/os ui` handle "show me two options", "a little left", "confirm the second one", and "cancel" without enabling broad command execution.

### [X] Players Can Run Prefab Placement Preview Commands Without The LLM

`/os-mark` highlights cubes, rectangles, volumes, previous placements, and clears highlights. `/os-prefab-sonar` runs a footprint-aware scan at the player's position. `/os-prefab-preview` runs sonar, draws a debug wireframe bbox, and stores a named pending preview; repeated calls can show multiple boxes. `/os-prefab-place nudge <dx> <dy> <dz>` or `/os-prefab-place left|right|forward|back|up|down [blocks]` adjusts the latest command preview; `/os-prefab-place confirm|cancel|auto|<prefab_id> [origin_x origin_y origin_z]` finalizes, dismisses, algorithmically places a sonar-ranked fit, or directly places a prefab. These commands double as runtime tests and player-operable controls; the richer LLM-facing equivalents are `preview_prefab`, `nudge_prefab_preview`, `confirm_prefab_preview`, and `cancel_prefab_preview`.

### [X] Overseer Tool: Searches The Bundled Hytale Prefab Catalog

`search_prefabs({category?, name_substring?, contains_block?, limit?})` filters the in-memory `PrefabCatalog` (loaded from `synthoverseer/tool-data/prefabs/prefabs-index.json`, ~7,800 entries) by AND-combined filters. Lets the LLM pick a real id to feed into `place_prefab` rather than guessing. See `SearchPrefabsTool`.

### [X] Overseer Tool: Returns Full Catalog Entry For A Specific Prefab Id

`prefab_details({id})` returns category, subcategory, anchor, footprint, block count, and top-block composition for one prefab. Used after `search_prefabs` narrows the field and the LLM wants the dimensions or makeup before committing to `place_prefab`. See `PrefabDetailsTool`.

### [X] Overseer Tool: Lists Block Ids Available For Each Structural Role

`list_block_roles({role?})` returns the hand-seeded catalog of which Hytale block ids function as walls, floors, roofs, doors, windows, and decorative pieces (loaded from `synthoverseer/block_roles.json`, ~50 ids across 6 buckets). The LLM calls this before authoring a `BuildingSpec` so material choices come from a verified palette rather than guessing block ids. Each bucket includes a one-line purpose hint. See `ListBlockRolesTool`.

### [X] Overseer Tool: Designs A Building From A Style Request Without Placing

`propose_building({...full BuildingSpec inline...})` accepts a complete `BuildingSpec` the LLM has authored — name, style label + description + vibe tags, footprint, height, walls, floor, roof, openings — validates it against the v1 schema and pre-flights through the spec compiler to catch geometric issues. On success stores the spec as the calling player's active design (30-minute TTL since last touch). Does not place any blocks; opens the iteration loop for `revise_spec` or commits via `materialize_building`. See `ProposeBuildingTool`.

### [X] Overseer Tool: Places The Player's Active Building Spec Into The World

`materialize_building({origin_x?, origin_y?, origin_z?})` reads the calling player's active `BuildingSpec` from the spec store, compiles it to a deterministic block list at the chosen origin (defaults to the player's current position if no override), and places the blocks via `BlockSelection.place(...)` so writes register on Hytale's native `/undo` stack. Errors if there's no active spec (call `propose_building` first or the 30-min TTL expired) or if any block id can't be resolved. Audit-logged; journaled so `list_placements` and `undo_last_placement` see it. See `MaterializeBuildingTool`.

### [X] Overseer Tool: Lists The Console Commands The Calling Player Can Run

`list_commands({filter?, limit?})` walks `CommandManager.get().getCommandRegistration()` and returns name + usage for every command the calling player's permissions allow. Substring filter optional.

### [X] Overseer Tool: Executes A Console Command As The Calling Player

`exec_command({command})` dispatches the command through `CommandManager.handleCommand(sender, line)` where the sender is the calling `PlayerRef`. Hytale's own per-command permissions apply, plus a config-driven head-word denylist for extra refusal control. Audit-logged.

### [X] Overseer Tool: Reads Recent Server Log Lines

`read_server_log({mode, max_lines?, filter?, since_minutes?})` returns recent entries from the current `<save>/Logs/*.log` file. `tail` and `grep` modes. Bearer tokens, JWTs, API keys, and UUIDs redacted before the LLM sees them.

### [X] LLM Pipeline Loops Multiple Tool Calls Per Question

The pipeline runs up to `MAX_TOOL_ROUNDS=7` rounds of tool calls in one `/os` turn, feeding each tool's result back to the model and letting it decide whether to call more tools or summarize.

### [X] LLM Pipeline Deduplicates Repeated Tool Calls

Identical `(name, args)` invocations within one turn are replayed from a cache with a "don't repeat" note. Stops the model from thrashing on slight argument variants.

### [X] LLM Pipeline Forces A Text Answer When The Tool Budget Is Reached

On `MAX_TOOL_ROUNDS` exhaustion, the final shot is sent with `tools[]` stripped so the model can only respond with prose summarising what it has.

### [X] LLM Pipeline Retries Empty-Envelope Responses

When OpenRouter / upstream returns HTTP 200 with an empty `choices[0].message`, the client retries once with backoff. Recovers silently from a known transient upstream failure mode.

### [X] LLM Pipeline Reports Live Progress During Tool-Heavy Calls

A `ProgressListener` per round drives chat updates (`/os` surface) and status-text updates (`/os ui` surface). Also acts as a server→client keepalive during long calls to prevent QUIC loopback-stall disconnects.

### [X] LLM Pipeline Surfaces A Phase Watchdog In The Log

While a call is active, a daemon thread logs `[pipeline #N] alive: phase=…, elapsed=…ms` every 5 seconds. Pinpoints the stuck step on real hangs.

### [X] Overseer Shows Clean Error Messages To The Player

`LlmClientException.userMessage()` collapses upstream errors into a one-line player-facing string. Full diagnostic stays in the server log for audit.

### [X] Overseer Loads Hytale Lore Into Every Prompt

The `HytaleLoreProvider` context provider injects a condensed primer (progression order, material chain, naming conventions, translation rules) into every system prompt so the model speaks player-language and respects real game progression.

### [X] Overseer Loads The Calling Player's Identity, Position, Standing Block, And Gaze Into Every Prompt

The `PlayerInfoProvider` context provider injects the player's username, world name, position, feet block, standing-on block, yaw, pitch, forward vector, and stereo left/right gaze rays when a player is the caller. Gaze rays report either the hit voxel/block entity or an empty-air endpoint direction. Skipped cleanly for RCON / console invocations.

### [X] Overseer Substitutes Hytale Ids With Display Names In Replies

`LabelResolver` post-processes every LLM response, substituting `Tool_Hatchet_Crude` → "Crude Hatchet", `Skeleton_Burnt_Praetorian` → "Burnt Skeleton Praetorian", etc. Covers items + NPC roles (4254 entries).

### [X] Tool Registry Is Default-Deny

Every tool registers itself with `enabled = false` as the default. Operators opt in per-tool via `overseer.tool.<name>.enabled=true` or the matching JSON key.

### [X] Console Command Allowlist Is Default-Allow With Head-Word Deny

`exec_command` runs any command the calling player's permissions allow. Operators add catastrophic-on-hallucination commands (`op`, `stop`, `kick`, etc.) to `overseer.exec.denylist` to refuse them at the tool level.

### [X] `/os ui` Cleans Up When Dismissed

`onDismiss` overrides the documented cleanup hook, sets a `disposed` flag so pending pipeline callbacks short-circuit instead of trying to `rebuild()` a closed page, and clears in-memory state for prompt GC.
