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

## Host API

These functions are exposed to Lua. Call `lua_api` for the exact live signatures, summaries, and
examples.

| Function | Effect |
|---|---|
| `say(text)` | Emit one output line. |
| `wait(ms)` | Pause the script; sliced so cancellation/timeouts are checked. |
| `player()` | Return calling player `{name, uuid, x, y, z, exact_x, exact_y, exact_z, yaw, pitch}`. |
| `get_block(x, y, z)` | Read one voxel; returns a block id/name, `EMPTY`, or `UNLOADED`. |
| `set_block(x, y, z, block_id)` | Place one block; journaled. |
| `fill_box(x1, y1, z1, x2, y2, z2, block_id)` | Fill a bounded box; cap 512 voxels; journaled. |
| `place_prefab(prefab_id, x, y, z)` | Place a Hytale asset/server prefab at an exact origin; journaled when possible. |
| `particle(particle_id, x, y, z)` | Emit a small marker particle to the calling player. |
| `get_time()` | Return `{hour, day_progress, moon_phase, sunlight_factor, date_time}`. |

## Sandbox

Available Lua libraries: `string`, `table`, `math`, `bit32`, and safe base functions.

Blocked globals: `io`, `os`, `require`, `package`, `module`, `load`, `loadfile`, `dofile`,
`loadstring`, `print`, `coroutine`, `debug`, `collectgarbage`, and `luajava`.

Runtime caps: about 15 seconds wall-clock and 20,000,000 VM instructions. Tight infinite loops
abort; `wait()` does not burn the instruction budget.

## Preflight

`check_script` and `save_script` compile in the same sandbox that `run_script` uses, so syntax
errors are caught before execution. This does not validate live world semantics: bad block ids,
unloaded chunks, missing prefab ids, or no player context still fail at runtime.
