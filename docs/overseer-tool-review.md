# Overseer Interactive-Core Tool Review

**Living document.** This is the working method and findings log for making the Overseer's
*player-interactive* tools actually good. It is updated continuously as we iterate — entries are
expected to change, get contradicted, and get refined. Nothing here is settled until it is proven in
hands-on play.

Scope: the **Interactive-Core Tool-Impact pass** (see [`overseer-sprint-board.md`](overseer-sprint-board.md)
→ Current Focus) — vision/sonar, pointing, highlighting, selecting, and thinking/tool-use feedback.

## How we evaluate (the method)

Player ↔ Overseer interaction quality is judged by **hands-on play, not automated pass/fail.** A tool
can return perfectly valid JSON and still produce a bad interaction; only a human in the world can tell
whether the exchange *felt right* and the Overseer did the desired thing. Automated runtime tests come
later (see **Shelved** at the bottom) — first we have to learn what "good" even is.

For each tool or interaction we run the same loop:

1. **Review what exists** — the tool's description/trigger, its argument schema, the context providers
   feeding it, and the in-world feedback it produces. Is the model reaching for it at the right moment?
   Is the result enough to act on?
2. **Play it hands-on** — drive the real exchange in-world and watch both the Overseer's reply and the
   world's response.
3. **Instrument it** — lean on metrics and cached world data (below) to see *why* a query was slow,
   weak, or off, and where caching the current world could sharpen the query or the ability.
4. **Try options** — tighten the description/schema/context, or invent a new tool and test variants
   against real play.
5. **Write down what didn't work and why, and what worked and why.** Both halves matter — the failures
   are how we avoid re-treading them. Record in the Findings Log.
6. **Fold the conclusion back in** and re-play. Move to the next tool only once this one reliably gives
   the player good responses.

We go through each interactive-core tool in this manner, in the queue order below.

### Metrics & world-data caching

Because the judgment is qualitative, we back it with data:

- **Per-interaction metrics** — which tool the model chose, how long the tool took, result size, how
  many tool rounds a request needed, whether the model re-queried the same thing.
- **Cached current-world data** — a reusable snapshot of the world around the player so repeated queries
  (sonar, raycast, terrain scans) don't re-read the same voxels every turn. This is both an
  *optimization* (faster, cheaper queries) and a *capability* (the Overseer reasons over an accumulated
  picture instead of a single scan). Same seam as sprint-board Story **M5.2** (sonar cache/stitch); the
  review pass is where we decide how much of the world to cache, keyed how, and invalidated when.

## Findings Log (living)

One entry per tool/interaction as we review it. Keep both columns honest — the "didn't work" notes are
as valuable as the wins.

### query_surroundings — vision / sonar — status: **active** ★
- **What we're testing:** whether one no-arg call gives the model a world-backed picture it can act on,
  and whether cached/stitched scans beat re-scanning every turn.
- **What works & why:** _(fill in from hands-on play)_
- **What didn't & why:** _(fill in)_
- **Changes made:** _(fill in)_
- **Open questions:** cache TTL? invalidate on player/Overseer placement? how wide before we stitch
  tiles? does the camera-view raycast grid earn its token cost?

_(pointing, highlighting, selecting, and working-status entries are added as each is reviewed.)_

## Interactive-core queue

1. `eyesight.sonar` — **active**: `query_surroundings` (+ cached/stitched world data)
2. `pointing.raycast` — **next**: exact look target / crosshair referent (ambient `look_target` today via
   `PlayerInfoProvider` + `GazeRaycast`; harden the "this/that/there" resolution, don't rebuild)
3. `highlighting` — **later**: `highlight_volume`, `list_highlights`, `clear_highlight`
4. `selecting` — **later (NEW)**: persistent player-picked selection captured at gaze that the Overseer
   remembers across turns
5. `working_status` — **later**: report what the Overseer is doing and what remains (thinking /
   tool-use feedback)

## Tool Shape (design guidance — still holds)

A focused tool should do one job:

- **One verb:** read, search, place, preview, confirm, undo, or report. Do not combine workflow steps.
- **One clear trigger:** the description should tell the model when to use this tool and when not to.
- **One bounded schema:** prefer explicit integers, enums, and object arrays over free text.
- **One stable result contract:** compact JSON for read tools, concise status JSON for write tools.
- **One safety boundary:** read tools must not mutate; write tools validate before changing the world.

Avoid broad helper tools whose description says "use this for many things." If a tool needs a paragraph
of caveats, split it or tighten the purpose.

## Current tool inventory

Snapshot of every **registered** tool, grouped by domain. The **interactive core** (this pass's focus)
is marked ★. Pointing, selecting, and status feedback are ambient context / pipeline concerns or
not-yet-built, so they don't all appear as tools here. Worldgen tools exist in source but are
intentionally **not registered** yet.

**Perception / vision**
- `query_surroundings` ★ — BFS sonar: reachable open space + boundary blocks + notable objects
- `prospect_blocks` — dense cube scan; drills through walls for buried notables
- `scan_terrain` — 2.5D top-down heightmap; buildable patches & avoid-zones
- `lidar_sphere` — full-sphere first-hit raycast, uniform 360°×180° coverage

**Pointing / marking / selection feedback**
- `highlight_volume` ★ / `list_highlights` ★ / `clear_highlight` ★ — particle-pulse bbox markers
- `set_voxel_tag` / `list_voxel_tags` / `remove_voxel_tag` — durable coordinate annotations (+ holograms)
- `place_marker_stack` — drop a marker column (supports look-target mode)

**Overseer avatar / presence**
- `overseer_status` / `set_overseer_visibility` / `move_overseer` / `set_yolo_next_prompt`

**Placement & building primitives**
- `place_blocks` — small bounded block shapes
- `route_path` — stamp or plan a path route
- `prefab_placement_sonar` — score nearby prefab placement spots
- `preview_prefab` / `nudge_prefab_preview` / `confirm_prefab_preview` / `cancel_prefab_preview`
- `place_prefab` / `search_prefabs` / `prefab_details`
- `list_placements` / `undo_last_placement` / `undo_last_n_placements` / `remove_placement`

**Creator (BuildingSpec) loop**
- `propose_building` / `revise_spec` / `materialize_building`
- `list_block_roles` / `save_prefab` / `list_saved_prefabs` / `rate_prefab`
- `plan_village` / `undo_village_plan`

**Memory**
- `remember` / `recall` / `list_memories` / `update_memory` / `forget`

**Knowledge lookups**
- `search_npc` / `npc_details` / `lookup_loot`
- `lookup_recipe` / `bench_recipes` / `craftable_from_inventory`
- `search_catalog`

**Mobs**
- `list_mobs` / `spawn_mob` / `spawn_mob_group` / `inspect_mob` / `move_mob` / `despawn_mob`

**World state**
- `get_spawn_point` / `get_time` / `set_time` / `get_weather` / `teleport_player`

**Scene DSL (Lua)**
- `lua_api` / `list_scripts` / `read_script` / `save_script` / `check_script`
- `run_script` / `start_tick_script` / `list_tick_scripts` / `stop_tick_script` / `delete_script`

**Builder bridge**
- `run_builder_command` / `list_builder_commands`

**Console / admin**
- `list_commands` / `exec_command` / `read_server_log`

**Worldgen — present in source, NOT registered (disabled while the V2 workflow is reworked)**
- `worldgen_asset_list` / `worldgen_asset_read` / `worldgen_asset_status` / `worldgen_enable_v2`
- `worldgen_preview` / `worldgen_promote` / `worldgen_reload`
- `worldgen_template_write` / `worldgen_template_patch` / `worldgen_template_copy`
- `worldgen_template_delete` / `worldgen_template_check` / `worldgen_template_check_set`
- `worldgen_template_clone_set`

---

## Shelved: runtime test automation (deferred, not dropped)

The one-tool-at-a-time runtime smoke loop — `/os-smoke tool <name>`, `ToolTrainingCaseDeck`, and the
`TOOL_OK` / `TOOL_WARN` verdict — is **paused, not deleted.** We return to it once hands-on review has
told us what "best results" look like per tool; at that point a runtime test is worth writing because we
know what it should assert.

**Why it's shelved now:** automated contrast is only meaningful against a **fresh spawn of the same
world seed**, so that two runs differ because of the *change under test*, not because the world drifted
between them. We do not yet have that fresh-seed reset harness, and without it the runtime verdicts
aren't a clean signal. **Prerequisite before this automation earns its place back: a same-seed
fresh-world reset harness** so runs are clean-room comparable.

Preserved for when we resume:

### Training config (allowlist mode)

```json
{
  "active-profile": "eyesight-sonar-training",
  "tools": { "default-enabled": false },
  "context": {
    "hytale-lore": { "enabled": false },
    "world-info": { "enabled": false },
    "player-info": { "enabled": false },
    "lidar": { "enabled": false }
  },
  "profiles": {
    "eyesight-sonar-training": {
      "tool": { "query_surroundings": { "enabled": true } }
    }
  },
  "tool": {
    "list_commands": { "enabled": false },
    "exec_command": { "enabled": false }
  }
}
```

The checked-in starter file is `overseer-config.tool-training.example.json`. Normal dev saves keep
`tools.default-enabled=true`; the automation loop uses `false` so only the tool under test is advertised.

### Training prompt

```text
TOOL TRAINING MODE: exactly one Overseer tool is under evaluation.
Use the named tool once when the case asks for it.
Do not use any tool not named in the case.
Every final reply must start with TOOL_OK if the expected tool call succeeded and the tool result was sufficient, or TOOL_WARN if the tool was unavailable, disabled, failed, or insufficient.
Keep the final reply to one concise diagnostic sentence after the prefix.
```

### Runtime check

```text
/os-smoke tool query_surroundings
```

Expected: chat shows `[tool-training] PASS expected=query_surroundings observed=query_surroundings`, the
final reply starts with `TOOL_OK`, and logs include `[tool-training] start`, `[pipeline #N]`,
`[tool-registry] query_surroundings ok`, `[tool-training] complete`.

### Adding the next tool (when resumed)

1. Add the tool with a narrow `name`, `description`, and JSON schema.
2. Add a training profile in `overseer-config.tool-training.example.json` with only that tool enabled.
3. Add one `ToolTrainingCaseDeck.Entry`.
4. Deploy against the fresh-seed reset harness with `tools.default-enabled=false` and that profile active.
5. Run `/os-smoke tool <name>`; inspect the chat verdict and server logs.
6. Only broaden prompts/profiles after the one-tool case is stable.
