# Overseer Lua SDK Reference

Status: source-owned reference. The runtime source of truth is
`com.codelabchaos.synthoverseer.scene.LuaApiCatalog`; the `lua_api` tool serializes that catalog
live for the Overseer.

## Scripts

Lua scripts are JSON-wrapped programs stored under `<save>/mods/synthoverseer/scripts/`.
`save_script` creates or updates them after a compile-only syntax gate. `check_script` runs the
same compile gate without saving or executing. `run_script` executes saved or inline Lua with
optional named params.

Declared params bind as globals:

```lua
for i = 1, count do
  say(label .. ' ' .. i)
  wait(delay_ms)
end
```

Run with overrides:

```json
{"name":"counter","params":{"count":5,"label":"step","delay_ms":250}}
```

For recurring behavior, save a script that defines `on_tick(event)` and start it with
`start_tick_script`. Do not write long-running Lua loops for reactive effects. Each tick callback
is a fresh bounded sandbox run; the active subscription can be inspected with `list_tick_scripts`
and stopped with `stop_tick_script`.

```lua
function on_tick(event)
  if event.tick % 5 ~= 0 then return end
  local t = look_target(80)
  if t.hit then
    particle('Blue_Beam', t.x + 0.5, t.y + 1.2, t.z + 0.5)
  end
end
```

`event` contains `subscription_id`, `script`, `tick`, `callback`, `elapsed_ms`, `delta_ms`,
`interval_ticks`, and `max_ticks`. The same values are also bound as globals for convenience.

## Host API

These functions are exposed to Lua. Call `lua_api` for the exact live signatures, summaries, and
examples.

| Function | Effect |
|---|---|
| `say(text)` | Emit one output line. |
| `wait(ms)` | Pause the script; sliced so cancellation/timeouts are checked. |
| `player()` | Return calling player `{name, uuid, x, y, z, exact_x, exact_y, exact_z, yaw, pitch}`. |
| `get_block(x, y, z)` | Read one voxel; returns a block id/name, `EMPTY`, or `UNLOADED`. |
| `ground_y(x, z)` | Return the topmost solid voxel Y at a column, or `nil`; use `+ 1` to place on top of terrain. |
| `ray_scan(start_x,start_y,start_z,dx,dy,dz,max_dist)` | Trace up to 256 blocks to the first solid voxel; returns a hit/miss table. |
| `look_target(max_dist)` | Trace from the calling player's current camera look direction; returns a hit/miss table. |
| `marker_stack(x, y, z, block_id?, height?)` | Place a visible glowing marker stack; defaults to cyan height 3; journaled. |
| `set_block(x, y, z, block_id)` | Place one block; journaled. |
| `temp_block(x, y, z, block_id)` | Place one block without journaling; returns `{ok,x,y,z,block,previous,reason}` for temporary effects. |
| `fill_box(x1, y1, z1, x2, y2, z2, block_id)` | Fill a bounded box; cap 512 voxels; journaled. |
| `place_prefab(prefab_id, x, y, z)` | Place a Hytale asset/server prefab at an exact origin; journaled when possible. |
| `particle(particle_id, x, y, z)` | Emit a small marker particle to the calling player. |
| `get_time()` | Return `{hour, day_progress, moon_phase, sunlight_factor, date_time}`. |

## Sandbox

Available Lua libraries: `string`, `table`, `math`, `bit32`, and safe base functions.

Blocked globals: `io`, `os`, `require`, `package`, `module`, `load`, `loadfile`, `dofile`,
`loadstring`, `print`, `coroutine`, `debug`, `collectgarbage`, and `luajava`.

Runtime caps: about 15 seconds wall-clock and 20,000,000 VM instructions for normal `run_script`.
Managed tick callbacks use a tighter per-callback cap. Tight infinite loops abort; `wait()` does
not burn the instruction budget.

## Preflight

`check_script` and `save_script` compile in the same sandbox that `run_script` uses, so syntax
errors are caught before execution. This does not validate live world semantics: bad block ids,
unloaded chunks, missing prefab ids, or no player context still fail at runtime.
