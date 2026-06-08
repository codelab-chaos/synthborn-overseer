# DSL Research — Internal World Operations vs Overseer Tools

Status: research note (2026-06-07). Informs a future **Scene DSL** so the Overseer can emit
one script instead of orchestrating many sequential LLM tool calls.

Related docs:

- SDK signatures (916 packages): [`docs/sdk-reference/`](../../../docs/sdk-reference/)
- Human console guide: [`hytale-admin-console-commands.md`](hytale-admin-console-commands.md)
- Raw command dump: [`hytale-console-commands.md`](hytale-console-commands.md)
- Curated machine catalog: [`../src/main/resources/synthoverseer/builder-commands.json`](../src/main/resources/synthoverseer/builder-commands.json)
- Particle / timed effects: [`how-to-spawn-effects.md`](how-to-spawn-effects.md)
- Sprint backlog (B-3 macros, falling blocks): [`../overseer-sprint-board.md`](../overseer-sprint-board.md)

---

## 1. Do we have good documentation of internal world operations?

**Partially.** We have strong *discovery* material but weak *semantic* documentation.

| Source | What it gives you | Gap |
|---|---|---|
| `docs/sdk-reference/` | Auto-generated Java signatures for ~4,920 public classes across 915 packages. Regenerate via `tools/sdk/extract-sdk-reference.js`. | No behavior, threading rules, or “when to use X vs Y”. You must read implementation or live-test. |
| `overseer-docs/hytale-admin-console-commands.md` | Operator-friendly guide for block, BuilderTools, prefab, and admin verbs. | Not exhaustive; excludes many registry commands. |
| `overseer-docs/hytale-console-commands.md` | Full dump from a live server (`/os commands` or `tools/overseer/dump-console-commands.js`). | Raw list — no param schemas, no safety tags. |
| `builder-commands.json` | **Best machine-readable write catalog today**: 74 curated commands with params, tags, examples, permission notes. | Only what we chose to allowlist for `run_builder_command`. Thousands of other slash commands exist. |
| `_Assets/Server/ScriptedBrushes/` | Data-driven **operation pipelines** (mask → pattern → set → offset → …). 39+ JSON brushes. | Not indexed in our SDK reference; not wired to Overseer. Player-held editor tools. |
| `_Assets/Server/MacroCommands/` | Data-driven **linear command scripts** with `wait`. 11 examples. See **§2.4**. | No loops/conditionals. Not yet exposed via Overseer (planned B-3). |
| `how-to-spawn-effects.md` | `ParticleUtil`, audience targeting, `scheduleAtFixedRate` + `world.execute` pattern. | Visual-only; not a general world-mutation DSL. |

**Bottom line:** We can enumerate *interfaces* reliably from `docs/sdk-reference/` and
`builder-commands.json`. We cannot yet say “here is the complete, validated semantics of
every world-changing op” in one place. This document is a first pass at that index, scoped
to what a Scene DSL would need.

---

## 2. Three ways the engine exposes world-changing power

Everything the Overseer can do bottoms out in one of these paths:

```
┌─────────────────────────────────────────────────────────────────┐
│  Overseer DSL (proposed)                                          │
│  SceneScript / Macro / typed opcodes                              │
└───────────────────────────┬─────────────────────────────────────┘
                            │
        ┌───────────────────┼───────────────────┐
        ▼                   ▼                   ▼
  Slash commands      Direct SDK calls     Data-driven assets
  (CommandManager)    (world thread)       (JSON at boot / hot-load)
        │                   │                   │
        │                   │                   ├─ MacroCommands
        │                   │                   ├─ ScriptedBrushes
        │                   │                   └─ NPC roles / block tick procedures
        │                   │
        ├─ BuilderTools     ├─ chunk.setBlock / BlockSelection.place
        ├─ /block …         ├─ ParticleUtil / FallingBlock.fallBlock
        ├─ /prefab …        ├─ NPCPlugin.spawnNPC
        └─ /warp, /weather  └─ WorldTimeResource, Teleport, …
```

### 2.1 Slash commands (`CommandManager.handleCommand`)

- **How Overseer uses it:** `run_builder_command` (allowlisted 74 commands),
  `exec_command` (denylist-gated escape hatch), `undo_last_*` (dispatches `/undo`).
- **Pros:** Inherits player permissions, BuilderTools undo stack, Hytale’s own parsers.
- **Cons:** Selection-dependent state (pos1/pos2), chat output not captured in tool JSON,
  async completion can exceed LLM tool timeouts on large edits, no loops in a single dispatch.

### 2.2 Direct SDK calls (`world.execute` on world thread)

- **How Overseer uses it:** `place_blocks`, `materialize_*`, `set_voxel_tag`, `teleport_player`,
  `set_time`, `highlight_volume`, prefab placement helpers, surroundings scanner reads.
- **Pros:** Structured JSON in/out, caps and validation in our code, composable in Java.
- **Cons:** We own threading, undo semantics, and permission policy per tool.

### 2.3 Data-driven assets (engine interprets JSON)

| Asset type | Location | Shape | Loop / wait? |
|---|---|---|---|
| **MacroCommands** | `_Assets/Server/MacroCommands/` | `"Commands": ["time set {t}", "wait 2", "tp home"]` | `wait N` only; no branch/loop |
| **ScriptedBrushes** | `_Assets/Server/ScriptedBrushes/` | `"Operations": [{ "Id": "mask", … }, { "Id": "set" }]` | Sequential pipeline; save/load brush config |
| **Block tick procedures** | block type assets | `TickProcedure` subclasses (growth, chance split) | Per-tick on flagged blocks |
| **NPC instructions** | `_Assets/Server/NPC/Roles/` | Sensor / action / instruction graphs | Entity-scoped, not general world scenes |

These are the closest **native DSLs** in Hytale. A SynthOverseer Scene DSL should borrow their
*opcode vocabulary* (mask, set, wait, offset) even if execution lives in our plugin.

### 2.4 Hytale MacroCommands — capabilities and limits

**Asset root:** `_Assets/Server/MacroCommands/` (11 JSON files in our dump).
**SDK:** `com.hypixel.hytale.builtin.commandmacro` — `MacroCommandPlugin`,
`MacroCommandBuilder`, `MacroCommandBase`, `WaitCommand`, `MacroCommandReplacement`.
**Console:** macros register as slash commands (e.g. `/heal`, `/kit iron`, `/settimeandgohome`).
See also `/wait` and `/echo` in [`hytale-console-commands.md`](hytale-console-commands.md).

MacroCommands are **not** just “run one command.” They are a thin **linear orchestration
layer** over the normal slash-command system. Useful for admin/kit shortcuts; **not** a scene
animation engine.

#### JSON schema (observed in shipped assets)

| Field | Purpose | Example |
|---|---|---|
| `Name` | Command name/path. Spaces → nested subcommands. | `"kit iron"` → `/kit iron` |
| `Description` | Localization key | `"server.commands.heal.desc"` |
| `Commands` | Ordered list of slash-command strings | `["player stat settomax Health", …]` |
| `Parameters` | Optional invoke-time args substituted as `{name}` in `Commands` | `{timeOfDay}`, `{world}` |
| `Aliases` | Alternate command names | `["macrotest"]`, `["/del", "/d"]` |
| `PermissionGroup` | Gate for the **whole** macro | `"hytale:Builder"` |

Parameterized example (`_Examples/SetTimeAndGoHome.json`):

```json
{
  "Name": "setTimeAndGoHome",
  "Aliases": ["macrotest"],
  "Parameters": [
    { "Name": "timeOfDay", "Requirement": "Required", "ArgType": "Integer" },
    { "Name": "world", "Requirement": "Default", "ArgType": "World",
      "DefaultValue": "Default" }
  ],
  "Commands": [
    "time set {timeOfDay}",
    "wait 2",
    "tp home --world={world}"
  ]
}
```

`ArgType` values seen in assets: **Integer**, **World**. SDK also exposes
`MacroCommandReplacement` for substituting arg values into command text — no shipped asset
uses a separate `Replacements` block; only `{paramName}` placeholders in the example above.

#### What macros *can* do

| Capability | Shipped example |
|---|---|
| Multi-step sequences | `Kit_Iron.json` — 13 commands (clear inv → armor → many `give`s) |
| Pause between steps | `SetTimeAndGoHome` — `"wait 2"` (`WaitCommand`, async) |
| Invoke-time parameters | `setTimeAndGoHome` — `{timeOfDay}`, `{world}` |
| Aliases | `delete` → `/del`, `/d`; `setTimeAndGoHome` → `macrotest` |
| Permission on macro | `unstuck`, `fillsignature`, `resetrotation` → `hytale:Builder` |
| Nested command paths | `"Name": "kit iron"` under `/kit` collection |
| Runtime load (SDK) | `MacroCommandPlugin.loadCommandMacroAsset(...)` — hot-register after boot |

#### Hard limitations

**No control flow**

- No loops (`repeat`, `while`, `for`)
- No conditionals (`if`, `else`, branch on world state)
- No variables beyond macro parameters at invoke time
- No reading command output — cannot branch on `/block get` result

Scenes like “random block every 0.5s until solid” are **out of scope** for MacroCommands alone.

**Commands-only execution**

Each `Commands` line is parsed and dispatched **as if the player typed it**. That inherits:

| Constraint | Example |
|---|---|
| Per-step permissions | `/wait` requires `hytale:WorldEditor` in the registry — macros using `wait` may fail for Builder-only players |
| BuilderTools selection state | `DeleteCommand.json` is only `"set Empty"` — **requires pos1/pos2 already set**; macro does not establish selection |
| Player context | Steps are caller-scoped (`give`, `tp top`, `player stat …`) |
| Native syntax only | Flags like `--quantity=100`, `--set` must match command parser |

No direct SDK access: no `chunk.setBlock`, `ParticleUtil`, `FallingBlock.fallBlock`, or
`NPCPlugin.spawnNPC` unless a slash command exists for it.

**Timing**

- Only `wait <seconds>` between steps — not milliseconds, not per-tick, not “until condition”
- One shot per invocation — no background loop; call the slash command again to repeat

**Composition and ops**

- Nested macro calls (one macro invoking another by name) — **unverified**; may work if the
  name is registered, not documented as a feature
- No transaction/undo wrapper — undo depends on each underlying command (BuilderTools yes,
  `give` no)
- No cancel API in the JSON format — runs until done or a step errors
- Boot-time assets in `_Assets` unless using runtime `loadCommandMacroAsset`
- **Not in Overseer today** — not in `builder-commands.json`; LLM cannot dispatch without
  B-3 (`define_command`) or `exec_command`

#### Shipped macros by pattern (what they’re actually for)

| Macro | `Commands` pattern | Note |
|---|---|---|
| `heal` | Two `player stat settomax` | Quick restore |
| `neardeath` | `player stat set Health 1` | Single stat tweak |
| `fillsignature` | `player stat settomax SignatureEnergy` | Builder-gated |
| `unstuck` | `tp top` | Builder-gated |
| `resetrotation` | `tp ~ ~ ~ --pitch=0 --yaw=0 --roll=0` | Builder-gated |
| `noon` | `time set noon` + `time pause` | World state |
| `kit iron` / `kit adamantite` | Long linear `give` loadouts | 13 steps each |
| `kit debug` | Short QA kit | 4 steps |
| `delete` | `set Empty` | **Selection-dependent** |
| `setTimeAndGoHome` | params + `wait` + `tp home` | Most “script-like” example |

#### Overseer placement (Tier B)

MacroCommands map to **Tier B** in §7 — complement to Scene DSL (Tier A), not a replacement.

| Good for | Not good for |
|---|---|
| “Run this kit” | Animation loops |
| “Set time, wait 2s, warp home” | Physics scenes (falling blocks) |
| Player-defined shortcuts (B-3) | Conditional world logic |
| Linear admin playlists | SDK calls without a slash command |

Planned B-3 surface: `define_command`, `list_overseer_commands`, `undefine_command` via
`MacroCommandBuilder`, persisted per-player at `<save>/synthoverseer/macros/<uuid>.bson`.
Sprint v1 caps: 10 macros/player, body ≤ 8 commands, no conditional logic.

---

## 3. Taxonomy of internal world-changing interfaces

Grouped by domain. **Bold** = SDK package or command family with clear write surface.
*Italic* = read-only or context-only for DSL (still useful in scripts).

### 3.1 Blocks and volumes

| Operation | SDK / command surface | Notes |
|---|---|---|
| Set one block | `WorldChunk.setBlock`, `/block set`, `place_blocks` | `SetBlockSettings`, `PlaceBlockSettings` flags exist |
| Set region / selection | BuilderTools `/set`, `/fillblocks`, `/clearblocks`, `/replace`, `/hollow`, `/walls` | Requires pos1+pos2 |
| Bulk find/replace | `/block bulk find`, `/block bulk replace` | Radius in chunks — broad/destructive |
| Enable block ticking | `/block setticking`, `ChunkFlag.TICKING` (SynthUnits validation pattern) | Staged blocks need ticking to break/drop |
| Falling block physics | **`FallingBlock.fallBlock`**, `generateFallingBlock`, `FallingBlockTickingSystem` | Blocks with `SupportDropType: Fall` + `FallingBlockSettings` |
| Block entity / container | `BlockModule.ensureBlockEntity`, `setBlockEntity` | Chests, markers, etc. |
| Scripted brush pipeline | `_Assets/Server/ScriptedBrushes/*.json` ops: `mask`, `pattern`, `material`, `set`, `offset`, `dimensions`, `smooth`, `shape`, … | Editor-tool context; spatial, not timed |
| Block spawner table | `BlockSpawnerPlugin`, `/blockspawner set` | Weighted random placement at a spawner block |
| Block tick procedure | `BlockTickPlugin`, `TickProcedure.onTick` | Data-driven per-block transforms (crops, etc.) |
| Fluid | `builtin.fluid` | Replace/clear water-lava regions |
| Random tick | `builtin.randomtick` | World-gen / emergent block updates |

### 3.2 Selection, clipboard, transform (BuilderTools)

| Operation | Command | Undo stack? |
|---|---|---|
| Define bbox | `pos1`, `pos2`, `deselect`, `expand`, `contract`, `shift`, … | N/A |
| Copy / cut / paste | `copy`, `cut`, `paste` | Yes |
| Move / flip / rotate / stack | `move`, `flip`, `rotate`, `stack` | Yes |
| History | `undo`, `redo`, `clearhistory` | — |
| Clear entities in selection | `clearentities` | Destructive |
| Global mask | `gmask` | Affects subsequent ops |

SDK entry: `BuilderToolsPlugin.computeSelectionCopy`, `BlockSelection`, `addToQueue`.

### 3.3 Prefabs

| Operation | SDK / command | Overseer tool |
|---|---|---|
| Paste prefab | `PrefabStore`, `/prefab load` | `place_prefab`, `confirm_prefab_preview` |
| Save selection as prefab | `PrefabStore.saveServerPrefab`, `/prefab save` | `save_prefab` |
| List / delete | `/prefab list`, `/prefab delete` | `list_saved_prefabs`, catalog tools |
| Compile spec → placement | `BlockSelection.addBlockAtWorldPos` + `.place` | `materialize_building`, `materialize_village` |
| Preview ghost | Custom UI + debug overlay | `preview_prefab`, `nudge_prefab_preview` |

### 3.4 Entities and NPCs

| Operation | SDK / command | Overseer today |
|---|---|---|
| Spawn NPC | **`NPCPlugin.spawnNPC`**, `/npc spawn` (registry) | Read tools only (`search_npc`, `npc_details`) |
| NPC director verbs | `server.npc.commands.*` (freeze, say, attack, role, …) | Not wired — sprint B-NPC |
| Spawn item entity / projectile | `server.core.modules.entity.item`, `projectile` | Not wired |
| Deployables | `builtin.deployables` (`playAnimation`, place config) | Not wired |
| Clear entities | `clearentities` (selection) | Via `run_builder_command` only |

### 3.5 Player and world state

| Operation | SDK / command | Overseer tool |
|---|---|---|
| Teleport | `Teleport.createForPlayer`, `/tp` | `teleport_player` (SDK); warps via `run_builder_command` |
| Warps | `TeleportPlugin.addWarp`, `warp set/go` | `run_builder_command` only |
| Time | `WorldTimeResource.setDayTime`, `/time` | `set_time`, `get_time` |
| Weather | `builtin.weather` commands | `get_weather`; set via `run_builder_command` |
| Gamemode / stats / effects | player command package | `run_builder_command` |
| Inventory give/clear | `/give`, `/inventory clear` | `run_builder_command` |
| Sound | `/sound 2d`, `/sound 3d` | `run_builder_command` |
| Map markers | `UserMapMarkersStore` | Not wired — sprint B-1.5 |

### 3.6 Visual / non-destructive feedback

| Operation | SDK | Overseer tool |
|---|---|---|
| Particles | `ParticleUtil.spawnParticleEffect` | `highlight_volume`, query ripple, busy indicator |
| Scheduled pulses | `ScheduledExecutorService` + `world.execute` | `HighlightRegistry`, see `how-to-spawn-effects.md` |
| Voxel tags + nameplate | Sidecar JSON + `Nameplate` entity | `set_voxel_tag` |
| Route / lidar / sonar | Custom scanners on `chunk.getBlock` | `route_path`, `lidar_sphere`, `query_surroundings` |

### 3.7 Meta / sequencing (not world writes, but DSL control flow)

| Mechanism | Capability | DSL relevance |
|---|---|---|
| Hytale `MacroCommands` | Linear commands + `wait` | Tier-1 script backend (B-3) |
| `commandmacro.WaitCommand` | Async delay between commands | Maps to `wait_ms` opcode |
| Overseer `PromptPipeline` tool loop | ≤5 tool calls per LLM turn | **Not** a scene runner — wrong abstraction |
| Plugin `executor().scheduleAtFixedRate` | Background timed ops | Scene runner clock |

---

## 4. What SynthOverseer tools use today

### 4.1 Write tools (mutate world or player state)

| Tool | Primary internal interface | Wrapper type |
|---|---|---|
| `place_blocks` | `WorldChunk.setBlock` + `BlockType.fromString` | Direct SDK |
| `run_builder_command` | `CommandManager` → 74 catalog commands | Slash command |
| `exec_command` | `CommandManager` (denylist) | Slash command |
| `materialize_building` | `BlockSelection.place` via `PrefabHelper` | Direct SDK |
| `materialize_village` | Same + village solver | Direct SDK |
| `place_prefab` | `PrefabStore` paste path | Direct SDK |
| `save_prefab` | `PrefabStore.saveServerPrefab` | Direct SDK |
| `remove_placement` | Snapshot restore (`chunk.setBlock` loop) | Direct SDK |
| `undo_last_placement` / `undo_last_n_placements` | `/undo` dispatch | Slash command |
| `set_voxel_tag` | `chunk.setBlock` + entity `Nameplate` | Direct SDK + sidecar |
| `teleport_player` | `Teleport` + `PendingTeleport` | Direct SDK |
| `set_time` | `WorldTimeResource.setDayTime` | Direct SDK |
| `remember` / `update_memory` / `forget` | File sidecar | Not world API |
| `preview_prefab` / `nudge_*` / `confirm_*` / `cancel_*` | Debug overlay packets | Client visual only until confirm |

### 4.2 Read / plan tools (DSL inputs, not mutators)

`query_surroundings`, `prospect_blocks`, `lidar_sphere`, `scan_terrain`, `route_path`,
`search_prefabs`, `prefab_details`, `search_npc`, `npc_details`, `lookup_recipe`,
`bench_recipes`, `craftable_from_inventory`, `list_builder_commands`, `list_commands`,
`read_server_log`, `list_placements`, `list_highlights`, `list_voxel_tags`,
`list_saved_prefabs`, `list_block_roles`, `propose_building`, `revise_spec`,
`propose_village`, `rate_prefab`, `get_time`, `get_weather`, `recall`, `list_memories`.

### 4.3 `run_builder_command` catalog coverage (74 commands)

| Category | Count | Examples |
|---|---|---|
| buildertools | 31 | `fillblocks`, `replace`, `paste`, `undo`, `stack`, … |
| blocks | 14 | `block set`, `block bulk replace`, `block setticking`, … |
| warp | 4 | `warp go`, `warp set`, … |
| weather | 3 | `weather set`, `weather get`, `weather reset` |
| player | 12 | `give`, `heal`, `gamemode`, `spawn`, `inventory clear`, … |
| stats | 6 | `player stats set`, `player stats add`, … |
| effects | 2 | `player effect apply`, `player effect clear` |
| sound | 2 | `sound 2d`, `sound 3d` |

**Not in catalog** (exist in SDK/registry but not allowlisted): `/prefab save|load|list`,
`/npc spawn`, `/time` (we use `set_time` SDK instead), `/tp`, `/blockspawner`, `/spawnblock`,
fluid commands, instance/portal verbs, most of `/editprefab` (UI-heavy — intentionally excluded).

---

## 5. Gap analysis — SDK ops useful for a Scene DSL but not first-class tools

High-value candidates to expose as **DSL opcodes** (not necessarily as separate LLM tools):

| Opcode (proposed) | Engine source | Why for DSL |
|---|---|---|
| `wait` | Macro `wait`, `WaitCommand` | Timing without LLM round-trips |
| `repeat` / `for` | *Not native* — our `SceneRunner` | Animation loops (falling blocks, pulses) |
| `place` | `chunk.setBlock` | Already in `place_blocks`; needs per-step form |
| `place_falling` | `FallingBlock.fallBlock` | Physics scenes |
| `particle` | `ParticleUtil` | Feedback layer |
| `select` / `fill` / `replace` | BuilderTools commands | Volume ops — wrap as bbox args, not pos1/pos2 state |
| `paste_prefab` | `PrefabStore` | One opcode vs multi-tool preview flow |
| `spawn_npc` | `NPCPlugin.spawnNPC` | Encounter scripts |
| `set_weather` / `play_sound` | catalog commands | Atmosphere |
| `run_macro` | `MacroCommandPlugin.loadCommandMacroAsset` | Player-defined templates (B-3) |
| `brush_run` | ScriptedBrush JSON | *Research spike* — may require player holding editor tool |
| `if_block` / `until_block` | `chunk.getBlock` + air/solid check | Conditional fall / raycast scripts |

---

## 6. Why not just chain LLM tool calls?

The current `PromptPipeline` runs a **bounded tool loop** (max ~5 calls per LLM response).
That is turn-based orchestration:

- Each step pays LLM latency + HTTP + tool JSON overhead.
- No background timing — a `wait 500ms` inside a tool call blocks the tool thread or needs
  internal scheduling anyway.
- Selection state (`pos1`/`pos2`) does not survive across disconnected tool calls unless the
  LLM perfectly re-establishes coordinates every turn.
- Rate limits and cost scale with sequence length.

A **Scene DSL** should compile to a single `run_scene({ script })` (or a saved macro id) that
executes locally on the server scheduler until done or cancelled.

---

## 7. Proposed DSL shape (draft)

Three tiers — **author at the highest tier that fits**, implement at the lowest tier that
is safe.

### Tier A — Scene script (new, SynthOverseer-owned)

JSON or compact text aimed at timed / conditional behavior:

```json
{
  "name": "falling_block_rain",
  "anchor": { "x": 100, "y": 80, "z": -200 },
  "steps": [
    { "op": "repeat", "every_ms": 500, "count": 20, "body": [
        { "op": "place_falling", "block": { "random": ["Rock_Stone", "Rubble_Stone"] },
          "at": { "dx": 0, "dy": 32, "dz": 0 }, "impact": "break" }
    ]},
    { "op": "wait", "ms": 12000 },
    { "op": "stop" }
  ]
}
```

**Runtime:** `SceneRunner` on a dedicated scheduler → each mutating step via `world.execute`.
Caps: max duration, max concurrent scenes per player, default-deny write ops.

### Tier B — Macro script (Hytale native, B-3)

Reuse `MacroCommandBuilder` — best for **linear admin shortcuts** (“heal + feed + warp home”).
Full capability/limit list: **§2.4**.

```json
{ "Commands": ["weather set clear", "wait 1", "player stat settomax Health"] }
```

No `repeat`, no `if`. Good complement to Tier A, not a replacement.

### Tier C — Brush pipeline (Hytale native, editor)

Reuse ScriptedBrush `Operations` for **spatial** edits (terraform, ruin damage, path carving).
Likely invoked as “run brush X centered at anchor” after a spike on whether server-side brush
execution works without the player holding the editor item.

### Tier D — Builder command batch (existing)

For large one-shot edits, a script can emit an ordered list of `run_builder_command` lines
*inside* Tier A as `{ "op": "command", "name": "fillblocks", "args": { "block": "Rock_Stone" } }`
but **must** manage selection explicitly:

```json
{ "op": "command", "name": "pos1", "args": { "x": 0, "y": 64, "z": 0 } },
{ "op": "command", "name": "pos2", "args": { "x": 10, "y": 74, "z": 10 } },
{ "op": "command", "name": "fillblocks", "args": { "block": "Rock_Stone" } }
```

Prefer wrapping common bbox patterns as `{ "op": "fill_box", "min": …, "max": …, "block": … }`
that calls SDK directly — avoids selection leakage between scripts.

---

## 8. Mapping: DSL opcode → implementation target

| DSL opcode | Implement via | In Overseer today? |
|---|---|---|
| `place` | `chunk.setBlock` | `place_blocks` |
| `place_box` | `BlockSelection.place` | `materialize_building` (compiler path) |
| `clear_box` | BuilderTools or SDK loop | `run_builder_command` → `clearblocks` |
| `replace` | BuilderTools | `run_builder_command` |
| `paste_prefab` | `PrefabStore` | `place_prefab` |
| `particle` | `ParticleUtil` | `highlight_volume` (partial) |
| `wait` | scheduler sleep | pattern in `how-to-spawn-effects.md` |
| `repeat` | `scheduleAtFixedRate` | highlight / ripple only |
| `place_falling` | `FallingBlock.fallBlock` | **no** |
| `spawn_npc` | `NPCPlugin.spawnNPC` | **no** |
| `teleport` | `Teleport` API | `teleport_player` |
| `set_time` | `WorldTimeResource` | `set_time` |
| `command` | `CommandManager` | `run_builder_command` |
| `tag_voxel` | `VoxelTagStore` + marker | `set_voxel_tag` |
| `if_air` / `until_solid` | `chunk.getBlock` | `query_surroundings` (read only) |

---

## 9. Documentation recommendations

1. **Keep `builder-commands.json` as the command DSL vocabulary** — extend with `dsl_opcode`
   aliases when we wrap a command in Scene scripts.
2. **Add `docs/world-operations-index.md`** (repo-level) — optional follow-up; auto-generate
   from this table + SDK package list.
3. **Spike ScriptedBrushes server invocation** — one brush, one anchor, document whether
   player-held tool is required.
4. **Spike `FallingBlock.fallBlock`** — `/os-scene-test` proof for Tier A `place_falling`.
5. **Document threading once in SceneRunner** — all opcodes in §3.1–3.4 must run on world
   thread; scheduler only owns timing.

---

## 10. Suggested next stories

| Story | Outcome |
|---|---|
| **SceneRunner skeleton** | Register script, run `wait` + `particle` + `place`, cancel handle |
| **`run_scene` tool** | LLM submits Tier A JSON; default-deny; audit log |
| **Opcode: `place_falling`** | Uses `builtin.fallingblocks` |
| **B-3 macros** | Tier B `define_command` + `run_macro` opcode |
| **BBox helpers** | `fill_box` / `replace_box` SDK wrappers — drop pos1/pos2 from DSL |
| **Capture macro from scene** | Successful scene → save as MacroCommand asset |

---

## 11. Quick reference — builtin packages with world-write potential

From `docs/sdk-reference/com.hypixel.hytale.builtin.*` survey (see sprint board §Builtins
Unlocked). Packages marked **wired** have a dedicated Overseer tool or catalog entry today.

| Package | Write surface | Overseer |
|---|---|---|
| `buildertools` | Selection, paste, fill, undo | **wired** (`run_builder_command`) |
| `commandmacro` | Macro registration, wait | planned B-3 |
| `fallingblocks` | Fall + impact | gap |
| `blocktick` / `blockspawner` / `blockphysics` | Tick, spawn, physics | gap |
| `fluid` | Fluid replace | gap |
| `teleport` | Warps | partial (command only) |
| `weather` | Force weather | partial (command only) |
| `ambience` | Ambient zones | gap |
| `deployables` | Place + animate deployables | gap |
| `crafting` | Recipe registry | read tools only |
| `locate` | Feature search | gap (read) |
| `path` | Engine pathing | gap |
| `hytalegenerator` | Terrain/props | far future |
| `asseteditor` | Asset writes | research spike B-4 |
| `server.npc` | Spawn + director commands | read only today |

---

## 12. DSL execution approaches — three eval/exec options (no macro hybrid)

**Decision (2026-06-07).** Logic lives in an **Overseer-owned eval/exec runtime**, *not* in a
native-macro hybrid. Native MacroCommands (§2.4, Tier B) remain useful only as optional
**linear leaf subroutines** a script may call (`run_macro`); they are never the host of control
flow. Rationale: the macro substrate is commands-only and cannot reach SDK ops
(`FallingBlock.fallBlock`, `ParticleUtil`, journaled `chunk.setBlock`, `NPCPlugin.spawnNPC`),
cannot do sub-second/per-tick timing, cannot branch on world state, and has only patchy undo.
Control flow must live at the same layer as the ops it drives — for us that is the SDK runner.

### 12.0 The principle: AST is the contract, the language is a frontend

Whichever option we pick, the durable asset is **one interpreter + one host API + one scene
runtime** (scheduler for timing, `world.execute` for every mutation, `PlacementJournal` +
`BlockSnapshots` for undo, static caps for safety). The three options below differ only in the
*authoring surface* that compiles/binds down to that runtime. Keeping the **AST/IR as the
contract** makes the syntax choice reversible — we never rebuild the runner if we change the
frontend.

### 12.1 Comparison example

All three render the same scene: *rain 20 random stones every 500 ms from 32 blocks above the
cursor, then carve straight down until solid.* It exercises a **timed loop** and a
**conditional** — the two things native macros can't express.

**Option A — Typed JSON-AST interpreter (data-as-code IR)**

```json
{ "name": "stone_rain", "anchor": "$cursor", "limits": { "max_ms": 20000, "max_ops": 500 },
  "body": [
    { "op": "repeat", "count": 20, "every_ms": 500, "do": [
      { "op": "place_falling", "block": { "rand": ["Rock_Stone","Rubble_Stone"] },
        "at": [0,32,0], "impact": "break" } ]},
    { "op": "until", "cond": { "solid_at": [0,-1,0] }, "max": 64, "do": [
      { "op": "move_cursor", "by": [0,-1,0] },
      { "op": "place", "block": "Empty", "at": [0,0,0] } ]}
  ]}
```

**Option B — Custom textual pseudo-language ("OverseerScript")**

```
scene stone_rain at $cursor limit 20s/500ops {
  repeat 20 every 500ms {
    place_falling rand(Rock_Stone, Rubble_Stone) at +0,+32,+0 impact break
  }
  until solid(+0,-1,+0) max 64 {
    cursor += +0,-1,+0
    place Empty at here
  }
}
```

**Option C — Embedded sandboxed engine (LuaJ recommended; Commons-JEXL lighter alt)**

```lua
scene("stone_rain", { anchor = cursor, max_ms = 20000, max_ops = 500 }, function(s)
  for i = 1, 20 do
    s.place_falling(rand("Rock_Stone","Rubble_Stone"), {0,32,0}, "break"); s.wait(500)
  end
  while not s.solid({0,-1,0}) and s.steps < 64 do
    s.cursor_move({0,-1,0}); s.place("Empty", {0,0,0})
  end
end)
```

### 12.2 Tradeoff matrix

| Dimension | A: JSON-AST | B: Pseudo-lang | C: Embedded (Lua/JEXL) |
|---|---|---|---|
| MVP build cost | **Lowest** | Medium (+ parser) | Medium (+ sandbox/bindings) |
| Surface ergonomics | Verbose, nested | Compact, readable | Familiar, full language |
| Control-flow ceiling | Only opcodes we add | Whatever the grammar allows | Turing-complete, free |
| Static validation | **Full** — whitelist ops + bound loops *before* run | Full — parse + check | Minimal — host sandbox only |
| Runaway protection | Hard caps in interp loop | Hard caps in interp loop | Watchdog timeout + instruction hook |
| LLM authorability | Good (schema → self-correct on validation error) | Good *with* grammar + examples in prompt | **Best** — model already knows Lua/JS |
| New deps | none | none (hand-rolled) | LuaJ (small) or `commons-jexl3` |
| Security surface | tiny | tiny | **largest** — drop `io`/`os`, cap instructions, timeout |
| Undo / threading | we own both | we own both | we own both; host calls hop to `world.execute` |
| Best for | safe MVP + IR target | ergonomic authoring | power users / max expressiveness |

**The deciding tension:** Option C is the *most LLM-friendly* (the model knows Lua/JS cold, near-zero
teaching cost) but the *least statically safe* (Turing-complete — termination can only be watchdogged,
not proven). Option A is the *safest* (validate the whole program and bound every loop before a single
block moves — important for an LLM-authored program running unattended on the scheduler) but the
*clunkiest to author*. B is the middle and is best for **us** (control + safety); a known language is
best for **the model**.

### 12.3 Library notes (Option C, JVM)

| Engine | Verdict | Notes |
|---|---|---|
| **LuaJ** (`org.luaj:luaj-jse`) | **Recommended** | Tiny pure-Java Lua 5.2. Sandbox = build the global table we expose, omit `io`/`os`/`require`. Debug instruction-count hook → infinite-loop kill. Designed for embedded game scripting. |
| **Commons-JEXL** (`org.apache.commons:commons-jexl3`) | Light alt | Expression+script lang with `if`/`for`/`while`; sandbox via `JexlPermissions`. No native instruction cap — wrap in a wall-clock watchdog. Good if we want "rules + light scripting" more than a full language. |
| GraalJS (`org.graalvm.js:js`) | Heavy | Powerful, host-access control via `Context`, but large dep; overkill for MVP. |
| Nashorn / Groovy | Avoid | Nashorn removed from modern JDK; Groovy sandboxing is notoriously hard for untrusted input. |

**Build-cost reality check (LuaJ).** Adding LuaJ to this mod is effectively free: `build.gradle.kts`
already declares `mavenCentral()`, and the `fatJar` task bundles all of `runtimeClasspath` via
`zipTree`, so a new `implementation("org.luaj:luaj-jse:3.0.1")` is shaded into the plugin jar with
**no** shadow plugin, relocation, or vendoring. LuaJ is pure Java, ~500 KB, zero transitive deps,
and runs fine on the Java 25 toolchain (classpath, not module path). The real cost is **sandbox
hardening** (§12.6), not the dependency or runtime perf — a tree-walk interpreter is irrelevant
next to `world.execute` hops for a few-hundred-op scene.

### 12.4 Rule-engine variant (the "and/or" option)

A rule engine is a different **execution model**, not a different syntax: instead of a sequential
program with a counter, evaluate a set of `when <cond> then <action>` rules each tick until
quiescence/termination. Strong for **reactive/emergent** scenes (e.g. "for each block exposed to
air and unsupported → schedule a fall"); weak for **choreographed** sequences (ordering and
termination get fuzzy). It is *orthogonal* to the syntax choice — layer it as an `every_tick` /
`rules` mode over Option A or B rather than introducing a 4th language. Light lib: Easy Rules.
Avoid Drools (too heavy). Most scenes the Overseer authors are choreographed, so this is a
secondary mode, not the primary engine.

### 12.5 Recommendation & MVP path

**Decision (2026-06-07): prototype on Option C / LuaJ.** The team chose the embedded engine — the
LLM already authors Lua fluently, the dependency cost is ~0 (above), and the thread-per-scene
runtime is *simpler* than Option A's resumable async state machine (§12.6). We accept the trade:
runtime watchdogs instead of static loop-bounding. The mitigation is to **keep a thin host-API
boundary** (`say` / `wait` / `place` / `fill_box` / `solid_at` …) as the real contract, so a
JSON-AST frontend (Option A) can be dropped in behind the same API later if Lua's safety story
ever bites — i.e. §12.0 still holds, we're just starting from the Lua frontend.

1. **Smoke test first** (§12.6): LuaJ runs a sandboxed `say` + `wait` + control-flow script from
   in-game chat, and bad syntax is caught and reported — *before* any world-mutating opcode.
2. **Then add world ops** behind the host API: `place`, `fill_box`, `place_falling`, `particle`,
   `solid_at`, `move_cursor` — each hops to `world.execute`, anchor-relative coords only (no
   absolute, no `pos1`/`pos2`), journaled through `PlacementJournal`/`BlockSnapshots` for undo.
3. **Script catalog** (§12.6): JSON-wrapped scripts in the Overseer's own folder, so it can
   create and re-use scripts. `run_scene` / `save_scene` / `list_scenes` LLM tools wrap the same
   engine; default-deny writes; audit log.
4. **Reserve Option A (JSON-AST)** as the safe fallback frontend behind the host API if we need
   static validation later. **Prototype B** only if neither surface authors well.
5. **Rule mode (§12.4)** is a later, additive execution mode — not part of the MVP.

> Open items still owned by §10: the `FallingBlock.fallBlock` and server-side ScriptedBrush
> spikes gate which *opcodes* are real, independent of which *frontend* we pick.

### 12.6 LuaJ MVP — runtime, sandbox, and the script catalog

**Thread-per-scene runtime.** Each running scene gets its own daemon thread (not the world
thread, not the shared `Overseer-LLM` executor). The Lua runs top-to-bottom synchronously — the
JVM thread stack *is* the program counter, so there's no resumable interpreter to build. `wait(ms)`
is a sliced `Thread.sleep` on the scene thread (checks the cancel flag + deadline between slices).
Every world-mutating host call hops to `world.execute`; world reads hop-and-await. Cancellation is
a shared `AtomicBoolean` the instruction hook and `wait` both check.

**Sandbox hardening checklist (MVP acceptance criteria).** A LuaJ sandbox is only safe if *all* of
these hold — they are the real cost of Option C:

- [ ] Build `Globals` manually from `BaseLib` + `TableLib` + `StringLib` + `MathLib` + `Bit32Lib`.
      **Never** `JsePlatform.standardGlobals()` (it pulls in `luajava` = arbitrary Java reflection
      = RCE), and prefer `BaseLib` over `JseBaseLib` (no filesystem finder for `loadfile`).
- [ ] Nil out code-loading / fs / process entries: `load`, `loadfile`, `dofile`, `loadstring`,
      `require`, `package`, `os`, `io`, `print`, `collectgarbage`.
- [ ] Install a **debug count hook** (`debug.sethook(hook, "", N)`) that aborts on instruction
      budget, wall-clock deadline, or cancel — then nil out the `debug` table so scripts can't
      clear their own hook. This is what kills `while true do end`; a watchdog thread alone can't
      interrupt a pure-CPU Lua loop.
- [ ] Hard caps: `max_ms` (wall clock) and `max_instructions`. (Memory has no native cap; the
      instruction hook is the backstop against runaway table growth.)
- [ ] Compile (`Globals.load(src, name)`) inside a try/catch on `LuaError` → that's the **syntax
      gate**; report the error back to chat, never execute a non-compiling script.

**Script catalog (the "own folder" feature).** Scripts are **JSON-wrapped**, not raw `.lua`. The
envelope is the catalog metadata the LLM needs for recall (list/search by `description`) *without*
parsing or running Lua — same rationale as `builder-commands.json`. The `lua` body is stored as an
**array of lines** so it stays readable in the JSON (no `\n`-escaping). Folder:
`<save>/mods/synthoverseer/scripts/<name>.json`.

```json
{
  "name": "stone_rain",
  "description": "Rain N random stones from above the cursor, then carve down to solid.",
  "version": 1,
  "params": [ { "name": "count", "type": "int", "default": 20 } ],
  "lua": [
    "for i = 1, count do",
    "  place_falling(rand('Rock_Stone','Rubble_Stone'), {0,32,0}, 'break')",
    "  wait(500)",
    "end",
    "say('done')"
  ]
}
```

Declared `params` are bound as Lua globals (default value, overridable at invoke time) and form the
script's "signature" the LLM sees. The catalog read path (`list` / `run <name>`) ships first; the
`save_scene` write path (Overseer authors a script → persist envelope) reuses the same format so
create-and-reuse is one folder, one schema.

**In-game surface (dev):** `/os-script eval <lua…>` (instant inline test, no file),
`/os-script run <name> [k=v…]`, `/os-script list`, `/os-script reload`. These are the no-LLM
proving ground; the `run_scene`/`save_scene` LLM tools wrap the identical engine + catalog.

---

*This doc should be updated when `run_scene` lands or when `builder-commands.json` version
bumps. Cross-link from `overseer-sprint-board.md` when Scene DSL becomes an active story.*
