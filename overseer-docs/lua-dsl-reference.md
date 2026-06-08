# Overseer Lua Scene DSL — Reference

Status: living reference (2026-06-07). Authoritative spec for the Lua scripts the Overseer can
author, store, and run. Engine: the isolated [`com.codelabchaos.lua`](../src/main/java/com/codelabchaos/lua)
sandbox (LuaJ). Design rationale: [`dsl-research.md`](dsl-research.md) §12.

> The LLM does **not** need to read this file to author scripts — the `save_script` tool
> description embeds a compact authoring spec. This doc is the canonical, human-facing version and
> the place to extend when the host API grows.

---

## 1. What a script is

A small Lua program that runs on the server to do timed / conditional / repeated work in one shot,
instead of the Overseer issuing many sequential tool calls. Scripts are stored as JSON envelopes
in the Overseer's own folder, `<save>/mods/synthoverseer/scripts/<name>.json`, and are reusable.

Envelope (what's on disk — the tools build this for you):

```json
{
  "name": "stone_rain",
  "description": "Count down N stones with a pause between each.",
  "version": 1,
  "params": [ { "name": "count", "type": "int", "default": 5 } ],
  "lua": [
    "for i = count, 1, -1 do",
    "  say(i .. ' to go')",
    "  wait(500)",
    "end",
    "say('liftoff')"
  ]
}
```

`lua` is stored as an array of lines for readability; a single string works too. Declared
`params` are bound as Lua **globals** at run time (here `count` is usable directly), overridable
per run.

---

## 2. Host API (the "SDK")

Functions the sandbox exposes to scripts. **Source of truth:**
[`LuaApiCatalog`](../src/main/java/com/codelabchaos/synthoverseer/scene/LuaApiCatalog.java),
which the **`lua_api` tool** serialises live to the Overseer and which `LuaApiCatalogTest`
drift-locks against the real bindings. This table mirrors it:

| Function | Effect |
|---|---|
| `say(text)` | Emit one line of output (chat for `/os-script`; returned to the model for `run_script`). |
| `wait(ms)` | Pause the script `ms` milliseconds. Sliced internally; aborts promptly on cancel / time cap. Does not consume the instruction budget. |

> World-mutating verbs (`place`, `fill_box`, `place_falling`, `particle`, `solid_at`, …) are the
> **next** addition. When added they run on the world thread and journal through
> `PlacementJournal`/`BlockSnapshots` for undo. Adding one = bind it in the host + add a
> `LuaApiCatalog` entry (the drift test enforces both) + a smoke case; `lua_api` and this table
> then reflect it automatically.

## 3. Available Lua

Standard Lua 5.2 language: locals, `if/elseif/else`, numeric and generic `for`, `while`,
`repeat`, functions, tables, string concatenation (`..`), `#length`, etc. Plus these standard
libraries: **`string`**, **`table`**, **`math`**, **`bit32`**, and the safe base functions
(`pairs`, `ipairs`, `tostring`, `tonumber`, `type`, `select`, `pcall`, `error`, `assert`,
`setmetatable`, …).

## 4. Blocked (sandbox)

These are removed — using them is a runtime error (`attempt to index a nil value`):

`io`, `os`, `require`, `package`, `module`, `load`, `loadfile`, `dofile`, `loadstring`, `print`
(use `say`), `coroutine`, `debug`, `collectgarbage`.

No filesystem, no process, no network, no arbitrary Java (`luajava` is never loaded), no dynamic
code loading.

## 5. Limits

| Cap | Default | Behaviour |
|---|---|---|
| Wall clock | 15 s | Script aborted with "time budget exceeded". |
| Instruction budget | 20,000,000 | Aborts runaway / infinite loops ("instruction budget exceeded"). `while true do end` is caught. |
| Cancel | — | A run can be cancelled; the script unwinds at the next check / wait slice. |

`wait()` does **not** burn the instruction budget — long pauses are fine; tight infinite loops are
not.

## 6. Errors

- **Syntax errors** are caught at *save* time (`save_script` compiles before persisting) and at run
  time — a script that doesn't compile is never stored or executed; you get the message to fix.
- **Runtime errors** (e.g. calling a blocked global) abort the run and are returned as the status.

## 7. Tools (how the Overseer manages scripts)

All gated by `overseer.luascript.enabled` (default **on**) plus each tool's own toggle.

| Tool | Purpose |
|---|---|
| `list_scripts` | List saved scripts (name, description, params). Catalog-first: check before authoring. |
| `read_script` | Read one script's full source + metadata (to review or edit). |
| `save_script` | Create or update a script. Compiles first (syntax gate) — won't save broken Lua. |
| `run_script` | Run a saved script (with optional param overrides) or inline Lua; returns `say()` output + status. |
| `delete_script` | Remove a script permanently. |

Typical authoring loop: `list_scripts` → (`read_script` to edit) → `save_script` →
`run_script` to verify → iterate.

## 8. In-game (no-LLM) surface

`/os-script` mirrors the tools for direct dev use, with real-time chat output:

```
/os-script eval <lua…>          run inline Lua now
/os-script run <name> [k=v …]   run a saved script with param overrides
/os-script list                 list saved scripts
/os-script reload               re-scan the scripts folder from disk
```

## 9. Examples

Countdown with a parameter:

```lua
for i = count, 1, -1 do
  say(i)
  wait(500)
end
say('go')
```

Build a small multiplication table (pure compute, no waits):

```lua
for a = 1, 3 do
  local row = ''
  for b = 1, 3 do row = row .. (a * b) .. ' ' end
  say(row)
end
```

## 10. Maintainer notes

- Engine lives in the **portable** package `com.codelabchaos.lua` (zero overseer deps; copy + add
  `org.luaj:luaj-jse` to reuse elsewhere). App glue (catalog, tools, command, config flag) lives
  outside it on purpose.
- Sandbox assembly order matters: load `BaseLib` + `PackageLib` + stdlibs + `DebugLib` **before**
  stripping the dangerous globals — every stdlib registers into `package.loaded` on load, so
  removing `package` early throws "attempt to index ? (a nil value)". Regression-locked by
  `LuaSandboxSmokeTest`.
- The infinite-loop guard is a `DebugLib.onInstruction` override (fires every instruction once
  DebugLib is loaded), not `debug.sethook`.
- When you add a host verb, update §2 here **and** the `save_script` tool description (the LLM's
  in-context spec), and add a smoke-test case.
```
