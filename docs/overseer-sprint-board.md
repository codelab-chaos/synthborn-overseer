# SynthOverseer Sprint Board

This file is the living backlog, progress board, and completed-story log for SynthOverseer. It is driven by `capabilites.md`, which is the superset capability inventory.

Update this file in place as capabilities are added, changed, started, blocked, completed, or intentionally dropped. Closed stories stay here with notes so project memory remains attached to the work.

Read `design.md` before working on a story. It is authoritative for architecture, threading, config shape, and what is intentionally deferred to v1+. Sprint stories must align with that scope.

Use `overseer-discoveries.md` only for reusable Hytale SDK/modding lessons: SDK gotchas, auth/persistence surprises, server lifecycle findings, plugin-loading behavior, port/transport pitfalls. Do not use it for product notes, command vocabulary, or routine feature progress.

**Independence rule:** SynthOverseer does NOT depend on SynthUnits in v0. No synth-aware stories until v1+. Cross-plugin integration is explicitly out of current scope.

## Status Legend

- `Open` — not started
- `In Progress` — implementation started
- `Blocked` — waiting on API research, design choice, or dependency
- `Parked` — intentionally paused because a prerequisite discovery/design pass must happen first
- `Closed` — shipped or intentionally dropped

## Current Focus

**Active sprint: the Interactive-Core Tool-Impact pass** (priority 0, heading into release). This is a deliberate sidequest to maximize the *impact* of the Overseer's tools and the *desired outcome* of each player interaction before we resume the Creator build-out. Thesis: a small, sharp set of player-interactive primitives — ones the model reliably reaches for and that visibly respond in-world — beats a broad toolbox the model uses unevenly.

Posture: `tools.default-enabled=false` with a curated `interactive-core` profile, hardening one primitive at a time through **hands-on player review** (see `overseer-tool-review.md`) — review the tool/instructions/context, play it in-world, back it with metrics and cached world data, and document what works and what doesn't before moving on. Automated runtime tests are shelved until we have a fresh-seed reset harness. The player-interactive core, in queue order:

1. **Vision — `query_surroundings`** (active). Cached/stitched wide-area sonar → Story **M5.2**. Today: intra-call stitching works; no cross-call cache yet.
2. **Pointing — gaze/raycast referent** (next). Ambient `look_target` deixis via `PlayerInfoProvider` + `GazeRaycast`; this primitive already works — harden the "this/that/there" resolution, don't rebuild.
3. **Highlighting — `highlight_volume` trio** (later) → Story **M5.1** "point at what you mean." Fold the three bespoke box renderers (highlight particles, tag hologram, preview cylinders) onto one per-player `WorldMarker` primitive.
4. **Selecting — persistent player-driven selection** (later, NEW capability). Capture-at-gaze keybind + `SelectionStore` + context/tool exposure so the player can pick a target the Overseer remembers across turns → feeds Story **M6.4b** `save_area_as_prefab`. (Revives the orphaned `previewGhostAtGaze` keybind template.)
5. **Thinking / tool-use feedback** (later). Human `Tool.label()` verbs narrated live in the UI status bubble + a non-spammy busy indicator (`BusyParticleIndicator` is currently hard-disabled) → relates to Story **3.6** streaming.

The review method, the living findings log, and the current tool inventory live in [`overseer-tool-review.md`](overseer-tool-review.md). Enabling stories already on this board are now pulled under this pass: **M5.1** (highlighting), **M5.2** (sonar stitching/cache), **M6.4b** (selection→prefab), **3.6** (streaming feedback).

**Milestone 4 (Overseer The Creator) remains the north star** and its architectural commitments still hold — LLM authors a typed `BuildingSpec` (never coordinates); native `.prefab.json` storage; LLM-interpreted style; patch-based iteration; the same pattern at village scope (see `overseer-the-creator.md`). M4 is *parked beneath this pass*: a Creator that stands on a reliable interactive core lands better than one racing ahead of it. We resume M4's vertical slice (Phase 1–4 of `overseer-the-creator.md`) once the interactive core is release-solid.

The read-side foundation this pass builds on is already live: context layer, tool registry, sonar/lidar/prospect scans, console-command access, log read, and the write-side `place_blocks` primitive. The Overseer can read the world and dispatch commands fluently — this pass makes the *interactive* surface reliable and legible.

Build/deploy uses **`overseer-test/mods/`**. Server runs on **port 5550** (game) and **25577** (SynthRCON).

### Currently deferred

Open items from earlier milestones we are *intentionally not blocking M4 on*. They stay in the board; they're not in the active sprint:

- **1.4 Startup Health Check** — cosmetic, defer.
- **1.6 README config surface** — docs polish, defer.
- **2.4 WorldStateProvider** (time + biome + weather) — useful, not blocking the Creator loop.
- **2.5 JourneyLogProvider** — would help conversation memory, but M4's spec-iteration loop has its own per-player current_spec state that covers the immediate use case.
- **2.X.1 / 2.X.2 HyUI drawer-tab + Ability2 keybind** — UX polish for `/os` invocation; the existing `/os` and `/os ui` are enough to validate the Creator loop.
- **Spike 3.10 Item icons in chat** — pure presentation polish, no Creator dependency.
- **Spike 3.13 (informally raised) RCON sender masquerade** — would let headless RCON drive Creator tools, but the in-game `/os` loop is the primary path to validate first.
- **Cross-mod Basecamp shared config library** — parked as the next epic because it touches Overseer, Kyn, and Terrascape. Design note: [`basecamp-shared-config-epic.md`](basecamp-shared-config-epic.md).

We'll re-open these after M4's first vertical slice (Phase 1–4 of `overseer-the-creator.md`) lands.

## Work Queue

| Lane | Story | Status | Notes |
|---|---|---:|---|
| Done | 0.1 Plugin Skeleton | Closed | Manifest, build, jar, gradlew deploy → overseer-test. Live-verified plugin enables on boot. |
| Done | 0.2 OverseerConfig | Closed | System property → env → file → default chain. 9 JUnit tests. |
| Done | 0.3 LlmClient + StubLlmClient | Closed | Interface, request/response/message records (compact-ctor validated), stub fallback wired in `setup()`. 7 JUnit tests. |
| Done | 0.4 Threading Scaffold | Closed | Folded into 1.1. |
| Done | 0.5 JSON config file alongside jar | Closed | `<save>/mods/synthoverseer/overseer-config.json` (opt-in). `dev-server.json` introduced for cross-tool config. |
| Done | 1.1 OpenAiClient + Executor | Closed | Java built-in `HttpClient`, no-deps JSON parser, real-vs-stub auto-select, daemon executor. 8 unit + 1 integration test. Live OpenRouter round-trip verified. |
| Done | 1.2 PromptBuilder + Baseline Context | Partial | Static system prompt inline in `OsCommand`. Reopen as Story 2.1 with proper interface when adding a second provider. |
| Done | 1.3 `/os <prompt>` Command | Closed | World-thread capture → executor → world.execute reply. Live in-game with deepseek/deepseek-v4-flash. |
| Open | 1.4 Startup Health Check | Open | Log `Overseer health check OK/FAILED` at `start()`. Not gating anything; cosmetic confirmation. |
| Done | 1.5 `/os status` | Closed | Subcommand. Shows mode/base-url/model/api-key-set/timeout/context-overrides. Live-verified. |
| Open | 1.6 README config surface | Open | `mods/SynthOverseer/README.md` walkthrough for LM Studio / OpenRouter setup. |
| Open | T Node smoke script | Open | `tools/overseer/smoke-test.js` for fast CLI iteration without gradle. |
| **Spike** | **2.0 Hytale UI Capabilities Spike** | **Open** | Research what HyUI, `com.hypixel.hytale.gui.builders`, nameplates, custom HUD, modal dialogs, item/block icons, and HyCitizens'-style UIs can do. Output: write-up in `overseer-discoveries.md` + a recommendation: stay chat-only, augment with UI, or rebuild `/os` as a UI prompt. May redirect 2.1–2.8. |
| Done | 2.1 ContextProvider Interface + Registry | Closed | `context/ContextProvider`, `ContextRegistry`, `ContextSegment`, `PromptTemplate`, `PromptBuilder` shipped. `OsCommand` and `OverseerPromptPage` both route prompts through `PromptBuilder`. Toggle via `overseer.context.<name>.enabled`. New providers = drop a class + a JSON template under `resources/synthoverseer/prompts/`. |
| Partial | 2.2 PlayerInfoProvider (with field filter) | In Progress | Provider emits identity, world, position, feet/standing block, yaw/pitch, forward vector, stereo gaze rays, and inventory via JSON template at `resources/synthoverseer/prompts/player-info.json`. **Open follow-ups**: field-filter via `overseer.context.player-info.fields=identity,location,inventory,gaze`; richer local surroundings summary. |
| Done | 2.3 HytaleLoreProvider (player-primer ambient context) | Closed | Always-on context provider that injects a condensed Hytale primer (`resources/synthoverseer/lore/hytale-primer.md`, ~5K chars / ~700 tokens) into every prompt. Teaches the LLM player vocabulary (Tool_Hatchet_Crude vs Weapon_Axe), the crude→copper→iron chain, the widening-circle progression staircase, and the Translation Rule. Source compressed from `this-is-hytale.md`. Hot-editable: edit the .md, redeploy, primer is in next call. Boot log shows `context-providers=[hytale-lore,player-info]`. |
| Next | 2.4 WorldStateProvider (time + biome + weather) | Open | Always-on context provider, ~80 tokens. Emits `[world-state] time=18:42 (evening), biome=Forest, weather=clear`. Requires verifying SDK access paths: `WorldTimeResource` (in `com.hypixel.hytale.server.core.modules.time`), BiomeAsset lookup by player position, Weather module read. Small but high-impact — every "what should I do?" answer can be time/weather-aware. |
| Next | 2.5 JourneyLogProvider (rolling exchange summary) | Open | Per-player rolling buffer of last 3–5 `(user, assistant)` exchange pairs, summarized to ~150 tokens by a tiny summarizer call (or naive truncation in v0). Gives the Overseer continuity without full conversation memory. Distinct from Story 3.1 (full conversation memory): this one is summary-only, capped tokens, no persistence across sessions. |
| Now | 2.X UI prompt page (`/os ui`) | In Progress | `OverseerPromptPage` (InteractiveCustomUIPage). Chat-bubble layout (You right, Overseer left, System banner), live LLM via shared `PromptBuilder`. Wired to context registry as of 2.1. **Drawer-mode shipped**: docked-right (Width: 560, full height), `0verseer` header, left-aligned close hint, padded input, persisted per-player history reload, and inline assistant tool metadata. Open polish: append new rows without full rebuild, true hover tooltip/icons. |
| Next | 2.X.1 Interactive HUD drawer-tab via HyUI / raw protocol | Open | **Earlier conclusion ("not possible") was wrong** — see `customui-learnings.md` retraction. Hytale's underlying UI protocol DOES carry events from HUD elements; only the documented Java `CustomUIHud` wrapper is display-only. The [HyUI library](https://hyui.gitbook.io/docs) exposes the raw capability via `HudBuilder.hudForPlayer(p).fromHtml(...).addEventListener("tab", CustomUIEventBindingType.Activating, ctx -> ...).show(store)`. Story: persistent `OverseerHud` showing a small clickable "O" drawer-tab anchored mid-right; click opens `OverseerPromptPage`. Decision sub-task: depend on HyUI as a jar, or write our own raw-protocol wrapper (HyUI's `UICommandBuilder` "escape hatch" implies the protocol path is small enough). |
| Done | 2.X.2 Keybind via `SyncInteractionChains` | Closed | Live-verified: hotbar key `9` toggles the existing `/os ui` drawer. Implementation hijacks `SwapFrom targetSlot=8` via `PlayerPacketFilter`, cancels/resyncs the predicted slot switch, then opens/closes `OverseerPromptPage`. `Ability2` did not fire from the tested client controls; see `customui-learnings.md` 2026-06-02. |
| Spike | 2.X.3 HyUI dependency vs in-house raw-protocol wrapper | Open | Two-hour spike before 2.X.1. Compare: pulling HyUI as a gradle dependency (small surface, fast, license check needed) vs writing the ~50-line `UICommandBuilder` wrapper ourselves (no external dep, but we own the protocol-version pinning risk). Output: 1-page recommendation in `design.md`. Probably HyUI wins for v0; we can extract our own later if it constrains us. |
| Done | 2.Y LLM pipeline decoupling + documentation | Closed | Shipped `llm/PromptPipeline` (single-call `send(systemPrompt, userPrompt, ref?, store, world, completion)` API with world-thread completion guarantee + per-call sequence-id logging). Both `OsCommand` and `OverseerPromptPage` reduced to ~5-line call sites — no inline `executor.submit` / `world.execute` left in them. Package-level Javadoc at `llm/package-info.java` maps extension points (streaming, tool calls, memory, rate limiting → pipeline only). Sequence diagram added to `design.md` under "PromptPipeline (Story 2.Y)". Tests pass, live-verified. |
| Done | 2.6 ToolRegistry + Tool-Call Schema | Closed | Shipped `tools/Tool`, `tools/ToolCall`, `tools/ToolCallContext`, `tools/ToolRegistry`. `ChatMessage`/`ChatRequest`/`ChatResponse` extended with tool-calls + tool-result + `tools[]` field (backward-compat constructors preserved). `OpenAiClient` encodes `tools[]` + `tool_choice:auto` and decodes `choices[0].message.tool_calls[]`. `PromptPipeline` runs a bounded (MAX=5) tool-call loop: dispatches each call via registry, appends results, re-sends. Default-deny via `overseer.tool.<name>.enabled` (config or system prop) — disabled tools omitted from the wire entirely. 6 new tests in `ToolRegistryTest` pin the allowlist contract. Tool registry currently empty (`List.of()`) — 2.7 lookup-npc is the first registered tool. |
| Next | 2.7 Tool: `lookup-npc` (NPC knowledge base) | Open | **First tool added to the registry.** Read-only. Input: NPC/mob id or fuzzy name (`"skeleton"`, `"cow"`, `"squirrel"`, `"mosshorn"`). Returns: max HP, behavior class/role, attitude (passive/neutral/hostile), default spawn zones/biomes, spawn frequency tier, drops summary, size class. Lets the player ask "tell me about chickens", "where do skeletons spawn?", "how much HP does a mosshorn have?" and get accurate, asset-grounded answers — no hallucinated stats. **Data source**: prefer querying the live server NPC asset store (the `[NPC\|P]` module loads 973 NPC configs at boot — same source the spawner uses) so answers are always in sync with the running version. Fallback: pre-process `_Assets/Server/NPC/` at build time into a compact JSON shipped in the jar. Spawn frequency joins against `_Assets/Server/Spawning/` `WorldNPCSpawn`/`BeaconNPCSpawn` configs (96 + 84 respectively, per boot log). Pure read, no side effects → great proving-ground for the tool-call schema before any write tools. |
| Next | 2.8 Tool: `query-surroundings` | Open | Read-only tool. Returns nearby entities, block under foot / in front, time of day, weather. (Replaces a hypothetical world-time provider — dynamic data goes through tools, not into every prompt.) |
| Next | 2.9 Tool: `place-block` | Open | First write tool. `(x, y, z, blockId)` → places block; OP-gated, validates known blockId + range. |
| Next | 2.10 Tool: `lookup-recipe` | Open | Read-only catalog tool. Input: item id or fuzzy name (`"iron pickaxe"`, `"Tool_Pickaxe_Iron"`). Returns: required ingredients (with counts), required bench/station, prerequisite tier, full crafting path back to gatherable basics. Data source: `docs/recipes/recipes.json` (55K lines, indexed in-memory at boot). Enables player questions like "how do I craft X?" without LLM fabricating ingredients. |
| Next | 2.11 Tool: `lookup-item` | Open | Read-only. Input: item id or fuzzy name. Returns: category, where it's used in recipes (back-references), source (drop / craft / gather / loot), tier. Powers "what's Ingredient_Fibre used for?" Data source: `_Assets/Server/Item/` + recipe index from 2.10. |
| Next | 2.12 Tool: `lookup-block` | Open | Read-only. Input: block id or fuzzy name (`"copper ore"`). Returns: which biomes/zones contain it, drops when broken, required tool tier. Powers "where do I find copper?" Data source: `_Assets/Server/BlockType/` + biome blockset references. |
| Next | 2.13 Tool: `lookup-biome` | Open | Read-only. Input: biome id or zone name. Returns: NPC spawns, notable blocks, climate, music zone (the `_Assets/Common/Music/Zone*/` ids — fun grounding for the LLM). Data source: `_Assets/Server/Biome/` (70 entries per boot log). |
| Next | 2.14 Tool: `find-spawn-locations` | Open | Read-only. Input: NPC id or fuzzy name. Returns: list of WorldNPCSpawn + BeaconNPCSpawn entries that reference this NPC, with biome/zone names attached. Powers "where do skeletons spawn?" Joins `_Assets/Server/Spawning/` (96 + 84 entries) against the NPC catalog from 2.7. |
| Next | 2.15 Tool: `progression-coach` | Open | **Surprise pick.** Read-only. Reads player state from PlayerInfoProvider + (future) InventoryProvider, runs against the staircase in `this-is-hytale.md`. Returns ONE concrete next-step action: "Craft Tool_Pickaxe_Crude — you have 2× Rubble_Stone + 2× Ingredient_Fibre + 2× Ingredient_Stick in your inventory." Powers "what should I do next?" with grounded advice instead of generic "explore!" Depends on 2.10 (recipe index). |
| Later | 2.16 LoreBitProvider (probabilistic flavor) | Open | **Surprise pick.** Probabilistic context provider — 1-in-5 calls attach a flavorful lore snippet drawn from `_Assets/Common/Items/`, `_Assets/Common/Music/Zone*/`, named cosmetics, etc. Examples: "Orbis Knight (high-tier Zone 1 enemy with a signature shield) appears in the Forest temple." Gives the Overseer character beyond mechanics. Default disabled — `overseer.context.lore-bit.enabled=true` to opt in. |
| Later | 2.17 ModdingKbProvider (gated) | Open | **Surprise pick.** Loads `docs/llm-hytale-modding-kb.md` (418 lines) as an extra context segment when `overseer.context.modding-kb.enabled=true`. Lets the Overseer answer modder questions (asset paths, plugin APIs, component lookups) — useful when you're testing things, off in normal player mode. |
| Now | 2.18 Test endpoint with live player UUID | Open | Small HTTP server in SynthOverseer on a separate port (e.g. 25578). `POST /overseer/test/prompt` with `{prompt, playerUuid}` → looks up the live `Ref<EntityStore>` via `world.getEntityRef(uuid)`, runs the FULL pipeline (PromptBuilder → executor → LLM → tool loop) with that real player ref, synchronously waits via CompletableFuture, returns `{response, contextProvidersFired[], toolCalls[], elapsedMs}`. If UUID not connected: 409. This is the **no-skew** path for verifier player-context tests — same PromptPipeline, same context segments, real player state, just driven by HTTP instead of chat. Replaces the would-be MockPlayerInfoProvider hack (rejected — would skew). Unblocks `requires_player: true` cases in `tools/overseer/verify-cases.json`. |
| Done | 3.1 Conversation Memory | Closed | Per-player short history keyed by UUID, persisted under `<save>/mods/synthoverseer/conversations/<uuid>.tsv`, injected into future LLM turns and restored into `/os ui`. |
| Later | 3.2 Per-Player Memory File | Open | `<save>/mods/synthoverseer/memories/<uuid>.json`. LLM guided to write/read across sessions. (`capabilites.md` line 25) |
| Later | 3.3 Ambient Watchers | Open | Tick-driven, no `PlayerRef`. |
| Later | 3.4 Privacy: `overseer.transport.allow-remote=false` | Open | Hard-fail any non-localhost `base-url`. Cheap; add before any real deployment. |
| Later | 3.5 Per-player Rate Limiting | Open | Token budget per player per hour. |
| Later | 3.6 Streaming Responses | Open | LLM tokens as chat-message edits. |

## Capability Board

One table owns both capability status and story traceability. Add rows when `capabilites.md` grows.

| Capability | Status | Owning Stories | Done When |
|---|---:|---|---|
| OpenAI interface configurable | Closed | 0.2, 0.5 | System property + env var + `overseer-config.json` + `dev-server.json` all resolved per documented precedence. |
| Startup health-check connection logged | Open | 1.4 | Boot log shows `Overseer health check OK (model=…)` or `Overseer health check FAILED: …`. |
| `/os status` shows LLM system status in chat | Closed | 1.5 | A player runs `/os status` and sees current mode/url/model/etc. Live-verified. |
| `/os {prompt}` → LLM → inline chat reply | Closed | 1.3 | A player types `/os <text>` and gets an LLM reply in chat. Live-verified against OpenRouter. |
| LLM has player + world context in prompts | Open | 2.1, 2.2 | A player asks "where am I?" or "what's in my inventory?" and gets a correct answer without the LLM having to ask. |
| LLM can call tools mid-response | Open | 2.6–2.8 | A player asks "what monsters are around?" and the LLM calls `query-surroundings`, then answers. |
| LLM can place blocks (gated) | Open | 2.8 | `/os place a torch in front of me` → an OP player gets a confirmation prompt → torch appears. |
| LLM writes memories per player | Open | 3.2 | A player tells the LLM something today; tomorrow it remembers across server restart. |

---

## Milestone 0: Plugin Foundation — **Closed**

Goal: compiling/deployable scaffold loading cleanly into the test save.

- **0.1 Plugin Skeleton** — Closed. Manifest + `build.gradle.kts` + `SynthOverseerPlugin` setup/start/shutdown. Boot log: `Enabled plugin com.codelabchaos:SynthOverseer`.
- **0.2 OverseerConfig** — Closed. Immutable record (`baseUrl`/`apiKey`/`model`/`timeoutMs`/`contextOverrides`) with sys-prop → env → default precedence. 9 tests.
- **0.3 LlmClient + StubLlmClient** — Closed. Interface, validated record DTOs, stub for keyless dev. 7 tests.
- **0.4 Threading Scaffold** — Folded into 1.1.
- **0.5 JSON config file** — Closed. `<save>/mods/synthoverseer/overseer-config.json` (opt-in). Per-save `dev-server.json` for cross-tool config. **Known limitation:** numeric `timeout-ms` in JSON unread (string-only); use quoted string or env var.

<!-- legacy removed -->

---

## Milestone 1: v0 /os In-Game — **Closed (1.4, 1.6 open)**

Goal: `/os <prompt>` returns LLM reply in chat against real endpoint or stub.

- **1.1 OpenAiClient + Executor** — Closed. JDK `HttpClient`, no-deps JSON, real-vs-stub auto-select, daemon `Overseer-LLM` executor. 8 unit + 1 integration test. Live OpenRouter verified.
- **1.2 PromptBuilder v0** — Partial. Static system prompt inline in `OsCommand`. Reopened as Story 2.1.
- **1.3 `/os <prompt>`** — Closed. `OsCommand extends AbstractWorldCommand`, world-thread→executor→world.execute reply path. Live-verified.
- **1.4 Startup Health Check** — **Open**. Cosmetic; not blocking M4.
- **1.5 `/os status`** — Closed. Short-circuits LLM call, shows mode/url/model/key/timeout/overrides.
- **1.6 README Config Surface** — **Open**. Docs polish.

<!-- legacy removed -->

---

## Milestone 2: Context-Aware /os — **Mostly Closed**

Goal: player-aware default context + tool-call dynamic data. Detailed status in the Work Queue table at top; one-liners below.

- **2.0 Hytale UI Capabilities Spike** — Open. Outcome shipped via 2.X drawer. See `overseer-discoveries.md` + `customui-learnings.md`.
- **2.1 ContextProvider Interface + Registry** — Closed. `ContextProvider`/`ContextRegistry`/`ContextSegment`/`PromptTemplate`/`PromptBuilder`. Templates at `resources/synthoverseer/prompts/`.
- **2.2 PlayerInfoProvider** — Partial. Identity/world/position, feet/standing block, yaw/pitch, stereo gaze rays, and inventory expansion (hotbar/armor/utility/tools/storage/backpack) shipped via JSON template. **Open follow-ups:** field-filter and richer local surroundings summary.
- **2.3 HytaleLoreProvider** — Closed. Always-on Hytale primer (~5K chars), `resources/synthoverseer/lore/hytale-primer.md`.
- **2.4 WorldStateProvider** — Deferred while M4 ships.
- **2.5 JourneyLogProvider** — Deferred.
- **2.6 ToolRegistry + Tool-Call Schema** — Closed. `PromptPipeline` runs bounded MAX=5 tool-call loop. Default-deny via `overseer.tool.<name>.enabled`. 6 tests.
- **2.7 `query_surroundings` → sonar** — Closed (resolved via Spike 3.11). BFS air-flood scanner; see `SurroundingsTool.scanOnWorldThread` + `SonarResults`.
- **2.8 `place-block` → `place_blocks`** — Closed. Shape-based primitive, OP-gated, distance-clamped.
- **2.X `/os ui` drawer** — In Progress. `OverseerPromptPage`, docked-right drawer, click-outside dismiss.
- **2.X.1 / 2.X.2 HyUI drawer-tab + Ability2 keybind** — Open. **Earlier "not possible" was wrong** — `PacketWatcher` on packet id 290 works.
- **2.X.3 HyUI dep vs in-house wrapper** — Open spike. Likely HyUI for v0.
- **2.Y LLM pipeline decoupling + docs** — Closed. Single-call `PromptPipeline.send(...)` API.
- **2.10–2.15 Lookup tools** — Open backlog; partially superseded by B-1 crafting + B-2 locate tools (see Builtins Unlocked below).
- **2.16 LoreBitProvider** — Open. Probabilistic flavor (1-in-5 calls).
- **2.17 ModdingKbProvider** — Open. Gated `docs/llm-hytale-modding-kb.md` segment.
- **2.18 HTTP test endpoint** — Open. Port 25578, no-skew player-context verification path.

<!-- legacy removed -->

---

## Milestone 3: GM-Tier Features + Spikes — **Closed (spikes resolved)**

- **3.1 Conversation Memory** — Closed. Per-player prompt/reply ring persisted under `<save>/mods/synthoverseer/conversations/<uuid>.tsv`, injected into future LLM turns, and restored into `/os ui`.
- **3.2 Per-Player Memory File** — Closed via memory subsystem (`remember`/`recall`/`list_memories`/`update_memory`/`forget` tools, MD with YAML frontmatter under `<save>/mods/synthoverseer/memories/<uuid>/`).

### Spikes (all resolved or carved into M4 stories)

- **Spike 3.9: Prefab Capabilities** — Resolved. `PrefabStore.get()` + `BlockSelection.place(...)` confirmed. 2,455+ shipped prefabs. No SDK permission checks → ours. `PrefabPasteEvent` / `PrefabPlaceEntityEvent` available. **Realized via Story 4.4 `PrefabHelper` + 4.6/4.8.**
- **Spike 3.10: Item Icons / Tooltips in Chat** — Resolved (negative). Chat console client-hardcoded; `Message` API text-only + style modifiers. **Viable workaround:** render icons in `/os ui` bubbles via `ItemGridSlot`. Filed as UI polish backlog.
- **Spike 3.11: Sonar Surroundings** — Resolved (merged into Story 2.7). BFS flood-fill through air; notable categories carry full id. Live in `SurroundingsTool.scanOnWorldThread`. Facing-blindness mitigated by `scan_terrain` (M5.1).
- **Spike 3.12: Decouple Surroundings Scanner** — Backlog. Refactor to pure `SurroundingsScanner(World, Origin, ScanOptions)`. Defer until non-player caller appears.

<!-- legacy removed -->

---

## Milestone 4: Overseer The Creator (Priority 0)

**Vision document**: `overseer-the-creator.md`. Every story below traces to a phase in that doc.

**Goal**: end-to-end loop where the player asks for a building in a style, the Overseer designs it as a structured spec, materializes it as real blocks, accepts conversational feedback to iterate, and (in later epics) saves it to a catalog and composes villages.

**Vertical-slice acceptance** (Epics A–B done): a player in overseer-test can say `/os build me a small Tudor shed here`, the LLM emits a BuildingSpec the player can preview in chat, says "make it taller and add a window", and the Overseer applies the patch and rebuilds. No villages yet, no save yet — just the loop.

### Epic A: Building Layer Foundations

The minimum to get the design-and-place loop working at all. Schema first, compiler second, tools third — that order matters because schema churn while tools exist is expensive.

#### Story 4.1: BuildingSpec v1 JSON Schema

Status: Closed (2026-05-28).

Author the canonical JSON Schema for the LLM's intent format at `mods/SynthOverseer/specs/building-spec.v1.json`. Required-fields strict; enums for shapes, openings, axes; integer bounds for footprint and height; `style: {label, description, vibe_tags}` block for the LLM's interpretation.

Acceptance:

- The schema file validates a hand-authored sample spec.
- The schema file rejects (with clear error path) a sample with: missing `walls.primary`, footprint > hard cap, unknown opening type, non-string `style.label`.
- Schema is loaded into the tool layer so OpenAI tool-call args use it directly — the LLM cannot emit invalid structure.

Implementation notes:

- Keep v1 small: rectangular footprint, flat or single-pitch roof, ≤ 2 doors, ≤ 4 windows. Resist scope creep — variants come in later versions.
- Capture the schema version (`"$id": "...v1"`) so future iterations can migrate cleanly.
- The `style` block is free-text in `label` / `description` (LLM interpretation), enum-bounded in `vibe_tags` (we curate ~30 tags initially).

Delivered:

- Schema at `src/main/resources/synthoverseer/specs/building-spec.v1.json` (210 lines). v1 contract: rectangular footprint (2–7), height 2–6, `style.vibe_tags` enum-bounded to 27 curated tags, openings capped at ≤ 2 doors / ≤ 4 windows via `contains/maxContains`, gabled-roof `pitch_blocks` required via conditional `allOf`.
- `BuildingSpecSchemaTest` (5 tests): valid Tudor sample passes; broken samples fail at the expected JSON Pointer (`/walls`, `/footprint/length`, `/openings/0/type`, `/style/label`).
- Test-only `com.networknt:json-schema-validator:1.5.4` dependency. Production code does **not** validate at runtime in v1 — the LLM provider enforces the schema as a tool-call parameter constraint (Story 4.5 will pass the schema to OpenAI's `tools[]` array). If we ever need request-boundary defence-in-depth, promote the validator to `implementation`.
- Sample fixture `valid-tudor-shed.json` scrubbed to use real Hytale block ids (`Wood_Softwood_Planks`, `Furniture_Crude_Door`, `Cloth_Roof_Hide_Flat`, etc.) so Story 4.5 can reuse it as the propose_building golden sample.
- `overseer-the-creator.md` carries a one-line footnote near the first BuildingSpec example noting the doc's JSON ids are illustrative and the live source of truth is `block_roles.json` + `BlockType.fromString` at materialise time.

#### Story 4.2: Block Role Catalog (Hand-Seeded)

Status: Closed (2026-05-28). Live LLM-driven smoke test (BuildingSpec round-trip) deferred to Story 4.5 when `propose_building` lands.

Hand-write `<save>/mods/synthoverseer/block_roles.json` with ~5-10 blocks per structural role: `wall_blocks`, `floor_blocks`, `roof_blocks`, `door_blocks`, `window_blocks`, `decorative_blocks`. Seed values from blocks we've already validated work in `place_blocks`.

Acceptance:

- File is shipped with the plugin (or written on first boot if absent).
- New tool `list_block_roles({role?})` returns the relevant bucket; default-deny in tool registry like every other tool.
- LLM, given a "wall block for a Tudor shed" prompt, picks something plausible from the wall_blocks bucket and avoids picking from other buckets.

Implementation notes:

- This is intentionally a hand list, not a harvest from `BlockType.getAssetMap()`. The harvester is Story 4.10 (Epic C); for the v1 loop, 20-30 hand-chosen blocks is enough to test interesting things.
- Per-role lists, lowercase role keys, strings only. No metadata in v1.

Delivered:

- Seed file at `src/main/resources/synthoverseer/block_roles.json` — 51 block ids across 6 structural roles. Every id was sampled from the packaged prefab tool data at `src/main/resources/synthoverseer/tool-data/prefabs/prefabs-index.json` `top_blocks`, so each is verified to appear in at least one Hytale-shipped prefab (i.e. `BlockType.fromString` accepts it). No more pseudo-ids like `Wood_Plank_Oak`.
- `BlockRoleCatalog` loader: classpath-resource read, pins known roles first in declared order so prompt ordering is deterministic across re-deploys; metadata keys (`_note`, `version`) are filtered from the role surface. Loading failures degrade to an empty catalog with a WARN log — never crash plugin setup.
- `ListBlockRolesTool` (`name="list_block_roles"`): optional `role?` arg, case-insensitive. No args → full dump with per-role purpose hints baked into the tool (kept out of the JSON file so phrasing tweaks don't churn the seed data). Unknown role → structured `{"error":"unknown role","available":[…]}`.
- Wired into `SynthOverseerPlugin.setup()`. Boot log now reports `[block-roles] loaded v1 catalog with 6 roles, 51 block ids` and `list_block_roles+` in the tool roster.
- Tests: 7 in `BlockRoleCatalogTest` (load shape, per-role minimum count, staple-id presence, unknown-role safety, order stability, empty-catalog safety, metadata-key isolation) + 5 in `ListBlockRolesToolTest` (no-args dump, single-role narrow, purpose-hint surface, unknown-role error, case-insensitive matching). All green.
- Story 4.10 (auto-harvest from `BlockType.getAssetMap()` with operator overrides) keeps the file shape and loader API stable, so the swap is transparent to `propose_building` later.

#### Story 4.3: SpecCompiler — BuildingSpec → Block List

Status: Closed (2026-05-28).

Implement `SpecCompiler.toBlocks(BuildingSpec, originX, originY, originZ) → List<BlockPlacement>` that converts a validated spec into the exact block list to place. Pure code, no LLM in the loop.

Acceptance:

- A 5×4×4 BuildingSpec with `Wood_Plank_Oak` walls, `Rock_Stone` floor, flat `Wood_Plank_Oak` roof, one south door, one east window compiles to ~90 distinct block placements with no overlaps and no floating blocks.
- Compile output is deterministic — same spec + origin = same list every time.
- Sanity-check pass: every placement's block id resolves via `BlockType.fromString`; out-of-bounds blocks (y > 255) are clamped or rejected.
- 5+ unit tests covering: rectangle vs square footprint, single door, multiple openings, max-size, min-size.

Implementation notes:

- v1 supports rectangular footprint, flat OR single-pitch roof, openings on the 4 cardinal walls.
- Walls always 1 thick; floor 1 layer; roof 1 layer (flat) or 1-pitch-block per row (gabled). Multi-thick walls come later.
- The renderer produces a `List<BlockPlacement>` not direct `place_blocks` calls; this lets us batch placements, run sanity checks, and add undo support before any block hits the world.

Delivered:

- `BlockPlacement` record (`x, y, z, blockId`) — the output unit, intentionally decoupled from Hytale's `BlockSelection` so the compiler stays a pure function tested without the SDK on the classpath.
- `BuildingSpec` POJO record (mirrors the v1 JSON schema), with nested records (`Style`, `Footprint`, `Walls`, `Roof`, `Opening`) and three enums (`Shape`, `OpeningType`, `Wall`). Compact constructors enforce non-null fields as defence in depth so a deserialiser bug or a hand-built test spec can't slip an invalid shape past the compiler.
- `SpecCompiler.compile(spec, originX, originY, originZ) → List<BlockPlacement>` — deterministic, validates geometry (footprint 2..7, height 2..6, gabled pitch fits width, openings fit walls, doors fit vertically as 2-tall, roof peak ≤ y=255, ≤ 200 total cells). Block-id existence is **not** checked here — that's the materialize layer's job (Story 4.6) calling `BlockType.fromString` so unit tests don't need the Hytale runtime.
- Coordinate convention pinned: origin is SW corner of the floor; floor at `y=originY`, walls at `y=originY+1..originY+height`, roof above. Doors cut 2 cells (bottom = door block, top = air); windows replace 1 wall cell with the window block. Gabled ridge runs along +X, narrowing by 2 per row in Z.
- `SpecCompilerTest` (11 tests): rectangular and square footprints with exact placement counts (5×4×4 flat = 96 cells, 3×3×2 = 34), door cuts 2 cells with bottom-=-door / top-=-air verified, multi-opening coexistence, gabled-row-narrowing widths checked per layer, min-size 2×2×2 = 16, determinism across repeat calls, structured `IllegalArgumentException` paths for oversized footprint, opening outside wall, door too tall for wall, world-height overflow. All green.
- Not wired into a tool yet — Story 4.5 (`propose_building`) will deserialise JSON into `BuildingSpec`; Story 4.6 (`materialize_building`) will pipe the compiler output through `place_blocks` / `BlockSelection` with `BlockType.fromString` validation.

#### Story 4.4: Prefab Persistence via PrefabStore (Read + Write)

Status: Closed (2026-05-28). Live save → `/prefab paste` round-trip smoke deferred to Story 4.6 / 4.8 verification.

Wrap `PrefabStore.saveServerPrefab(name, BlockSelection, overwrite)` and `PrefabStore.getServerPrefab(name)` behind small helpers. The helpers translate between our `List<BlockPlacement>` and Hytale's `BlockSelection`, and handle the rotation/anchor math.

Acceptance:

- `PrefabHelper.save(name, blocks, origin)` writes a `.prefab.json` under `<save>/Prefabs/synthoverseer/` that `/prefab list` shows and `/prefab paste <name>` places correctly.
- `PrefabHelper.load(name)` returns a `BlockSelection` we can hand to `BlockSelection.place(...)` for re-instantiation.
- Smoke test: `materialize a 3×3×3 cube → save as test_cube → /prefab paste test_cube 5 blocks east → confirm identical block layout`.

Implementation notes:

- No new file format; we lean entirely on Hytale's. The catalog sidecar comes in Story 4.8 (Epic C).
- Read API needed by Story 4.6's `materialize_building` for the "place existing prefab" path; write API needed by Story 4.7's save path.

Delivered:

- `PrefabHelper` (stateless final class) with three SDK touchpoints:
  - `toBlockSelection(placements, anchorX, anchorY, anchorZ) → BuildResult` — builds a fresh `BlockSelection`, resolves each `BlockPlacement.blockId()` via `BlockType.getBlockIdOrUnknown` (the same path `place_blocks` uses), calls `addBlockAtWorldPos` per cell, sets the selection's anchor at the build origin so a later `place(...)` translates correctly. Misses get deduped into `BuildResult.unknownIds()` so the caller can hand the LLM a structured error.
  - `save(name, placements, anchorX, anchorY, anchorZ, overwrite) → SaveResult` — wraps `PrefabStore.get().saveServerPrefab(name, selection, overwrite)`. Refuses to save if zero blocks resolved (would write an empty prefab). Catches SDK throws and returns them as `error` text rather than propagating.
  - `load(name) → BlockSelection` (nullable) — wraps `PrefabStore.get().getServerPrefab(name)`; null on miss or throw so the caller's structured error stays uniform.
- `normaliseName(raw)` — strips leading slashes, trailing slashes, optional `.prefab.json` suffix, and whitespace. Canonical form is what lands at `<save>/Prefabs/<name>.prefab.json`.
- `BuildResult` + `SaveResult` records — structured envelopes the materialize / save tools (4.6 / 4.8) wrap into LLM-visible JSON.
- Tests: 8 in `PrefabHelperTest` covering `normaliseName` across leading slash, trailing slash, suffix, whitespace, canonical form, and combined-sloppy input; `save` rejecting blank / slashes-only names with structured envelopes; `load` short-circuiting blank names without touching the SDK. SDK-coupled paths (`new BlockSelection`, `PrefabStore.get`) are intentionally not mocked — the cost of bytecode-level shim would outweigh the coverage; they are live-verified through 4.6 / 4.8 when those land.
- Stays inside the world-thread contract (helper does no thread hopping — caller's job, same constraint as `BlockSelection.place` and `chunk.setBlock`).

#### Story 4.5: `propose_building` Tool — Spec Only, No Placement

Status: Closed (2026-05-28). Live LLM-driven smoke (`/os propose a small Tudor shed`) deferred to in-game verification — the deterministic surface (schema-load, validation, store) is pinned by unit tests.

`propose_building({intent, style_request, max_footprint, max_height})` returns a validated `BuildingSpec` (against the v1 schema) without placing any blocks. The LLM authors the spec; we validate; we return it for the player (and the LLM in conversation) to read.

Acceptance:

- LLM in overseer-test can take `/os propose a small Tudor shed for me` and produce a coherent BuildingSpec returned in chat.
- Invalid LLM output (unknown block, invalid opening, footprint exceeded) returns a structured error the LLM can recover from.
- A per-player `current_spec` stays in conversation memory (or `/os ui` page state) so subsequent revise / materialize calls reference it.

Implementation notes:

- Tool registered with default-deny; operator opts in.
- The intent + style_request are LLM-facing free-text; max_footprint and max_height are integer caps to prevent runaway designs.
- Use OpenAI's `response_format: {type: "json_schema", json_schema: ...}` if the LM Studio model supports it; otherwise lean on tool_choice schema enforcement.

Delivered:

- **Parameter-shape decision deviating from the sprint board's framing**: the tool's parameter schema IS the full BuildingSpec v1 JSON schema (loaded from `synthoverseer/specs/building-spec.v1.json` at construction). The OUTER LLM emits a valid spec directly via OpenAI's `tool_choice` schema enforcement — single round-trip, no sub-LLM call. The originally-implied `{intent, style_request, max_footprint, max_height}` parameter shape would have required either a second model round-trip (heavy) or a "tool-as-intent-registry" two-call dance (complex). The simpler design matches the sprint board's own note "lean on tool_choice schema enforcement." Style/intent guidance moved to the tool description so the LLM still gets it.
- `BuildingSpec` POJO record (Story 4.3 dep, mirrors schema with nested records + compact-constructor null guards).
- `BuildingSpecJson` converter: `Map<String, Object> → BuildingSpec` with JSON-Pointer-style error paths (`/openings/0/wall: unknown enum 'up', expected north|south|east|west`); also `BuildingSpec → toJson` so the tool can echo the canonical wire form for the player to review.
- `CurrentSpecStore`: per-player in-memory store keyed by UUID. 30-min TTL since last touch (`put` AND `get` refresh it so an active conversation keeps state alive). Coarse-synchronized for thread safety. Constructor takes an optional `Clock` for deterministic TTL tests.
- `ProposeBuildingTool`: world-thread hops to resolve the player UUID; deserialises via `BuildingSpecJson.fromMap`; pre-flights through `SpecCompiler.compile(spec, 0, 64, 0)` to surface geometric issues before storing; on success stores in `CurrentSpecStore` and returns a structured summary `{ok, summary, name, style_label, footprint, height, block_count, openings, expires_at_ms, spec}`. On failure returns `{ok: false, error: "<JSON-Pointer path>: <message>"}` — the LLM can read the path and retry.
- Wired into `SynthOverseerPlugin.setup()` alongside `currentSpecStore`. Boot log shows `propose_building+` in the tool roster.
- Tests: 21 new tests across `BuildingSpecJsonTest` (8: round-trip, missing required, type-mismatch, unknown enums, optional defaults, missing accent), `CurrentSpecStoreTest` (9: put/get, isolation, TTL expiry, touch-on-read refresh, clear, expiry timestamp, overwrite — uses a hand-cranked `MutableClock` for deterministic time travel), `ProposeBuildingToolTest` (4: stable name, description-contains-key-concepts, real-schema-loaded-not-stub, null-player error envelope). Live in-game smoke (the `/os propose` flow that exercises the world-thread hop + actual LLM authoring) deferred — it depends on the player having time to load up overseer-test and is the natural verification beat for Story 4.6 too.

#### Story 4.6: `materialize_building` Tool — Render the Current Spec

Status: Closed (2026-05-28). Live `/os propose ... → /os build it` flow ready for in-game verification.

`materialize_building({spec?, origin?, rotation?})` runs the SpecCompiler, validates output, and places blocks. Defaults: spec = current per-player spec, origin = player's position, rotation = facing the player. Always-overwrite (matches existing `place_blocks`).

Acceptance:

- `/os propose a Tudor shed` followed by `/os build it here` results in actual blocks in the world matching the spec.
- Hard cap: 7×7×6, 200 blocks total. Spec validation rejects over-cap proposals before placement.
- Audit log every materialise call: player UUID, spec id, origin, block count.
- Undo handle stored for at least 5 minutes so the player can say "undo that."

Implementation notes:

- Reuses `place_blocks`'s safety constraints (offset clamping, hard caps) but runs as a batched compile-then-place rather than the shape-based one-call placement.
- Undo: capture the prior block state for every cell about to be written before writing; store keyed by spec id + player.

Delivered:

- `MaterializeBuildingTool` (`name=materialize_building`): reads the calling player's active `BuildingSpec` from `CurrentSpecStore` (errors if none — 30-min TTL since last propose/revise has expired or `propose_building` was never called); picks an origin (explicit `origin_x/y/z` args if all three supplied, otherwise player's current floor-rounded position); compiles via `SpecCompiler.compile` (which enforces the v1 caps — no duplication here); converts via `PrefabHelper.toBlockSelection`; places via `BlockSelection.place(sender, world, origin, null)` so writes register on Hytale's native `BuilderTools` undo stack; appends to `PlacementJournal` with a synthetic `<unsaved:<name>>` prefab id so `list_placements` / `undo_last_placement` see it alongside catalog placements.
- **Origin default = player position**, not LLM-authored. Sidesteps the facing-blindness from Spike 3.11 (the LLM couldn't read player yaw and was placing buildings off-centre). The player's transform is the source of truth; the LLM doesn't have to compute it. Explicit args still allow override.
- **Rotation deliberately not exposed in v1**. `BlockSelection.rotate(Axis.Y, degrees)` is one line away but rotating a spec with cardinal-named openings (north/south/east/west) means the LLM's "south door" semantics drift — that's a UX problem worth a clean answer before shipping. Player can re-propose for a different facing.
- **Undo via Hytale's native /undo**, no per-cell snapshot in v1. The journal entry is snapshot-free; `undo_last_placement` (which wraps `/undo`) reverts via the BuilderTools stack. Selective `remove_placement` for buildings deferred — average building is < 200 cells and per-cell snapshot capture is straightforward to add later if we need it.
- Audit log: `[materialize_building] by=<player> spec=<name> origin=(x,y,z) blocks=N elapsed=Nms`.
- Wired into `SynthOverseerPlugin.setup()` alongside `currentSpecStore` + `placementJournal`. Boot log shows `materialize_building+` in the tool roster.
- Tests: 4 in `MaterializeBuildingToolTest` covering stable name, description steers LLM to `propose_building` and mentions origin default + undoability, schema advertises optional `origin_x/y/z` with empty `required[]`, null-player error envelope. Happy-path (compile → BlockSelection.place → journal) is SDK-coupled and verified live in-game.
- Total M4 tests now: 104 across 11 test classes (0 failures, 1 opt-in integration ignored). Epic A vertical slice (Phases 1–2 of the Creator vision) is feature-complete pending in-game smoke.

### Epic B: Iteration & Save

Once the loop works at the spec-only and materialize level, conversational refinement is what makes the Overseer feel creative.

#### Story 4.7: `revise_spec` Tool — Patch Operations

Status: Closed (2026-05-28). Live conversation-driven smoke (`/os make it taller and add a south window`) ready for in-game verification.

`revise_spec({patches: [{op, path?, value?, ...}]})` applies a list of patch operations to the current per-player spec, re-validates, and returns the updated spec for review.

Acceptance:

- Operations supported in v1: `set` (path → value), `add_opening` (wall, type, offset), `remove_opening` (wall, offset), `swap_block_role` (role, new_id).
- A revise that produces an invalid spec returns a structured error without mutating the current spec.
- `/os make it taller and add a south window` triggers a `revise_spec` call with two patches; the spec is updated; player can `/os build it` again.

Implementation notes:

- Patches are deterministic and idempotent within a single call.
- Conversation memory: track `current_spec` per player UUID with a TTL (say, 30 minutes since last revision).

Delivered:

- `SpecPatcher` (stateless final class) implementing all four v1 ops:
  - **`set`** with an allowlist of 11 paths (`/height`, `/footprint/length`, `/footprint/width`, `/walls/primary`, `/walls/accent`, `/floor`, `/roof/shape`, `/roof/block`, `/roof/pitch_blocks`, `/style/label`, `/style/description`). Unsupported paths fail with a clear listing of valid options so the LLM can pick one and retry without a guess.
  - **`add_opening`** with the same field shape as the schema's opening object (defaults `size=1`, `y_from_floor=0` when omitted).
  - **`remove_opening`** by `(wall, offset)` match — drops the first match, fails descriptively when there's no match.
  - **`swap_block_role`** as a convenience alias for `set` on the four block-role slots (`walls.primary`, `walls.accent`, `floor`, `roof.block`). Matches the LLM's likely phrasing ("swap stone for wood") better than its `set`-on-path equivalent.
- All failures carry a `/patches/<index>` prefix in the error so the tool surfaces "the third patch failed because..." rather than "something failed."
- `ReviseSpecTool` (`name=revise_spec`): reads patches up front (fails fast on shape errors before any world-thread hop); resolves player UUID via world hop; looks up the active spec (no-spec gets `preserved:false` since there's nothing to preserve; everything else gets `preserved:true` so the LLM knows the previous spec is still live); applies via `SpecPatcher`; pre-flights the result through `SpecCompiler.compile` so a height bump that breaks a window's vertical fit surfaces here, not at materialise; commits via `CurrentSpecStore.put` which also refreshes the 30-min TTL.
- Diff-aware summary text — e.g. `"Revised 'tudor_garden_shed': height 3→4; added 1 opening. 42 blocks."` Tells the player + LLM what actually changed without dumping the whole spec.
- Wired into `SynthOverseerPlugin.setup()` alongside `propose_building` and `materialize_building`. Boot log shows `revise_spec+`.
- Tests: 14 in `SpecPatcherTest` (per-op coverage, patch-order semantics, unknown-op listing valid ops, unsupported-set-path listing valid paths, bad-value-type rejection, empty-list no-op, immutability of caller input) + 5 in `ReviseSpecToolTest` (stable name, description names every op + advertises atomic-on-failure, schema requires patches with maxItems cap, null-player envelope with `preserved:false`, every error envelope carries `preserved`). All green. Project total: 123 unit tests across 13 creator + non-creator test classes.

#### Story 4.8: `save_prefab` Tool + Catalog Sidecar Persistence

Status: Closed (2026-05-28). Live `/os save this as <name>` + recall flow ready for in-game verification.

`save_prefab({name, tags?, comments?, rating?})` writes the current materialized prefab to `<save>/Prefabs/synthoverseer/<name>.prefab.json` (via Story 4.4's helper) AND appends a catalog entry to `<save>/mods/synthoverseer/prefab_catalog.json` carrying the original BuildingSpec, style block, footprint, blocks_used, tags, rating, and pointer to the .prefab.json.

Acceptance:

- `/os save this as starter_shack` after a materialise persists both files.
- `list_prefabs` tool returns catalog entries (id, style.label, footprint, rating).
- `rate_prefab({id, rating, comment})` mutates the catalog entry in place.
- The original spec stored inline in the catalog lets future variants derive from intent without re-extracting from blocks.

Implementation notes:

- Catalog file = single JSON object with `{version: 1, prefabs: [...]}` array. Append-only; rating/comments mutate in place; ids are unique.
- Style label/description are LLM-authored at materialize time and carried through; not re-derived.

Delivered:

- `SavedPrefabCatalog` (record-based) at `<save>/mods/synthoverseer/prefab_catalog.json`. Atomic temp-write-then-rename persistence on every mutation (`put`, `update`). Corrupt-file recovery: if load can't parse the JSON, the file is renamed aside to `prefab_catalog.json.corrupt-<epoch>` and an empty catalog starts, so a botched save never blocks plugin startup. The `Entry` record carries the full Style block, footprint, blocks_used, tags, rating, comments, saved_at/by, prefab_path, source, AND the inlined `BuildingSpec` — Story 4.9's catalog-primed generation can re-derive variants from intent without re-extracting from blocks.
- **Three tools, one catalog**:
  - `save_prefab` (`name`, `tags?`, `rating?`, `comment?`) — reads the calling player's active spec from `CurrentSpecStore`; resolves the player UUID + username via world-thread hop; compiles via `SpecCompiler`; calls `PrefabHelper.save` to write the Hytale-native `.prefab.json` under `synthoverseer/<name>`; appends a sidecar entry with the inlined original spec. Refuses if no active spec or if the name fails the `^[a-z][a-z0-9_/-]{1,63}$` pattern.
  - `list_saved_prefabs` (`style_substring?`, `tag?`, `min_rating?`, `limit?`) — AND-combined filters, newest-first sort by `saved_at`, default limit 25 / max 100. Distinct from `search_prefabs` (which covers the 7,800 bundled Hytale prefabs).
  - `rate_prefab` (`id`, `rating?`, `comment?`) — latest rating wins (no averaging in v0); comments accumulate with the caller's username + ISO timestamp. At least one of rating/comment is required.
- Tool naming: `list_saved_prefabs` rather than the sprint board's original `list_prefabs` — the latter would collide with the LLM's expectation around `search_prefabs` (bundled). Explicit "saved" prefix removes the ambiguity.
- All three wired into `SynthOverseerPlugin.setup()` after `materialize_building`. Boot log shows `save_prefab+, list_saved_prefabs+, rate_prefab+`.
- Tests: 26 new tests across `SavedPrefabCatalogTest` (7: missing file, put-reload round-trip preserving the inlined spec, update mutator + persistence, update on unknown id, put with duplicate id overwrites, corrupt file moved aside, rendered JSON on disk parses cleanly via `@TempDir`), `SavePrefabToolTest` (6 surface checks), `ListSavedPrefabsToolTest` (8: no-args newest-first ordering, style substring case-insensitive matches label OR description, tag exact match, min_rating filter, compound filters, limit cap, empty-catalog envelope), `RatePrefabToolTest` (5 surface + envelope checks). All green. Project total: **149 unit tests, 0 failures, 1 opt-in integration ignored**.

### Epic C: Catalog & Memory

Once we have a few prefabs, the Overseer's "memory" through the catalog is what makes Phase 5 (catalog-primed generation) interesting.

#### Story 4.9: Catalog-Primed Generation (Read-side of Memory)

Status: Closed (2026-05-28). Live "riff on saved Tudor" smoke ready for in-game verification once a few prefabs are saved.

When the LLM gets a `propose_building` request, a pre-step searches the catalog for entries matching the style request (by `style.label`, by `style.description` substring, by `vibe_tags`, by rating ≥ N). Top matches are injected into the prompt as "here's what's worked before for this style."

Acceptance:

- `/os build me another Tudor shed` after a prior save proposes something visibly riffing on the saved Tudor (similar palette, footprint, opening pattern).
- Catalog entries with rating ≤ 2 are filtered out so known-bad designs don't influence new generations.
- Per-style match cap (e.g. top 3) to keep prompt tokens bounded.

Delivered:

- `SavedPrefabContextProvider` — implements the existing `ContextProvider` interface. Always-on injection rather than the vision doc's "pre-step before propose_building." Reasoning: one round-trip instead of two, works across `revise_spec` and conversational follow-ups too (not just initial proposal), and the token cost is small (≤ `MAX_ENTRIES` × ~50 chars).
- Ranking rule: rating ≥ `MIN_RATING=3` filter, sort by rating descending, ties broken by newer `saved_at`, cap at `MAX_ENTRIES=5`. Empty catalog or all-low-rated entries produce no segment (absence is the signal).
- Rendered segment shape:
  ```
  [saved-prefabs] Top-rated buildings you have authored — riff on these when proposing variants...
    - tudor_garden_shed | Tudor Garden Shed | 4×3 | rated 5 | rustic
    - late_victorian_townhouse_v1 | Late Victorian | 5×5 | rated 5 | historical
  ```
  Each line is one entry; LLM reads which prior design to riff on without needing a tool call.
- Wired into `SynthOverseerPlugin.setup()` as the third context provider (after `hytale-lore`, `player-info`). `SavedPrefabCatalog` instantiation moved earlier in `setup()` so the provider can read it. Boot log shows `context-providers=[hytale-lore,player-info,saved-prefabs]`.
- Configurable: `overseer.context.saved-prefabs.enabled=false` opts out. Operators who want lookup-on-demand (LLM calls `list_saved_prefabs` explicitly) can disable the ambient injection.
- Tests: 9 in `SavedPrefabContextProviderTest` covering empty-catalog no-segment, MIN_RATING filter, all-low-rated catalog no-segment, rating-dominates-recency, tie-break-uses-newer-saved-at, MAX_ENTRIES cap, rendered-segment-contains-id+label+footprint+rating, segment-name-matches-config-key, provider-ignores-player-ref. All green. Project total: **158 unit tests, 0 failures, 1 opt-in integration ignored**.
- Deferred: the vision doc's full style-conditional matching (substring against `style.description` + `vibe_tags` weighting) — for v1 we surface the highest-rated entries unconditionally. Style filtering moves into the LLM's job (it sees the labels and picks which to riff on). Add a `style_hint` param + filter to the context provider if v1 turns out too noisy in practice.

#### Story 4.10: Block Role Catalog Auto-Harvest

Status: Closed (2026-05-28). Live in-game harvest verified once the plugin starts against a running server.

Walk `BlockType.getAssetMap()` at plugin setup, classify each block by structural role (heuristic: name prefix + tags), and write the harvested catalog. Operator can override per-role with hand entries.

Acceptance:

- Plugin boot logs `[block-roles] harvested N wall blocks, M roof blocks, …` from the live registry.
- Hand-curated overrides at `<save>/mods/synthoverseer/block_roles_overrides.json` are merged on top.
- LLM gets the expanded palette in `list_block_roles` and starts producing visibly more varied designs.

Delivered:

- `BlockRoleHarvester` — pure classifier over a `Collection<String>` of block ids. Six ordered regex rules (doors → windows → roofs → decorative → walls → floor) plus an exclude pattern list (state-variant pseudo-ids with leading `*`, `_State_Definitions_`, debug/build/editor blocks, `Empty` sentinel, stairs, stalactites). Walls + floor cross-classify on shared materials (Rock + Wood planks land in both). Per-bucket cap of `BUCKET_CAP=60` keeps `list_block_roles` output focused. Deterministic — same input ids produce identical output bucket lists (sort + dedupe).
- `BlockRoleOverrides` — loads `<save>/mods/synthoverseer/block_roles_overrides.json` with optional `add` and `remove` sections per role. Missing or malformed file degrades to `EMPTY` with a WARN log (operator can recover). Custom role buckets are allowed — operators can add e.g. `fence_blocks` and the LLM will see it via `list_block_roles`.
- `BlockRoleCatalog.harvest(blockIds, overrides)` — new factory implementing the documented merge order: harvest → strip removes → append adds (deduped) → cap. Stable iteration order via `KNOWN_ROLES` first.
- `SynthOverseerPlugin.buildBlockRoleCatalog()` — try-harvest, fall-back-to-bundled-hand-seeded on SDK failure. Boot log shows `[block-roles] harvested catalog: <N> roles, <M> block ids (overrides applied/none)`.
- Tests: **23 new tests** across `BlockRoleHarvesterTest` (11: each bucket gets a representative real id from the prefab index, excluded id classes never land in any bucket, walls/floor cross-classification on Rock+planks, per-bucket cap honoured with 110 fake walls, deterministic two-run equality, empty input safety), `BlockRoleOverridesTest` (5: missing file → `EMPTY`, malformed → `EMPTY`, well-formed add+remove parsing, missing section treated as empty, blank/non-string ids filtered on load), `BlockRoleCatalogHarvestTest` (7: no-overrides pure-harvest, remove strips, add injects, add-then-remove order doc-pinned, duplicates dedupe, custom-role-bucket allowed, empty-registry empty-but-valid catalog). All green. Project total: **181 unit tests, 0 failures, 1 opt-in integration ignored**.

#### Story 4.11: Built-In Prefab Ingestion (One-Time Script)

Status: Closed (2026-05-28) — **deferred as written, replaced by an ambient nudge**. The core value 4.11 chased turned out to be already delivered by adjacent work plus a tiny prompt change.

`tools/overseer/ingest-builtin-prefabs.js` walks `_Assets/Server/Prefabs/`, for each `.prefab.json` derives bounding box / dominant materials / category path, has the Overseer LLM author a `style: {label, description, vibe_tags}` interpretation in batch mode, and writes a catalog entry tagged `source: "hytale_builtin"`.

Acceptance:

- Script run once produces a catalog with ~hundreds-to-thousands of read-only entries (we may filter to building-like categories rather than every cave formation).
- Existing `list_prefabs` tool surfaces both user-saved and built-in entries; built-ins are marked `source: "hytale_builtin"` so the LLM can distinguish them.
- Phase 5 generation gets to riff on real Hytale aesthetic from session zero.

Implementation notes:

- Filter to subdirectories that resemble buildings (skip cave formations, geysers) for the first pass. We can re-ingest other categories later if useful.
- Style interpretation is LLM-authored; we accept some noise. Rating defaults to 3.

Why deferred:

- The bundled Hytale catalog of 7,825 prefabs is **already searchable and placeable** via Story 4.8's adjacent tools — `PrefabCatalog` (the in-memory index from `tool-data/prefabs/prefabs-index.json`) plus `search_prefabs`, `prefab_details`, and `place_prefab`. The LLM can already filter by category, name substring, contains_block, footprint caps, and instantiate any of them.
- What 4.11 specifically would have added on top: (a) ambient awareness of the bundle in every prompt without a tool call, and (b) baked LLM-authored style interpretations so the bundled entries appear alongside user saves in `SavedPrefabContextProvider`.
- (a) is the load-bearing value; (b) is enrichment. We get (a) for ~50 tokens/turn by augmenting `SavedPrefabContextProvider` with a one-paragraph nudge about the bundle pool — done in this same session, see Story 4.9 delivered notes for the updated render. (b) would have cost ~7,825 LLM calls ($8–80 in OpenRouter + hours of script work) and the LLM can re-derive style interpretation from each prefab's path + top_blocks on demand via `prefab_details`.

Reframe for future work:

- Worth picking up later as a **preconfigured palette / theme category library**: a small curated `<save>/mods/synthoverseer/theme_palettes.json` that maps named themes (e.g. `rustic_grasslands_village`, `desert_caravan`, `dark_temple_dungeon`) to (a) a category-path scope (`Monuments/Incidental/Grasslands/Houses/...`), (b) a wall/roof/door palette suggestion, and (c) a one-line aesthetic description.
- The LLM picks a theme; the village planner (Epic D) draws prefabs from the themed category and the BuildingSpec compiler defaults to the themed palette. No LLM calls during ingest — it's a hand-curated lookup table the operator can extend.
- Smaller scope, no per-prefab style baking, leans on the existing `search_prefabs` for prefab-level lookup. Carve as a new story under Epic C or whenever village themes need concrete starting points.

Ambient-nudge change shipped:

- `SavedPrefabContextProvider.render` now always emits the bundled-catalog nudge ("Bundled Hytale catalog (~7,800 prefabs across Monuments/Incidental, Trees, Cave, Dungeon, Plants, Rock_Formations, Mineshaft) is searchable via `search_prefabs` + `place_prefab`...") even when the saved catalog is empty. Test contract updated: two prior tests that asserted "empty catalog → no segment" flipped to "empty catalog → bundled nudge only, no saved-list section." 9 tests still pass.

---

## Milestone 5: Spatial Awareness (carved out from Epic D)

Foundation for Epic D's village layer, but useful on its own — players ask the Overseer "where should I build my house?" / "what's to the north?" / "is there water nearby?" all the time, and `query_surroundings`'s 7-15 block sonar is too local to answer. M5 ships a wider-scope scanner the LLM can use for terrain reasoning.

### Prefab Placement Task Sequence (backlog, 2026-06-02)

The placement loop should be a repeatable process the LLM learns, not a lucky one-shot call to `place_prefab`.

Target sequence:

1. **Choose prefab**: use `search_prefabs` for candidates, then `prefab_details` for footprint, anchor, category, and block composition. Prefer real catalog ids over guessed paths.
2. **Scan suggested location**: run `prefab_placement_sonar` around the player's requested spot, using the selected prefab's footprint plus margin. This is a footprint-aware surface scan, not the broader sector scan from `scan_terrain`.
3. **Fit placement**: study the surface profile and prefab details; choose the candidate origin with acceptable ground contact, slope, foundation depth, chunk-loaded coverage, and no collision/obstruction warnings.
4. **Show and confirm**: use `highlight_volume` to mark the exact cube, rectangle, or prefab footprint bbox the Overseer intends to use. For larger placements, prefer a future ghost prefab preview. Ask the player to confirm when the placement is not obviously trivial.
5. **Place prefab**: call `place_prefab` with the chosen offsets / origin and the slope or bury strategy implied by the sonar result.
6. **Inspect result**: run a short post-placement sonar pulse (`query_surroundings`, `lidar_sphere`, or a future `placement_inspection_sonar`) from the player / prefab center to see whether the build looks grounded and unobstructed.
7. **Repair or retry**: if the result is bad, use `remove_placement({id})` when the journal entry is restorable, otherwise `undo_last_placement`, then return to step 3 with a better candidate origin or placement strategy.

LLM primer requirement: once `prefab_placement_sonar` ships, update `creator-primer.md` so the model treats this as the normal prefab workflow. Direct `place_prefab` without a fit scan should be reserved for trivial, tiny, or explicitly user-confirmed placements.

#### Story M5.1: `scan_terrain` Tool — Sectored Spatial Awareness

Status: Closed (2026-05-29). Live `/os what's around me?` and `/os where should I build a house?` smoke ready for in-game verification.

A tool the LLM calls with a centre coordinate + radius and gets back the world binned into 8 compass sectors (N, NE, E, SE, S, SW, W, NW) with per-sector terrain summary, buildable patches, and avoid zones. Sectors map cleanly onto how players describe places ("build to the north", "the cottage near the well") and let the LLM answer location questions without needing to reason about raw voxel coords.

Acceptance:

- Single anchor + radius input (defaults to player position); 8-sector output with per-sector summary, buildable patches, avoid zones.
- LLM in overseer-test can answer "where's a good spot to build my house?" by picking the highest-rated buildable patch.
- Village compiler (Epic D) will use the same tool for plot selection — no separate API.
- Bounded radius (1..48) keeps scan cost under ~200ms at max.

Implementation notes:

- 8-sector compass binning via `atan2` on grid offsets from centre.
- "Buildable" = SOIL or ROCK top block + low Y variance + minimum size. Greedy rectangle-grow within each sector.
- "Avoid zones" = clustered FLUID or STRUCTURE cells (flood-fill, 4-connected).
- Pure feature extractor takes a `BlockNameLookup` so unit tests work with `Map::get` instead of the SDK.

Delivered:

- `TerrainScanner` — world-thread top-down heightmap + top-block-id scan. Starts at Y=180 (above natural terrain), reads down to Y=0, records first non-air per column. Unloaded chunks surface as a sentinel (`UNLOADED`) rather than forcing loads. Cost: ~50ms at radius 24, ~200ms at radius 48 (measured against PlaceBlocksTool's chunk-read pattern).
- `TerrainFeatures` (pure) — extracts: 8-sector binning via `atan2`, material classification (SOIL, ROCK, FLUID, FOLIAGE, SNOW, STRUCTURE, AIR, UNKNOWN — STRUCTURE checked before material prefix so `Wood_Softwood_Planks` doesn't land in FOLIAGE), greedy rectangular patch finder per sector with slope-tolerance + min-size + max-patches-per-sector caps, BFS-clustered avoid zones (water + existing_structure, ≤3 per sector), one-sentence sector summary ("Northeast: open ground, biggest flat 8×6 (flat)"), and a global summary ("Scanned 49×49 (radius 24)... 12 buildable patches across 7 sectors; largest in NE.").
- `ScanTerrainTool` (`name=scan_terrain`) — defaults centre to caller's position; accepts `center_x/center_z` override, `radius` (1..48, default 24), `min_patch_size`, `max_slope`, `max_patches_per_sector`. World-thread hop reads transform, dispatches scanner + feature extractor, renders compact JSON envelope keyed by sector.
- Reuses existing `BlockNameRegistry` for int → name resolution (the same path SonarTool uses).
- Wired into `SynthOverseerPlugin.setup()` after `prospect_blocks`. Boot log shows `scan_terrain+` in the tool roster.
- Tests: 13 in `TerrainFeaturesTest` covering sector binning (cardinal + intercardinal), material classification per category, structure-checked-before-material-prefix ordering, uniform-grass yields patches in all 8 sectors, uniform-water yields no patches but avoid zones, uniform-structure marked `built`, per-sector patch cap honoured, min-patch-size rejects tiny plots in small grid, steep slope blocks large patches, deterministic output across repeat calls, unloaded columns counted + summarised, global summary includes patch count + scan dimensions. All green. Project total: **194 unit tests, 0 failures, 1 opt-in integration ignored**.

LLM-facing use cases unlocked:

- "Where should I build my house?" → scan → pick highest-rated buildable patch, name the sector
- "What's to the north?" → quote N sector summary verbatim
- "Is there water nearby?" → return closest `water` avoid zone with direction
- "Where can I farm?" → filter buildable patches with `material: Soil_Grass`
- "Build me a Tudor shed over there" → scan around player, pick sector matching "over there", grab a flat patch from it (fixes the facing-blindness Spike 3.11 noted)
- Epic D village compiler: feeds `buildable_patches` straight into plot planning

Deferred to follow-ups:

- Biome boundary detection (would need separate BiomeAsset lookup)
- Ore-proximity surfacing inside sectors (reuse `prospect_blocks` logic if needed)
- Existing-structure heuristic refinement (current STRUCTURE classifier is prefix-based; misses non-authored placed blocks)
- Multi-anchor request shape (LLM calls scan_terrain twice if it needs region-scale coverage)

#### Story M5.2: Sonar Stitching — Wide-Area Awareness Without Mega-Scans (backlog, 2026-05-29)

Status: Backlog. Carved out during the M5.1/Epic-D ground-test session when the sonar caps came up.

`query_surroundings` is structurally cheap (BFS bounded by `MAX_OPEN_VOXELS = 10_000`) but a single call's payload is still O(reachable air × ~12 bytes). Bumping the budget is a payload trade, not a CPU one. The right way to widen awareness is **stitching**: have the LLM (or a thin server-side helper) issue N sonar queries at offset centres and merge the results into one coherent envelope.

Motivation:

- Player asks "what's around me?" in open terrain → today's single-scan output is already dominated by the ground disc and pins the budget early. Stitching lets the LLM combine e.g. 5 scans (player + 4 offsets) into a coverage equivalent to one r=50 scan, but with the boundary list paid in proportional chunks.
- Village planning wants r~64 awareness; a single mega-scan would push 50 KB JSON in open scenes. Stitching trades a little orchestration cost for a much friendlier payload curve and natural deduplication at chunk boundaries.
- The mechanism is the same one the LLM uses ad-hoc today when it calls `query_surroundings` twice — we just make it first-class so the result is one merged envelope rather than two parallel ones the LLM has to reconcile in-context.

Acceptance:

- Either: an LLM-facing `query_surroundings_wide` tool that takes a list of centres + per-centre radius (or one centre + a tiling spec) and returns a single merged envelope; OR: a documented LLM pattern (in `creator-primer.md`) showing how to fan out + merge from existing `query_surroundings` calls. Pick based on whether the LLM can reliably stitch on its own or whether merging in-server is cheaper than the round trips.
- Stitched output dedupes boundary cells by absolute world position (a cell observed by two adjacent scans appears once), unions `open_bbox`, accumulates `notable_boundary`, sums `unloaded_chunks` / `open_voxels`, and surfaces a per-centre breakdown so the LLM can tell which scan saw what.
- One shared chunk cache across all queries in a stitched call (today every `query_surroundings` invocation re-resolves chunk lookups). Should not regress single-query latency.
- Cost ceiling per stitched call: bounded by N × `MAX_OPEN_VOXELS` and N × scan timeout — the wrapper enforces a sensible N (≤ 9 for a 3×3 tiling).

Implementation sketch:

- Pure merge utility on top of `SonarResults` — given a list of (centre, result) pairs, produce one merged `SonarResults` keyed by absolute world coords with relative coords back-resolved against the primary centre.
- World-thread hop runs all sub-scans in sequence sharing a single chunk cache and unloaded-set, so cross-chunk reads cost O(1) the second time they land in the same chunk.
- Per-centre offsets default to a fixed-spacing tiling (e.g. ±r along x/z) so the LLM doesn't have to pick coords; advanced callers can pass explicit centres.
- Boundary-cell dedup uses absolute (`cx + dx`, `cy + dy`, `cz + dz`) — already trivially comparable.

Out of scope for this story:

- Compressing the boundary list itself (floor-disc summarisation, RLE planes, etc.). That's a separate optimisation orthogonal to stitching — file separately if/when stitched payloads still feel heavy after this lands.
- Cross-tool stitching with `scan_terrain` (different data shape; if it matters, file separately).

Risks / things to watch:

- LLM may over-call the stitching tool when single-scan would do. Description should bias toward "use plain `query_surroundings` first; stitch only when you genuinely need wide-area awareness."
- 9 sequential scans on the world thread is non-trivial; if profiling shows >1s wall-clock for a 3×3 tiling we may need to chunk scans across multiple ticks or move to an async wrapper.

#### Story M5.3: Runtime Tool Mechanics Test Suite (backlog, 2026-05-29)

Status: Backlog. Carved out after a `/os what's around me?` round-trip returned `boundary=5` from a `radius=16` sonar call — the tool worked, the schema validated, the unit tests passed, but the *actual runtime output* was useless. The current test layer pins contracts (name, description keywords, schema shape) and pure logic (BFS bounds against synthetic grids) but doesn't catch "tool runs in the real world and emits a shape that doesn't actually help the caller."

Scope (in):

- Drive each tool from a slash command that runs INSIDE a real Hytale server session, with the player as a real entity in the live world. No emulation, no synthetic scenes — the whole point is to catch geometry/state issues that fixture data hides.
- Assert on the tool's returned data structure: required fields present, field types correct, field counts in expected ranges for the live geometry around the player ("if standing on terrain at default radius, boundary count > N"; "if calling scan_terrain with default radius, ≥ 1 buildable patch per cardinal sector").
- Pass/fail surfaced to the player chat and the server log, so a single command answers "are my tools healthy in this world right now?"

Scope (out):

- LLM interactions. We're not testing prompt → tool-call → reply correctness; that's a different layer (Story TBD when we have stable enough mechanics to test against). These tests invoke tools directly via the registry, the way `/os-test-village` invokes `materialize_village` today.
- Synthetic / emulated world fixtures. `SonarScalingBenchmark` already covers algorithmic scaling against synthetic grids; this layer is specifically for "does it return useful data in a real world?"
- Performance benchmarking. Latency tracking is a separate concern.

Acceptance:

- New slash command `/os-test-tools [scope]` where `scope` is one of `surroundings`, `terrain`, `prefab`, `creator`, `all`. Default `all`.
- For each registered tool that's safe to invoke in a live world (read-only or trivially reversible), run it with sensible default args (current player as origin where applicable), parse the JSON response, run a shape+sanity check, and report a per-tool pass/fail to chat with a one-line summary plus a server-log line with full detail.
- Sanity checks should be conservative — they catch broken-but-running cases ("returned an empty boundary in clear outdoor terrain", "scan_terrain emitted zero buildable patches in a grassland save") without false-positiving on legit edge cases ("standing on a 1×1 pillar over lava is allowed to return nothing"). Expected ranges informed by what we observe at the dev save; tests document the assumed scene.
- Write-tools (`place_blocks`, `place_prefab`, `materialize_*`, `route_path`) are runnable only when an `--apply` flag is passed; default skips them or runs in a `dry-run` mode that exercises the compile/resolve phases without writing.
- Each tool's check lives next to the tool source (e.g. `SurroundingsToolRuntimeCheck` near `SurroundingsTool`) so the contract and the check evolve together. Central runner discovers them via a small registry — same shape as `Tool` discovery in `SynthOverseerPlugin.setup()`.

Implementation sketch:

- `RuntimeToolCheck` interface: `String toolName()`, `CheckResult run(ToolCallContext ctx, Map<String,Object> args)`. Lives in a new `tools/runtime/` package.
- `OsTestToolsCommand` slash command — same plumbing as `OsTestVillageCommand` (player context → tool registry lookup → invoke). Iterates the check registry, accumulates results, posts a chat summary plus a structured per-tool log.
- Per-tool checks are short — example for `query_surroundings`: invoke with default args, parse JSON, assert `boundary.length >= 50 || hit_radius_cap || unloaded_chunks > 0`. The assertion is "the tool produced something useful for the geometry it was called against" — if the player is genuinely in a sealed 1×1 box, the cap or unloaded surface will explain why; if they're outdoors and the count is still tiny, the test fails.
- Output format mirrors the materialize-village response shape so future automation can RCON-invoke and parse: `{ok, scope, checks:[{tool, ok, summary, detail?}], elapsed_ms}`.

Risks / things to watch:

- Sanity-check thresholds drift as we change defaults (today's threshold "boundary>50 at default radius" becomes wrong if we change DEFAULT_RADIUS later). Mitigation: each check encodes its assumptions inline, and the threshold is reviewed when the underlying constant moves. Treating the check itself as a contract that has to be updated alongside code changes is the whole point of this layer.
- False positives in unusual save geometries. Mitigation: checks should look for "tool reported why it produced little" (radius cap hit, all chunks unloaded, no central feature, etc.) and accept those as not-a-bug. Only a silent low-information output should fail.
- Doesn't catch LLM-interaction problems (the actual sonar incident: LLM picked radius=16 when it should have picked 64). That's an explicit non-goal of this story — the LLM-tool-interaction tests come later, on top of this layer.

Related: [[sprint-board:Story 4.X]] `/os-test-village` is the existing precedent for "call the tool directly from a slash command with hardcoded args to validate mechanics without paying for an LLM round-trip." This story generalises that pattern across the whole tool registry.

2026-06-05 addendum - RCON-safe block placement validation lane:

Goal: start with a very small runtime suite we can run often and grow. The suite should prove real world state, not screenshots and not log-only success. The minimum viable loop is: health -> place known blocks at absolute coordinates -> inspect exact voxels -> cleanup -> inspect again.

Prerequisites:

- **`inspect_blocks` read-only tool**: accepts absolute voxel positions and returns exact block ids/names at those positions. Must work from SynthRCON / console without player context. This is the assertion primitive for runtime tests.
- **RCON-safe absolute `place_blocks` mode**: when complete `x/y/z` is supplied, `place_blocks` should not require an online player or live player transform. Relative `dx/dy/dz` remains player-only. No-player absolute calls either skip per-player journaling or journal under an explicit system/admin owner; do not fork the placement logic.
- **Shared placement transform**: keep one write path. Resolve anchor first (`absolute` vs `player_relative`), then apply the existing shape-relative offsets through a small transform. This prevents duplicated row/column/wall behavior.

Initial grouped smoke script:

- `node tools/smoke/overseer-runtime-smoke.js --save overseer-test`
- Runs through SynthRCON and emits machine-readable pass/fail JSON plus terse console output.
- Uses a reserved test pad / coordinate range in `overseer-test` so cleanup is deterministic.

Initial checks:

- `health`: SynthRCON responds.
- `boot_tools`: `SynthOverseer setup complete` includes expected tools (`query_surroundings`, `place_blocks`, future `inspect_blocks`).
- `query_surroundings_absolute_output`: scan a small known area and assert returned boundary/entity `at` fields are absolute coords, with `offset` present only as secondary context.
- `place_blocks_absolute_single`: place one block at `x/y/z`, inspect that exact voxel.
- `place_blocks_absolute_row`: place a short row from `x/y/z`, inspect every expected voxel.
- `place_blocks_absolute_ignores_offsets`: pass `x/y/z` plus bogus `dx/dy/dz`; assert the absolute anchor wins.
- `cleanup_restore`: restore the original blocks and inspect that they returned to their pre-test ids.

Validation rule: every mutating test must assert by querying world state after the request. Logs can explain failures, but logs are not the pass condition. The smoke result should include the exact requested positions, expected block ids, observed block ids, and cleanup result so failures are actionable.

Non-goals for the first slice:

- LLM prompt correctness. These tests call tools / RCON surfaces directly.
- Native BuilderTools `/set` coverage. `/set` and `block set` still dispatch through `run_builder_command` as a player and use Hytale's undo stack. They are separate from the `place_blocks` runtime-test primitive.
- Visual validation. Particles/highlights can be tested later, but the first lane should be voxel-state assertions.

#### Story M5.3b: `build_fence_line` state-aware fence builder (backlog, 2026-06-05)

The latest remote fence test exposed a tool-boundary problem: Hytale fence blocks do not reliably auto-connect like Minecraft fences. A row of `Wood_Softwood_Fence` block ids is not enough; each cell may need explicit side connection / orientation state. The LLM should not guess per-block fence states.

Backlog a dedicated higher-level tool, tentatively `build_fence_line`, instead of overloading generic `place_blocks`.

Design sketch:

- Inputs: `start:[x,y,z]`, `end:[x,y,z]`, `block`, `follow_ground?` default true, optional `max_length`.
- The LLM chooses only the start/end points and material. The tool determines axis, ground height, per-cell side connections, validation, and undo.
- Only cardinal lines in v1. Diagonal and cornered fences are rejected or handled later by a separate polyline/corner variant.
- Ground-following mode walks x/z from start to end, finds the top buildable ground, and places the fence at `ground_y + 1` for each cell.
- Connection state rules are deterministic once the Hytale state shape is known:
  - X-axis middle cells connect east+west; endpoints connect only inward.
  - Z-axis middle cells connect north+south; endpoints connect only inward.
  - Future corner/T/cross support combines side connections explicitly.
- Journals every changed voxel with pre-state so `undo_last_placement` and `remove_placement` work the same way as other write tools.
- Returns intended orientation/connection data immediately, e.g. `{axis:"z", direction:"north_south", connections:{start:["south"], middle:["north","south"], end:["north"]}}`.
- Once `inspect_blocks` can read block state, also return `verified_connections` / `verified:false` and fail clearly when the readback does not match the intended state.

Prerequisites:

- Discover the exact Hytale block-state keys/values for plain fence blocks (`Wood_*_Fence`).
- Add or extend a readback primitive (`inspect_blocks` / `block_at`) so tool tests can assert id and state, not only id.
- Add a state-aware write path that can set block state directly or call the native command/API and capture success in tool output.

#### Spike M5.3c: `/os-house` procedural cottage command (parked, 2026-06-05)

Status: Parked. See `docs/procbuild/procedural-house-spike.md`.

Outcome: useful engineering spike, not a Creator feature. It proved gaze picking with `PlayerLookTracker`, placement journaling, and per-block rotation plumbing through `BlockPlacement` -> `PrefabHelper` -> `BlockSelection`. Visual quality was poor: raw block-by-block cottages needed too much hand-authored roof/opening/orientation grammar and still looked like stamped boxes.

Decision: keep the rotation support and isolated `tools/procbuild` scratchpad for now; do not promote `/os-house` as a supported player-facing building command. Future house/town work should use curated native prefabs or prefab-derived modules instead of hand-tuning this generator.

#### Story M5.4: `prefab_placement_sonar` Tool — Footprint-Aware Surface Fit Scan (backlog, 2026-06-02)

Status: In Progress. v0 tool implemented and registered: footprint-aware candidate scan, foundation-depth suggestion, conservative collision count, ranked origins, compact JSON output, and exact-origin handoff into `place_prefab`. Still needs dedicated tests around ranking/refusal behavior.

`scan_terrain` answers "where are good buildable patches nearby?" `prefab_placement_sonar` answers "for THIS prefab footprint, near THIS suggested location, which exact origins fit the ground best?"

Tool sketch:

`prefab_placement_sonar({prefab_id, center_x?, center_z?, search_radius?, margin?, candidate_step?, max_candidates?, slope_tolerance?, collision_scan_height?})`

Defaults:

- `center_x/center_z`: calling player's position.
- `search_radius`: 8 blocks. Enough to adjust around "put it here" without wandering away from the user's intent.
- `margin`: 2 blocks around the prefab footprint. Lets the Overseer see approach space, nearby trees/walls, and small adjustments.
- `candidate_step`: 1 or 2 blocks. Start dense; raise if profiling says no.
- `max_candidates`: 8 ranked suggestions in the response.
- `slope_tolerance`: default 1 for flat, allow 3 for "cut into gentle hill" behavior.
- `collision_scan_height`: default to prefab bbox height, capped. Used to detect occupied voxels above the target surface where the prefab would land.

Result shape:

```json
{
  "prefab_id": "Monuments/Incidental/Grasslands/Houses/Plains/...",
  "prefab_footprint": {"min":[-2,0,-3], "size":[7,5,9], "anchor":[0,0,0]},
  "search": {"center":[120,64,-40], "radius":8, "margin":2, "candidate_step":1},
  "candidates": [
    {
      "origin":[124,67,-42],
      "score": 91,
      "decision":"good_fit",
      "ground_y":67,
      "slope_span":1,
      "bury_depth_suggestion":1,
      "slope_strategy_suggestion":"flat",
      "columns_scanned":99,
      "columns_unloaded":0,
      "collision_count":0,
      "surface_top_blocks":{"Soil_Grass":88, "Foliage_Grass":11},
      "warnings":[]
    }
  ],
  "best_origin":[124,67,-42],
  "summary":"Best fit is 4 east, 2 north: flat grass, no collisions, bury_depth=1."
}
```

Acceptance:

- Tool is read-only and default-enabled only if the operator enables it like other world-read tools.
- Resolves `prefab_id` the same way `place_prefab` does: catalog details first for bbox metadata, then `BlockSelection` bounds when catalog metadata is absent.
- Uses straight-down surface rays per column over the prefab footprint plus `margin`, sharing or extracting from `GroundSurveyHelpers` instead of duplicating top-down scan logic.
- Evaluates multiple candidate origins inside `search_radius`, ranks them by flatness, loaded coverage, low collision count, surface material sanity, and closeness to the requested center.
- Detects obvious collision/obstruction risk: non-air cells inside the prefab's would-be occupied volume above the selected ground plane, trees/foliage in footprint, fluids, existing structure blocks, and unloaded chunks.
- Returns enough placement hints for `place_prefab`: origin/offset, `slope_strategy_suggestion`, `bury_depth_suggestion`, terrain profile, and warnings.
- Unit tests cover ranking, slope rejection, collision penalty, unloaded-column penalty, margin handling, and deterministic output from synthetic scan data.
- Runtime test coverage added to M5.3 scope: direct invocation near the player returns at least one candidate or a useful refusal reason.

Implementation notes:

- Start with catalog-backed footprints: `PrefabCatalog.Entry.footprint().min/max/size` and `anchor`. Fallback to `BlockSelection.hasSelectionBounds()` when the prefab exists but is not indexed.
- Reuse `PrefabFoundationDetector.detect(selection, names)` to suggest bury depth, matching `PlacePrefabTool` so the scan and write tool agree.
- Collision scan can start conservative: sample the bbox volume and count non-air cells, with a cap to avoid huge-prefab cost. Later we can refine to ignore blocks the prefab would intentionally replace only when preview/confirmation exists.
- Ranking should be explainable, not opaque: include per-candidate warning strings and score components if the first LLM trials need more grounding.
- Keep write behavior out of this tool. It never places, ghosts, clears, or journals; it only tells the LLM how to call `place_prefab` safely.

Delivered v0 slice:

- `PrefabPlacementSonarTool` registered as `prefab_placement_sonar` alongside `place_prefab`.
- Resolves catalog footprint metadata first, falls back to `BlockSelection` bounds when needed.
- Reuses `GroundSurveyHelpers` for straight-down footprint scans and `PrefabFoundationDetector` for bury-depth suggestions.
- Ranks nearby candidate origins by slope, unloaded columns, conservative bbox collisions, and distance from requested center.
- Added `prefab_placement_sonar` to `overseer-config.example.json`.
- `PlacePrefabTool` now accepts `origin_x`, `origin_y`, and `origin_z` as a complete exact-origin tuple, so `prefab_placement_sonar.best_origin` can be finalized without converting back to player-relative offsets.

LLM process update:

- `creator-primer.md` should teach: `search_prefabs` -> `prefab_details` -> `prefab_placement_sonar` -> `highlight_volume` / ghost preview -> player confirmation -> `place_prefab` -> post-placement scan -> `remove_placement` / retry if bad.
- If the player says "exactly here, don't adjust," the LLM may call `prefab_placement_sonar` with `search_radius=0` and either warn before placing or proceed with the user's explicit instruction.

#### Story M5.5: Placement Confirmation Markers — Point, Rectangle, Volume (backlog, 2026-06-02)

Status: Open / partially implemented. `highlight_volume` already exists and can mark a bbox with pulsing particles. This story tightens it into the standard "Overseer points at what it means" confirmation tool before prefab placement and destructive edits.

Use cases:

- **Point to one cube**: player says "that block?" or Overseer asks "do you mean this cube?" Use `highlight_volume` with `min == max`.
- **Mark a rectangle**: show a footprint on the ground before a prefab lands. Use a one-block-thick bbox at the proposed surface Y.
- **Mark a volume**: show the full bbox of a prefab, previous journal entry, clear/fill target, or copied region.
- **Confirm placement**: after `prefab_placement_sonar` chooses an origin, mark the proposed footprint/bbox and ask "is this the spot?" before `place_prefab` when the placement is large or ambiguous.

Acceptance:

- `creator-primer.md` teaches the LLM to use `highlight_volume` for ambiguous references and pre-placement confirmation.
- Tool description explicitly says a single cube is `min == max`, a ground rectangle is a one-block-thick bbox, and a previous placement can be highlighted by `journal_id`.
- Visual effect is reliable in the live server: test at least one single cube, one flat rectangle, and one prefab journal bbox. Record the particle id and visibility behavior in `overseer-discoveries.md`.
- If current wireframe beams are too subtle or broadcast to the wrong audience, spike alternative particle ids / audience parameters and update `HighlightVolumeTool`.
- Add runtime tool test coverage under M5.3: `highlight_volume` with a 1x1x1 bbox returns ok, appears in `list_highlights`, and `clear_highlight` removes it.

Implementation notes:

- Existing code already supports explicit bbox, `journal_id`, label, color, and duration. The story may be mostly prompt/docs/runtime verification plus particle tuning.
- Keep this non-destructive. It should not place placeholder blocks or modify terrain; that belongs to ghost preview below.
- For prefab confirmation, the bbox can come from `prefab_placement_sonar` result + `PrefabCatalog.Entry.footprint`.

#### Spike M5.6: Ghost Prefab Preview Before Final Placement (backlog, 2026-06-02)

Status: Partial. Bbox-preview v0 is implemented with `highlight_volume`, a per-player `PrefabPreviewStore`, `/os-prefab-preview`, and `/os-prefab-place confirm|cancel`. Full ghost visualization is still open: we need a live-server decision between transparent placeholder blocks, a particle skeleton, or another server-visible shape preview.

Question:

What is the best server-side way to show "this prefab will go here" before final placement?

Candidate approaches:

- **Selection ghost only**: use `highlight_volume` around the prefab bbox and maybe a ground footprint rectangle. Lowest risk, no block writes, but does not show the actual shape.
- **Transparent placeholder blocks**: temporarily fill the prefab's occupied cells or bbox with a transparent block such as `Glass_Clear`, then restore on dismiss. Shows mass/shape, but writes to the world and needs persistence/cleanup.
- **Particle skeleton**: render particles along the prefab bbox, footprint, doorway/front edge, and maybe sparse sampled occupied cells. No block writes, more informative than bbox-only, but may be visually noisy or expensive.
- **Actual prefab then rollback**: place the real prefab, ask for confirmation, then keep it or remove/undo. Easiest mechanically because `place_prefab` works, but risky: the preview is a real write and failures leave real blocks.

Spike acceptance:

- Try the top two visualization candidates in overseer-test with one small prefab and one medium prefab.
- Document which candidate is viable for v0 in `overseer-sprint-board.md` or `overseer-discoveries.md`: visual quality, cleanup risk, multiplayer visibility, chunk unload behavior, and whether it survives server restart safely.
- Decide whether ghost preview belongs as:
  - `place_prefab({..., mode:"ghost"})` plus `manifest_ghost` / `dismiss_ghost`, aligning with M6.2, or
  - a narrower `preview_prefab_placement` / `confirm_prefab_placement` pair just for prefab placement.
- Confirm how player approval is represented in the LLM loop: conversational "yes/place it" should map to `manifest_ghost` or `place_prefab` using a stored preview id, not require the LLM to recompute the origin.

Recommended v0 lean:

- Shipped `highlight_volume` confirmation first.
- Use `prefab_placement_sonar` + bbox/footprint marker for safe placement decisions.
- Promote transparent placeholder or particle-skeleton ghost only after the spike proves cleanup and visual fidelity.

#### Story M5.6b: Better Overseer Particle / Effect Tool (backlog, 2026-06-04)

Status: Backlog. The Overseer needs a reliable, player-visible effect primitive for lightweight feedback: "I am scanning", "I am using tools", "this is the point/line/area I mean", and quick confirmation pulses that do not place blocks or require full ghost mode.

Proposed surface: add a deterministic dev/player command first, then an LLM-facing tool once visibility is proven. The command should let us spawn one-shot and short-loop effects at explicit coordinates, relative to the player, or relative to the player's gaze (`front`, `left`, `right`, `look_target`). It should support named presets such as `dot`, `ellipsis`, `pulse`, `ring`, `line`, `bbox_corners`, and `path_points`, plus color, scale, duration, cadence, and audience scope.

Acceptance:

- `/os-particle-test` or equivalent can show a fixed orange/green/blue ellipsis near the player, a single point at look target, and a small ring/line at explicit coordinates.
- The implementation records which particle ids, color ranges, scales, rotations, and audience-list shapes are actually visible in `overseer-discoveries.md`.
- After runtime proof, expose a constrained `show_effect` tool for the LLM. It must be non-destructive, per-player by default, TTL-bound, capped by count/radius, and default-deny until the presets are known-good.
- Use this tool to replace ad hoc particle calls in `query_surroundings`, `highlight_volume` where appropriate, and any future LLM-busy indicator.

#### Story M5.7: Console Commands For Placement Preview + Runtime Testing (backlog, 2026-06-02)

Status: In Progress / bbox-preview shipped. `/os-mark` shipped as the first slice (cube / rect / volume / placement / clear), backed by the existing `highlight_volume` and `clear_highlight` tools. `/os-prefab-sonar` shipped as the second slice, backed by `prefab_placement_sonar`. `/os-prefab-preview` and `/os-prefab-place confirm|cancel|direct|auto` ship the first preview/finalize loop plus one-shot algorithmic placement using bbox/sonar data. Nudge/adjust and full ghost visualization remain open.

Every new placement-preview ability needs a slash-command path in addition to the LLM tool path. The command path serves two purposes:

- **Concrete runtime tests**: the developer can stand in-world and run a deterministic command to verify highlight particles, prefab fit sonar, ghost preview, confirm/dismiss cleanup, and placement journaling.
- **Player agency**: players can use the same abilities directly when they know exactly what they want, without paying for an LLM round trip.

Command surface sketch:

| Command | Purpose |
|---|---|
| `/os-mark cube <x> <y> <z> [color] [duration]` | Highlight one exact block (`min == max`). |
| `/os-mark rect <x1> <z1> <x2> <z2> [y] [color] [duration]` | Highlight a one-block-thick ground rectangle / footprint. Defaults `y` to player floor Y. |
| `/os-mark volume <min_x> <min_y> <min_z> <max_x> <max_y> <max_z> [color] [duration]` | Highlight an arbitrary bbox. |
| `/os-mark placement <journal_id> [color] [duration]` | Highlight a previous placement bbox from `PlacementJournal`. |
| `/os-mark clear [id|all]` | Clear one or all active highlights for the player. |
| `/os-prefab-sonar <prefab_id> [radius] [margin] [candidate_step] [max_candidates]` | Run `prefab_placement_sonar` at the player's position and print the top candidates. |
| `/os-prefab-preview <prefab_id> [radius] [margin] [candidate_index] [candidate_step] [duration_seconds]` | Run sonar, highlight the selected candidate bbox, and store a pending per-player preview. |
| `/os-prefab-place confirm` | Finalize the active pending preview using its exact origin. |
| `/os-prefab-place cancel` | Dismiss the active pending preview and clear its highlight. |
| `/os-prefab-place auto <prefab_id> [radius] [margin] [candidate_index] [candidate_step] [min_score] [force]` | Run sonar, choose a ranked candidate, and place it at the exact origin when it passes the score/decision gate. |
| `/os-prefab-place <prefab_id> [origin_x origin_y origin_z]` | Place a prefab directly, either at the normal player-relative default or at an explicit exact origin. |
| `/os-prefab-adjust <preview_id> <dx> <dy> <dz>` | Nudge a pending preview and re-render it. |

Naming notes:

- `os-mark` is the direct player-facing marker verb. It can ship before prefab sonar and ghost preview.
- `os-prefab-*` commands are placement workflow helpers. Keep them separate from `/os` so they do not invoke the LLM.
- Existing commands stay as-is: `/os-list` lists real placements; `/osu` undoes the latest real placement.

Acceptance:

- Commands invoke the same underlying tools/stores as the LLM flow (`highlight_volume`, `prefab_placement_sonar`, ghost preview store, `place_prefab`) instead of duplicating world logic.
- Each command requires a real player context and reports concise chat output plus structured server-log detail.
- Read-only commands (`os-mark`, `os-prefab-sonar`) are safe for ordinary players if the underlying tool is enabled; write/finalize commands follow the same permission/default-deny posture as `place_prefab`.
- `/os-mark cube` -> `list_highlights` -> `/os-mark clear` works in a live server without an LLM.
- `/os-prefab-sonar` can be used as the runtime smoke test for M5.4: it prints best candidate origin, slope span, collision count, and warnings.
- `/os-prefab-preview` can be used as the runtime smoke test for M5.6: preview appears, adjust moves it, dismiss cleans up, confirm creates a real `PlacementJournal` entry.
- Command usage is discoverable via `/os commands` or a small `/os-help placement` section once implemented.

Implementation notes:

- Use the existing `AbstractWorldCommand` pattern from `OsuCommand`, `OsListCommand`, and `OsTestVillageCommand`.
- `OsMarkCommand` is registered as `/os-mark` and calls `HighlightVolumeTool` / `ClearHighlightTool` directly, honoring the same config enabled checks. Syntax shipped: `cube`, `rect`, `volume`, `placement`, `clear`.
- `OsPrefabSonarCommand` is registered as `/os-prefab-sonar` and calls `PrefabPlacementSonarTool` directly. Syntax shipped: `<prefab_id> [radius] [margin] [candidate_step] [max_candidates]`.
- `OsPrefabPreviewCommand` is registered as `/os-prefab-preview`; it calls `PrefabPlacementSonarTool`, highlights the selected candidate bbox, and stores a per-player active preview so "confirm" does not require recomputing candidate placement.
- `OsPrefabPlaceCommand` is registered as `/os-prefab-place`; `confirm` finalizes the stored preview through `PlacePrefabTool`, `cancel` clears it, `auto` runs sonar and places a score-gated exact-origin candidate, and direct mode can place by prefab id with optional exact origin coordinates.
- Keep command parsing simple and forgiving; advanced JSON-shaped control stays in the LLM tool layer.

### Epic D: Village Layer

Once buildings work, the same authoring pattern scales up. The plugin's compiler does more spatial work; the LLM's intent vocabulary changes from openings to roles + relative positions.

#### Story 4.12: VillagePlan v1 JSON Schema

Status: Closed (2026-05-29).

Author `mods/SynthOverseer/specs/village-plan.v1.json`. Required fields: `name`, `intent`, `style_theme: {label, description, vibe_tags}`, `anchor_position`, `approximate_radius`, `buildings: [{role, prefab_ref, near, facing, min_spacing}]`, `central_feature`, `paths`.

Acceptance:

- Same shape-of-test as Story 4.1: hand-authored sample validates; deliberately broken samples reject with clear error paths.

Delivered:

- Schema at `src/main/resources/synthoverseer/specs/village-plan.v1.json`. v1 caps pinned: ≤ 10 buildings (matches Story 4.16's hamlet cap), radius 8..48 (matches `scan_terrain`'s max), role name snake_case via `^[a-z][a-z0-9_]*$`, name snake_case (same regex as BuildingSpec), conditional `allOf` requires `central_feature.prefab_ref` when `kind != "none"` and `paths.block` when `paths.kind == "auto"`.
- `near` field is a freeform string with a regex that accepts either a positional enum (`central`, `edge`, `anywhere`, `N..NW`) OR a role reference (snake_case matching another building's role). The compiler will validate role references against the buildings list at runtime — the schema only checks shape, mirroring how BuildingSpec's `blockId` is shape-checked here and resolved by SpecCompiler.
- `style_theme.vibe_tags` shares the same 28-tag enum as BuildingSpec so theme cascade in Epic D can riff on saved buildings' vibes.
- `VillagePlanSchemaTest` (5 tests): valid Late Medieval Wattle hamlet sample passes; broken samples fail at the expected JSON Pointer — `/` (missing `style_theme`), `/buildings` (11 > maxItems 10), `/buildings/0/role` (`MainHouse` TitleCase fails snake_case pattern), `/paths` (kind=auto requires block via conditional allOf).
- Same test-only `com.networknt:json-schema-validator` dep already pulled in by Story 4.1 — no new runtime dependency.
- Project total: **199 unit tests, 0 failures, 1 opt-in integration ignored.**
- Not wired into any tool yet — Story 4.16 (`propose_village`) will deserialise JSON into a typed `VillagePlan` record; Story 4.14 (plot grid + spatial solver) will be the compiler that resolves `near` / `facing` / `min_spacing` to concrete plot cells.

#### Story 4.13: Terrain Pre-Scanner for Village Compiler

Status: Closed (2026-05-29).

A `TerrainScanner` runs sonar + per-column floor-height extraction over the village radius and emits structured features (buildable patches, avoid-zones, path corridors). Output is the input to the plot grid in Story 4.14. LLM sees only the summarized features, never raw voxels.

Acceptance:

- Given a player anchor and radius, scanner returns `{buildable_patches: [{cell, footprint}], avoid_zones: [...], path_corridors: [...]}` in < 200ms for radius 30.
- Scanner reuses the existing `SurroundingsScanner` once Spike 3.12 (decouple-from-player) lands.

Delivered:

- **Reshaped from "patches + avoid + corridors"** to "per-cell buildable view grouped by sector" once M5.1 `scan_terrain` shipped. The plot grid (4.14) doesn't want pre-found rectangular patches — it wants every individual `(worldX, worldZ)` cell it can place a building footprint on, so it can grid-divide them into named cells the LLM addresses. Avoid zones and path corridors become 4.14/4.15 concerns operating directly on the cell view.
- `VillageTerrainPreScanner` — wraps M5.1 `TerrainScanner.scan` (world thread) and reuses M5.1 `TerrainFeatures.classify` + `sectorFor` for the pure per-cell classification half. Outputs a `BuildableArea` record carrying the anchor, radius, 8-sector cell map, total buildable count, unloaded column count, and scan elapsed time. Each `BuildableCell` carries world coords + top Y + sector name + material id.
- `BuildableArea.allCells()` and `cellsIn(sector)` give the plot grid + path router flat-iteration and per-sector access without exposing the internal map.
- Cells are immutable per sector (defensive `List.copyOf` per bucket + `unmodifiableMap` over the sector map) so downstream consumers can't accidentally mutate the catalog.
- Only SOIL and ROCK cells are included. FLUID, FOLIAGE, SNOW, STRUCTURE, AIR, UNKNOWN are excluded outright — village compiler never lands on existing builds, water, or snow because those will surface as compile errors not silent corruption.
- Pure `extract(rawScan, nameLookup)` exposes the same classification path for tests without standing up the SDK; tests use hand-crafted `RawScan` fixtures with `Map<Integer, String>` name lookup.
- Tests: 9 in `VillageTerrainPreScannerTest` covering uniform grass yields cells across all 8 sectors, uniform water yields zero buildable, structure-classified cells excluded so we don't land on existing builds, rock is buildable, mixed terrain isolates the soil half with correct material reporting, unloaded columns excluded and counted, world coord alignment against anchor + radius, sector buckets immutable, deterministic across repeat calls. All green. Project total: **212 unit tests, 0 failures, 1 opt-in integration ignored**.
- Threading contract: `preScan(world, anchor, radius, names)` must run on the world thread; pure `extract` is thread-safe.
- Path corridors and avoid-zone clustering not implemented here — the path router (4.15) operates directly on `BuildableArea.cellsBySector()` to build its A* graph, treating non-included cells as obstacles.

#### Story 4.14: Plot Grid + Spatial Constraint Solver

Status: Closed (2026-05-29).

Delivered:

- **`VillagePlan` typed POJO** mirroring `village-plan.v1.json` — nested records (`StyleTheme`, `CentralFeature`, `Building`, `Paths`) + three enums (`CentralKind`, `PathKind`, `Facing`). Same pattern as `BuildingSpec` POJO.
- **`VillagePlanJson` converter** — `Map<String, Object> → VillagePlan` with JSON-Pointer error paths (`/buildings/2/near`, `/central_feature/prefab_ref`). Applies the schema's conditional rules at the typed layer too (central_feature kind=well → prefab_ref required; paths.kind=auto → block required). Defaults `facing=central` and `min_spacing=4` when omitted.
- **`PlotGrid`** — divides `BuildableArea` into fixed-size 8×8 plot cells (sized for typical v1 buildings + 2-3 spacing buffer). Cells with <60% buildable coverage dropped. Centre cell tagged with virtual sector `"central"`; non-centre cells tagged by compass octant via `TerrainFeatures.sectorFor`. Exposes `cellsInSector`, `edgeCells(claimed)`, `availableAfterSpacing(claimed, minSpacingPlots)`. Manhattan-distance grid math.
- **`VillagePlanCompiler.compile(plan, area)`** — deterministic resolver. Iteration order: central feature first → buildings in spec order. `near` resolution handles `central`, `edge`, `anywhere`, the 8 compass sectors, and role references (which must point backward — forward refs surface as structured errors). Spacing approximated as `ceil(min_spacing / cellSize)` plot units. Returns `CompileResult { ok, village?, errors[] }`.
- **`CompiledVillage`** output record carrying the plan, central feature placement (if any), building placements (`{role, prefabRef, worldOrigin, rotationDegrees=0, plotCell}`), the underlying `PlotGrid` (for Story 4.15 path router), and warnings.
- **Footprint fitting + rotation deferred to follow-ups** — v1 assumes the 8×8 plot accommodates any v1 BuildingSpec (max 7×7). Rotation stays at 0 because `facing=central` needs a per-plot yaw calculation that requires the Hytale prefab-rotation API; the `Facing` enum is preserved on the spec for v2.
- **Path corridors deferred to Story 4.15** — the `route_path` tool will operate directly on `CompiledVillage.grid()` for A* routing between building plots.
- **Tests: 24 new across 3 files**: `VillagePlanJsonTest` (8: round-trip, facing default, min_spacing default, central_feature kind=well requires prefab_ref, kind=none allows blank, paths.kind=auto requires block, bad facing rejected, missing anchor_position rejected), `PlotGridTest` (8: uniform area produces 3×3 grid with central cell, central cell tagged with `central` sector, non-centre cells populate all 8 compass sectors, edge cells at max Manhattan distance, spacing exclusion exact counts, empty claimed returns all cells, world coords align with anchor + grid offset, cellsInSector respects bucketing), `VillagePlanCompilerTest` (8: happy path 4 buildings + central all placed with distinct plots, near=central places axially adjacent, near=NE places in NE sector, near=edge places at max distance, role reference lands within 2 cells, forward role reference rejected at `/buildings/0`, no buildable area fails at `/anchor_position`, deterministic across repeat calls).
- **Project total: 236 unit tests, 0 failures, 1 opt-in integration ignored**.

Acceptance:

Subdivide the buildable area into a plot grid; resolve LLM-authored relative positions ("NE", "near central", "edge") to plot cells; nudge prefab placements to fit footprints; detect collisions; surface "doesn't fit" errors back to the LLM for revision.

Acceptance:

- A VillagePlan with 4 buildings + 1 central feature produces concrete `(prefab_id, world_origin, rotation)` placements with no overlap and all buildings on buildable patches.
- If a building doesn't fit, the compiler returns a structured error naming the building, the fit failure, and the closest plot that would work. LLM revises.

#### Story 4.15: `route_path` Tool — Independent Path Router

Status: Closed (2026-05-29).

**Reframed (2026-05-29)**: same pattern as `scan_terrain` — standalone LLM tool that also serves as the internal village-compiler primitive. Players can call `route_path({from, to, block, width?})` directly for "build a marble path from my base to this temple" without invoking the village layer. The village compiler in 4.16 calls the same routing logic per (building_door, central_feature) pair.

This dual-purpose framing means we don't write a private API; we write a tool that happens to also be the compiler's path engine. Saves a layer of abstraction and gives players a unique capability.

Delivered:

- **`PathRouter`** (pure code, no SDK dependency) — A* over 4-connected 2D buildable cells. Caller-supplied `CellLookup` returns top-Y for buildable (x, z) cells or null for obstacles. Slope tolerance `maxYStep` (default 1) bounds vertical step per cell; `maxCellsSearched` (default 4096) caps runtime; `maxPathCells` (default 256) caps reconstructed path length. Heuristic = Manhattan distance to target. Returns `RouteResult { ok, placements, cellsConsidered, error }`.
- **`RoutePathTool`** (`name=route_path`) — LLM-facing standalone tool. Validates endpoints + distance cap (96 Manhattan blocks) + block id before any world work. Hops to world thread, scans a bbox around both endpoints via `TerrainScanner.scan` (PADDING=6 cells), builds a `CellLookup` that returns top-Y for SOIL/ROCK cells (same buildability rule as `VillageTerrainPreScanner`), calls `PathRouter.route`, stamps the path block via `chunk.setBlock` (same write path as `place_blocks`).
- **Schema params**: `from_x/y/z`, `to_x/y/z` (y is informational; path follows terrain top), `block` (Hytale block id), `max_y_step` (optional, default 1).
- **Wired into `SynthOverseerPlugin.setup()`** after `scan_terrain`. Boot log shows `route_path+` in the tool roster.
- **Tests: 13 in `PathRouterTest`** covering straight-line on flat grass, detour around single obstacle, start/end not buildable rejection, no-connectivity rejection, slope tolerance rejects steep step + allows gentle step, single-cell path (same from/to), 4-connected contiguity invariant, Manhattan-distance + 1 cell count on flat grid, max_path_cells cap firing, correct block id propagation, deterministic across repeat calls. All green.
- **Project total: 249 unit tests, 0 failures, 1 opt-in integration ignored**.
- **v1 deliberate cuts**: width 1 only (wider roads need cell-cluster path representation); 4-connected (no diagonals — produces more "deliberate" right-angle routes); no journal entry (relies on Hytale native /undo or accept that paths are sticky — same posture as `place_blocks`); endpoint Y is informational (path always follows terrain surface).
- **Internal consumer for Story 4.16**: `materialize_village` will call `PathRouter.route` per (building_door, central_feature) pair when `VillagePlan.paths.kind == "auto"`, stash placements in `CompiledVillage`, materialize atomically with the buildings. Same algorithm, no separate code path.

Compute paths between building doors and the central feature using the path corridors from the terrain scanner. Emit a list of `place_blocks` calls for the path block from the VillagePlan's `paths` field.

Acceptance:

- Paths connect every building door to the central feature.
- Paths avoid building footprints and avoid-zones from terrain scan.
- Path block matches `paths.block` from the VillagePlan.

#### Story 4.16: `propose_village` + `materialize_village` Tools

Status: Closed (2026-05-29). Live `/os propose a Tudor hamlet here → /os build it` flow ready for in-game verification.

Delivered:

- **`CurrentVillageStore`** — per-player in-memory store keyed by UUID. 30-minute TTL since last touch; touch-on-read keeps an active conversation alive. Mirror of `CurrentSpecStore` for villages. Clock-injectable for deterministic tests.
- **`ProposeVillageTool`** (`name=propose_village`) — parameter schema IS the village-plan.v1.json schema loaded from classpath; OpenAI tool_choice enforces shape upstream. Deserialises via `VillagePlanJson.fromMap`; resolves player UUID via world-thread hop; stores in `CurrentVillageStore`. **Skips pre-flight scan + compile in v1** — geometric/buildable errors surface at materialise time. Trade-off: faster propose iteration; compile failures come at commit.
- **`MaterializeVillageTool`** (`name=materialize_village`) — the closing tool. Compile-first, place-second semantics: terrain scan → `VillageTerrainPreScanner.extract` → `VillagePlanCompiler.compile` → per-prefab resolution via `PrefabStore.getAssetPrefab` / `getAssetPrefabFromAnyPack` / `getServerPrefab` (with `.prefab.json` suffix normalisation matching `PlacePrefabTool`). If ANY of those fail, no blocks written and the player gets a structured error. Only after every prefab resolves does placement begin.
- **Placement via `BlockSelection.place(sender, world, origin, null)`** — inherits Hytale's native `/undo` stack automatically. Each placement (central + buildings) is also journalled through `PlacementJournal` with synthetic prefab id `<village:name:role>` so `undo_last_placement` and `remove_placement` work per-building. Player can revert the entire village by popping in reverse order.
- **Auto-routed paths** — when `VillagePlan.paths.kind == "auto"` and a central feature exists, the same `PathRouter` the LLM-facing `route_path` tool uses gets invoked per (building plot → central plot) pair. Path block id resolved via `BlockType.fromString` + `getBlockIdOrUnknown`; failures skip paths silently with a WARN log. Paths stamped via `chunk.setBlock` (same write path as `place_blocks` / `route_path`).
- **Wired into `SynthOverseerPlugin.setup()`** alongside `currentVillageStore`. Boot log shows `propose_village+, materialize_village+` in the tool roster.
- **Tests: 15 new across 3 files** — `CurrentVillageStoreTest` (7: put/get round-trip, unknown player null, isolation per player, TTL expiry, touch-on-read refresh, clear, expiry timestamp), `ProposeVillageToolTest` (4: stable name, description names constraints + prerequisites, real schema loaded not stub, null-player error envelope), `MaterializeVillageToolTest` (4: stable name, description explains pre-flight + undo recovery + prereq, empty required schema, null-player error envelope).
- **Project total: 264 unit tests, 0 failures, 1 opt-in integration ignored**.
- **Epic D vertical slice is feature-complete**. The LLM-driven flow now works end-to-end: `/os propose a small Tudor hamlet around a well` → `propose_village` stores the plan → `/os build it` → `materialize_village` scans terrain, compiles, places central feature + buildings, auto-routes Rubble_Stone paths between buildings → player can `undo_last_placement` to revert per-building or pop them all to revert the village.

`propose_village({intent, style_request, building_count, anchor})` → VillagePlan.
`materialize_village({plan?, anchor?})` → runs compiler + path router + per-prefab placement; audit-logged.

Acceptance:

- `/os build me a small Tudor hamlet here` produces 4–6 buildings in a coherent layout around a central feature.
- Hard cap: 10 buildings per village in v1.
- Per-village undo handle.

### Out of v1 scope (deferred but tracked)

These are explicitly NOT in M4 v1, but are sketched in `overseer-the-creator.md` for context:

- `revise_village_plan` (Phase 7 polish — single-shot is enough to test the layer).
- Symmetry / rotation / palette-substitute variation generators (Phase 6).
- `/os ui` catalog browser with per-entry preview / rate / comment (Phase 8).
- `RegionTheme` cross-village composition (Phase 9, far future).

---

## Milestone 6: World Editing (renovation, move, ghost preview, persistent undo)

Carved out 2026-05-29 during the post-Epic-D dev session. The world-write surface today is rich for *placing new things* (place_blocks, place_prefab, materialize_building, materialize_village, route_path) but thin for *changing existing things*: no replace, no clear/fill, no move, no copy, no terrain-leveling. The undo journal is in-memory only — server restart loses it. And every write commits immediately with no preview-then-confirm loop, which makes the LLM either over-confident ("just do it") or over-cautious ("scan first, then ask, then place").

M6 turns the Overseer from a *builder* into a *renovator and director*: edit what's there, see what's about to happen before it happens, undo across sessions.

**Story dependency chain** (rebalanced 2026-05-29 after the move/copy region indicator discussion):

1. **M6.1** — cell-level read + edit primitives. No preview needed (small, immediately-visible writes).
2. **M6.2** — Ghost Preview Mode + volume outline rendering. **Foundation for region operations** — copy/move/paste must NOT ship without it, because the LLM picking the wrong source region without a visible volume indicator turns into "Overseer ate my house" the first time it misinterprets a player's verbal description.
3. **M6.3** — `move_volume` (requires M6.2 — the source bbox must be visualised as a ghost outline before the move commits).
4. **M6.4** — `copy_region` / `paste_region` (requires M6.2 — both the source-capture region AND the destination paste origin must be ghost-previewed).
5. **M6.4b** — `save_selected_area` / `save_area_as_prefab` (persistent version of capturing a selected/approved area for reuse as a prefab).
6. **M6.5** — `flatten_area` (composite of M6.1; uses ghost preview from M6.2 for large bboxes).
6. **M6.6** — persistent placement journal (infrastructure, parallel-developable with the above).
7. **M6.7** — renovation primer that teaches the LLM when to reach for which tool, including when to default to ghost mode.

### Story M6.1: Block-level read + edit primitives (backlog, 2026-05-29)

Status: Backlog. Highest-leverage single batch — four small tools that together unlock the entire renovation scenario class.

The four tools share a chunk-write/read path (same as `place_blocks`) and journal every write so existing `undo_last_placement` / `remove_placement` work on them for free:

- **`block_at(x, y, z)`** — single-point inspector. Returns `{id, x, y, z, chunk_loaded}`. ~50 bytes. Today the LLM uses `query_surroundings` (8+ KB) or `prospect_blocks` (cube scan) to answer "what's at this spot?" — both massive overkill. Read-only, no journal entry.

- **`fill_volume({min, max}, block_id)`** — write every cell in an inclusive bbox to one block id. Bounded by volume cap (suggest ≤ 4,096 cells = 16×16×16 to start) and chunk-touch count. Journals one entry per call with full pre-state for undo.

- **`clear_volume({min, max})`** — sugar for `fill_volume(..., "Air")` — distinct tool so the LLM doesn't have to remember the Air id and so we can apply different sanity checks (refuse to clear bedrock, refuse on world-edge, etc.).

- **`replace_blocks({min, max}, from_block, to_block)`** — swap one id for another across a bbox. Skips cells that don't match `from_block`. Same volume cap as fill. The "renovate this house's walls from dirt to stone" tool.

Acceptance:

- All four tools live in `tools/place/` next to `PlaceBlocksTool`. Same world-thread hop pattern, same chunk-write primitives, same journal append.
- `block_at` returns in <5ms; `fill_volume`/`clear_volume`/`replace_blocks` complete in <50ms at the 4,096-cell cap on a representative save.
- LLM-facing descriptions: clear about volume caps + that writes are journalable. `replace_blocks` description should call out the renovation use case explicitly (the LLM has to learn to reach for it instead of undo-and-replace).
- Tests pin the schema shape and bbox validation (rejects volumes > cap, rejects unloaded-chunk targets, normalises min/max). Mechanics tested in real Hytale via [[Story M5.3 runtime tool tests]].

Risks:

- Pre-state snapshot for fill/replace at 4,096 cells = up to 4,096 × ~4 bytes of pre-state in the journal entry. Acceptable for in-memory; would need compression once M6.5 ships persistent journal.
- Refusal cases: bedrock, world-edge, claimed-region writes. v1 just attempts and lets the chunk-write fail; v2 adds proactive refusals.

### Story M6.2: Ghost Preview Mode — full design (backlog, 2026-05-29; design completed 2026-05-29)

Status: Backlog, design-ready. **Foundation for all region-scope tools** (M6.3 move, M6.4 copy/paste, M6.5 flatten). The single highest-impact safety mechanism in the toolset — without it, "copy that house over there" is a leap of faith the LLM frequently gets wrong.

**SDK research completed.** `com.hypixel.hytale.server.core.universe.world.ParticleUtil.spawnParticleEffect(String id, Vector3d pos, List<Ref<EntityStore>> recipients, ComponentAccessor)` is the load-bearing primitive — confirmed in the javap'd SDK reference. **Audience-targeted** — particles can be rendered only to the ghost owner. ~35 existing particle effects in `_Assets/Server/Particles/` + `_Assets/Server/Item/Block/Particles/` (Crystal, Dust, GlassMagic, totem-style effects). No "wireframe outline" stock effect exists; we composite point particles along bbox edges.

#### Two ghost flavours

Different use cases want different mechanics. Forcing one shape onto both makes the system worse.

**Selection Ghost — particle-only outline, zero world-write**

For "you're about to copy/move/inspect THIS region" — the player needs to see the **bbox**, not the contents.

- 8 corner particles + edge-spaced particles every 2-3 blocks along the 12 bbox edges
- Recipient list = `[ownerPlayerRef]` → only the owner sees them
- Re-spawned every ~3 seconds on a scheduled task so they persist; stop the task on confirm/dismiss/expire
- Zero chunk writes, zero journal entries, zero impact on other players' view
- Use cases: `copy_region` source select, `move_volume` source AND destination simultaneously, `flatten_area` target Y plane, `replace_blocks` affected-region indicator, `block_at` cluster preview

**Build Ghost — Glass-Clear placeholder fill + selection-ghost outline**

For "you're about to BUILD this thing" — the player needs to see the **shape**, slot by slot.

- Place `Glass_Clear` (or equivalent bundled transparent block — see "v1 placeholder block selection" below) at every cell the ghost would write to. Semi-transparent so the player can see surrounding terrain through the preview.
- Plus the selection-ghost outline around the bbox so the boundary is unambiguous
- All players in the area see the placeholder blocks (SDK doesn't audience-filter block writes) — acceptable tradeoff per multi-player overlap policy below
- Tracks the original block id+type at each cell in the `GhostStore` entry; `manifest_ghost` writes the real plan; `dismiss_ghost` restores originals via the same chunk-write path
- Use cases: every write tool's preview mode (`materialize_building`, `materialize_village`, `place_blocks`, `place_prefab`, `materialize_*` in build flow, `fill_volume`, `move_volume` destination, `paste_region` destination)

#### Tool surface (6 new + `mode` flag on every existing write tool)

| Tool | Args | Notes |
|---|---|---|
| existing write tools | …existing args + optional `mode: "ghost"` | Same tools, new flag. When `mode=ghost`, returns `ghost_id` instead of committing. Default behaviour unchanged so no contract break |
| `manifest_ghost` | `ghost_id` | Commit. Restore-then-place: clear placeholders, write the real payload, append journal entries (one per placement), kill particle scheduler |
| `adjust_ghost` | `ghost_id, delta: [dx, dy, dz]` | Translate. Restore at old positions, re-write placeholders + outline at new. Re-captures originals for any new cells. Idempotent on `[0,0,0]` |
| `dismiss_ghost` | `ghost_id` | Cancel: restore originals, clear particles, drop GhostStore entry. No journal entry (nothing was ever placed for real) |
| `list_ghosts` | (none) | Show pending ghosts for the caller — id, type (selection/build), bbox, age, expires-in. Server-log line per call for debugging |
| `show_ghost` | `ghost_id` | Re-emit particles + (for build ghosts) re-place placeholders if they got disturbed. Recovery if the player got teleported away and the chunks unloaded |

#### Terminology — locked

**`manifest_ghost` / `dismiss_ghost` / `adjust_ghost`** — magical/directorial voice fits the Overseer's character. Distinct from the existing `materialize_building` / `materialize_village` verbs (which compile a typed spec into placements) so the LLM keeps the two mental models separated. Decision documented; no re-litigation.

#### Auto-policy — opt-in per call

The LLM passes `mode: "ghost"` explicitly when it wants a preview. **Story M6.7 (renovation primer) teaches the LLM "always ghost for region ops or any write touching > 10 blocks; commit directly only for small targeted tweaks."** Most controllable, fastest iteration loop on small tweaks, biggest safety win on big writes — relies on prompt engineering rather than tool-level magic.

#### Multi-player overlap policy — stacked, last-write-wins on placeholders

**Decision:** ghosts CAN overlap each other (within the same player or across players). Behaviour:

- Placeholder blocks: last writer wins visually. Cell shows whichever ghost wrote to it most recently.
- Original capture: **first-ghost-wins**. The first ghost to touch a cell records its original world state; subsequent ghosts in the same cell do NOT re-record (they would otherwise capture the previous ghost's placeholder as "original" and restore-on-dismiss would leave placeholders in the world).
- `dismiss_ghost` restores from the recorded original. If multiple ghosts share cells, dismissing one ghost restores those cells; cells still held by a remaining ghost get re-written by that ghost's next particle/scheduler tick. Mild flicker possible at the overlap during dismissal; not a bug, just a visual.
- `manifest_ghost` writes the real payload at every cell the ghost OWNS — overlapping cells get committed if they're in this ghost's plan, even if another ghost has a placeholder there. The other ghost's `dismiss_ghost` will then revert the cell to the original recorded BEFORE any ghost touched it, not to the now-committed state. Mitigation: when manifesting a ghost, **update the original-capture for any cell now shared with a sibling ghost to the just-committed state**, so a subsequent dismissal of the sibling correctly restores the new reality. Encode this in a small `onManifest` hook in the GhostStore.

The user knowingly picked stacking over refuse-on-intersect because preview-side flexibility > strictness. The complexity above is the cost.

#### v1 placeholder block selection

`Glass_Clear` (or the closest bundled transparent block id). To verify before implementation: run `list_block_roles` + `prefab_details` against a few candidates to confirm:

1. Block is placeable via `chunk.setBlock`
2. Block has no auto-physics/gravity that would dislodge it
3. Block is visually distinct enough that a player can't mistake the ghost for a real glass build
4. Block doesn't trigger lighting recalc storms at large volumes (could lag the client)

If `Glass_Clear` fails one of these, fall back candidates: `Glass_Frosted`, `Magic_Crystal_*` variants, or a Hytale skybox-style block. Document the chosen id + rationale in the implementation.

#### Lifecycle + edge cases

**TTL:** 10 minutes from creation. Auto-dismiss + restore on expiry. Player gets a chat warning at -2 min: "ghost-7 expires in 2 minutes; say 'confirm' or 'show' to keep it." Scheduler runs on the Overseer-LLM executor; restore hops to world thread.

**Server restart:** **GhostStore MUST be persisted to disk.** Build ghosts have placeholder blocks committed to chunk storage — on restart, those blocks survive but the GhostStore entry tracking them would vanish, leaving orphaned placeholders in the world. Persistence strategy:

- BSON sidecar per save: `<save>/synthoverseer/ghosts/<playerUuid>.ghosts.bson` (mirrors the per-player journal layout in M6.6).
- Append on create/adjust, full-rewrite on manifest/dismiss/expire.
- On server startup, iterate every player's ghost file and either: (a) **immediately restore originals + delete the ghost entries** (safe default — assume player wants a clean world on rejoin), or (b) keep them pending with reduced TTL ("you have 1 ghost from last session — confirm or dismiss within 5 minutes"). I'd recommend (a) for v1; (b) is a polish item.
- Either way: the persistence story IS infrastructure overlap with M6.6 placement journal. Same disk-layout pattern, same write-atomicity needs. Build both stories on a shared `PersistentSidecarStore` helper.

**Chunks unload:** placeholder blocks stay (chunk data persists), particles stop rendering until the player returns. `show_ghost` re-emits particles; placeholders are still there from the original write.

**Player disconnects mid-ghost:** scheduler keeps ticking until TTL or until player reconnects + does anything. If they reconnect within TTL, particles re-spawn on next `/os` call (the prompt builder's player-info segment can mention pending ghosts so the LLM volunteers a reminder).

**Adjustment intersects original:** `adjust_ghost` restore-then-write order matters when old and new bboxes overlap. Restore originals at OLD cells first, THEN write placeholders at NEW cells — overlapping cells get the new placeholder. Original capture for the new cells correctly samples post-restore world state. Document in the ghost-store implementation.

**Cancelled-mid-restore failures:** if `dismiss_ghost` fails partway through restoration (chunk unload, crash), some cells stay as placeholders. Mitigation: log every restore step; on next `list_ghosts` call, detect orphaned placeholders by checking that the cell still matches `Glass_Clear` AND a recorded original exists; offer the player a `repair_ghost(ghost_id)` finishing pass. v1 can ship without `repair_ghost` and rely on `undo_last_placement` recovery; promote to first-class if it becomes a real failure mode.

#### Acceptance

- All existing write tools accept `mode: "ghost"`; calling without the flag preserves commit-immediately behaviour (zero contract break).
- `manifest_ghost`, `adjust_ghost`, `dismiss_ghost`, `list_ghosts`, `show_ghost` round-trip cleanly with realistic LLM transcripts.
- Volume outline visible in-world at any ghost's bbox (selection or build), via `ParticleUtil.spawnParticleEffect` with audience targeting.
- Build ghost placeholders cleared on confirm AND dismiss; persistent ghost-store survives restart and cleans up orphans on startup.
- Ghosts auto-expire after 10 min; player gets a 2-min warning.
- Multi-ghost stacking works: two players can overlap; dismissing one restores correctly without disturbing the other.
- M6.7 primer updated with "when to ghost / when not to ghost" guidance before any region-op tool ships.

#### Risks / open questions remaining

- **Particle visual fidelity.** No stock "wireframe edge" particle exists. Composite of point particles every 2-3 blocks along edges; tune density during implementation. May look chunky for very small (3×3) ghosts; acceptable for the volume sizes this is meant for (>10 cells).
- **Particle visibility is not yet trustworthy.** Live testing has now failed to show both the older `query_surroundings`/sonar particle feedback and the newer LLM-busy ellipsis spike, even though the server-side `ParticleUtil.spawnParticleEffect` calls compile and run. Before relying on particles for ghost preview, add a deterministic `/os-particle-test` or equivalent runtime harness that tries known particle ids, scale/color variants, audience shapes, and fixed world positions, then records which combinations are actually visible to the calling player.
- **Lighting recalc storms.** Placing Glass_Clear at 1000+ cells (large build ghosts) might trigger client-side lighting passes that stutter. Mitigation: cap build-ghost cell count to match the same 4096-cell ceiling as M6.1 volume tools; very large builds preview as selection ghosts only (outline + a chat-text summary of what would land).
- **Chunk-unload during long previews.** If the player walks far away while a 10-minute ghost is pending, chunk data may unload+reload. Placeholders survive (persistent), but verify the restore-on-dismiss path handles "chunk not currently loaded" by either loading or deferring. Implementation detail; not a blocker.
- **Particle effect tuning.** Pick which of the existing effects looks best for the volume outline + ground line. Likely a quick "try Crystal, GlassMagic, Totem_Heal_Lines_Constant" iteration during implementation, not a story-level decision.

### Story M6.3: `move_volume` — translate a region of blocks (backlog, 2026-05-29)

**Depends on M6.2** (must show source bbox AND destination bbox as ghost outlines before the move commits — otherwise the LLM misinterpreting "move that house" is unrecoverable). Status: Backlog. The "move this entire house 2 voxels to the right" tool the player asked for during the post-restart dev session.

`move_volume({src_min, src_max}, delta)` reads the block grid in the source bbox, places it at `src + delta`, and clears the source. Atomic-feeling from the player's perspective: the structure appears at the new location while the old location turns to air, in one journal entry.

Implementation notes:

- Read pass over `src_min..src_max` builds an in-memory `Map<Vector3i, (blockId, blockType)>` of every non-air cell. Skip air so the move doesn't overwrite arbitrary stuff in the destination with air gaps.
- Write pass: for each captured cell, set `dst = src + delta`. Then walk the source bbox and set every non-air cell to Air. Order matters when src ∩ dst is non-empty (intersection case) — for v1, refuse moves where `|delta| < bbox_size_along_that_axis` to avoid the overlap headache. Document the refusal.
- Block-entities (chests with contents, candle states, sign text): v1 best-effort — capture via `chunk.getBlockComponentEntity`, replay at destination if the SDK supports re-attachment; otherwise warn in the response that contents may have been lost. Track a follow-up if the SDK doesn't expose clean copy.
- Volume cap: same 4,096-cell ceiling as fill/clear/replace to start. Most "move my house" calls fit.
- Journal entry: one entry, type `move_volume`, payload = src bbox + delta + pre-state of destination cells (so undo restores BOTH the destination clear AND the source's original contents).

Acceptance:

- "move my house 2 east" works: player builds something, `move_volume({src_min, src_max}, [2, 0, 0])`, structure shifts cleanly, source clears.
- Overlapping moves (`|delta|` < bbox extent) return a structured error rather than corrupting state.
- Single undo restores the world exactly (block-entities permitting).

Risks:

- Block-entity preservation is the main unknown. Story includes a research spike: confirm `chunk.getBlockComponentEntity` / set roundtrip works for chests, signs, candles, doors. If it doesn't cleanly, document the limitation and ship without it.

### Story M6.4: `copy_region` / `paste_region` (backlog, 2026-05-29)

**Depends on M6.2** — both source selection AND paste origin must be ghost-previewed before commit. "Copy that house and paste it over there" is unverifiable without a visible source outline + destination outline; without ghost mode, the LLM picking the wrong source bbox is the highest-impact failure case in the toolset. Status: Backlog. Once M6.3 `move_volume` lands, copy/paste is largely the same code with the source-clear pass removed.

- `copy_region({min, max})` → returns a `clipboard_id` (per-player, TTL-stored). Shows a "selection ghost" outline of the captured bbox so the player can confirm BEFORE the clipboard is finalised.
- `paste_region(clipboard_id, origin)` → shows a ghost of the captured volume at the destination origin; `manifest_ghost` commits.
- Same block-entity caveats as `move_volume`.

Lower priority than M6.3 because the "I want a copy of this" need is also served by `save_prefab` (which captures a region as a prefab in the catalog and can be re-placed forever). The point of `copy_region` is the *ephemeral* case — "duplicate this once, right now" — without polluting the saved-prefab list.

### Story M6.4b: `save_selected_area` / `save_area_as_prefab` (backlog, 2026-06-04)

Status: Backlog. Persistent capture path for creator workflows. Hytale already provides the player-facing selection UX through the creative Selection Tool; this story is about letting Overseer save that selected or approved area as a reusable prefab.

`save_selected_area({name, include_entities?, include_empty?, overwrite?})` captures the calling player's active BuilderTools Selection Tool region and writes it as a Hytale-native server prefab under `synthoverseer/<name>`. It also updates the Overseer's saved-prefab catalog sidecar so `list_saved_prefabs`, `prefab_details`, and `place_prefab` can discover and reuse it.

`save_area_as_prefab({name, min_x, min_y, min_z, max_x, max_y, max_z, include_entities?, include_empty?, overwrite?})` captures an explicit bbox. This covers areas chosen by `highlight_volume`, recent placement journal bounds, or generated building footprints. A visual highlight is only a coordinate source; it is not the same as BuilderTools selection state.

Implementation notes:

- Selection capture path: use `BuilderToolsPlugin.computeSelectionCopy(...)` to obtain the player's current `BlockSelection`. Fail clearly if no player context, no active selection, or BuilderTools refuses the selection.
- Explicit bbox path: build a `BlockSelection` by reading blocks from `World` over `min..max`, using the lower corner or requested anchor as the prefab anchor.
- Save path: start with `PrefabStore.get().saveServerPrefab("synthoverseer/<name>", selection, overwrite)` for blocks-only v1. Investigate `PrefabSaver.savePrefab(...)` + `PrefabSaverSettings` for `include_entities`, `include_empty`, anchors, and support-value cleanup.
- Catalog path: add a `SavedPrefabCatalog.Entry` with source=`selected_area` or `explicit_area`, bbox/footprint, block count, tags/rating/comment if supplied, and saved_by.
- Guardrails: default-deny tool config, audit-log name/bounds/options, cap volume size, validate id names, refuse overwrite unless `overwrite=true`.
- UX: before saving an explicit bbox chosen by the LLM, show/refresh a debug outline and ask for player approval unless the player explicitly asked to save the current visible/selected area.

Follow-up spike: richer selected preview before saving. Ideally the player sees the selected building/area in a native-looking preview state, not only a bounding box. Research whether BuilderTools selection packets or prefab editor preview state can show the actual selected blocks without committing a paste.

Acceptance:

- Player manually selects a small house with the creative Selection Tool, calls `/os save this selected area as "tiny_house"`, and `place_prefab({prefab_id:"synthoverseer/tiny_house"})` can re-place it.
- Overseer highlights a bbox around a generated building, player approves, `save_area_as_prefab` saves it, and `list_saved_prefabs` shows it.
- `include_entities=true` is either supported via `PrefabSaverSettings` or returns a clear "not supported yet" warning instead of silently dropping entities.

### Story M6.5: `flatten_area` — composite leveling tool (backlog, 2026-05-29)

Status: Backlog. Builds on M6.1 (`fill_volume`) + existing `scan_terrain`. Uses M6.2 ghost preview to outline the target Y plane before commit (the player needs to see which cells will be filled-up vs cleared-down).

Reads the heightmap over a bbox, picks a target Y (player position by default, or LLM-supplied), then:
- For cells with top Y above target → `fill_volume(above_target, "Air")`
- For cells with top Y below target → fill column up to target with the dominant terrain material of the surrounding area

Volume cap drives the bbox cap. Most useful as a pre-build prep step ("level this hill so I can plant a hamlet here").

Risks: picking the "right" fill material is ambiguous in mixed biomes. v1: copy the dominant top-block id from the scan; v2: gradient/blend at edges.

### Story M6.6: Persistent placement journal (backlog, 2026-05-29)

Status: Backlog. Infrastructure pass, not a single tool. Parallel-developable with M6.1-M6.5 (no story-level dependency on ghost mode).

Today's `PlacementJournal` is `Map<UUID, List<Entry>>` in-memory. Server restart = full reset, no undo across sessions. We persist by writing one BSON sidecar per player under the save directory:

```
<save>/synthoverseer/journals/<playerUuid>.journal.bson
```

Append-on-write, full-rewrite on undo/remove (or compaction-on-load if the file gets long). Schema-versioned so we can evolve. Loaded lazily on first `list_placements` / `undo_last_placement` call per session.

Acceptance:

- Restart the server with N pending placements → `list_placements` still returns them; `undo_last_placement` still reverts the most recent.
- Disk format is documented in `docs/synthoverseer-journal-format.md` so a future repair tool can grok it.
- File-size cap per player (e.g. 5 MB) with oldest-entry eviction so a worst-case griefer can't fill a disk.

Risks:

- Pre-state snapshots from M6.1/M6.2 can be large (4,096 cells × full block info ≈ tens of KB per entry). Disk-cost-per-entry needs measurement; compression (zstd?) likely required for the bigger entries.

### Story M6.7: Renovation primer for the LLM (backlog, 2026-05-29)

Status: Backlog. Documentation / prompt-engineering pass once M6.1-M6.5 ship.

Today's `creator-primer.md` teaches the LLM the build flow (propose → materialize → revise). After renovation tools land we need an analogous primer for the edit flow: "to change an existing structure, prefer `replace_blocks` over undo+rebuild," "use `block_at` before any single-cell decision," "any region-scope tool (`copy_region`, `move_volume`, `paste_region`) MUST be ghost-previewed first — the player needs to see the source/destination bboxes before committing," "`move_volume` overlapping moves are rejected — chain two moves or use clear+place." Otherwise the LLM keeps reaching for `place_blocks` and `undo_last_placement` even after better tools exist.

---

## Milestone 7: Asset Authoring — Overseer as Mod Author (DREAM tier, 2026-05-29)

Status: Dream / stretch goal. Not on the active roadmap; captured during the post-memory side-quest while discussing whether the Overseer could create runtime weapons. The unblocking insight: **externalise the binary-format work**. The Overseer becomes the creative director and structured-spec author; external tools translate specs into the binary assets the game expects; a server restart picks up the result.

The architecture flips the question from "can we register new items live?" (no, as far as the public SDK shows) to "can we author new items between server restarts?" (yes, with the right pipeline).

### Architecture sketch

```
[LLM Overseer]                          [tools/overseer/asset-gen/]                 [Filesystem + restart]
  designs structured spec          ─→     texture-gen.js (image gen API)        ─→   .png
  (weapon stats + texture          ─→     voxel-compose.js (spec → blockymodel) ─→   .blockymodel
   concept + model spec +          ─→     item-writer.js (JSON assembly)        ─→   .json
   recipe + interactions ref)                                                         │
                                                                                      ▼
                                                                              mods/SynthOverseer/generated/...
                                                                                      │
                                                                                      ▼
                                                                          tools/server/start-server.js restart
                                                                                      │
                                                                                      ▼
                                                                            asset system picks up on boot
                                                                            → new weapon live in-game
```

### Tier ladder (cheapest first)

| Tier | Content type | Effort | Dependencies |
|---|---|---|---|
| **T1** | New weapons reusing existing models with new textures + stats + recipes | Low | Texture-gen pipeline + item JSON writer. No model authoring |
| **T2** | New blocks (cube model implicit), new consumables, new armor textures | Medium | T1 plus block JSON shape research |
| **T3** | New weapon shapes, new prop models, new decoration sets | High | T1/T2 plus `.blockymodel` format research + voxel composer |
| **T4** | LLM-designed new attack interactions / entity behaviours / full mod-content suites | Stretch | Deep SDK research into interaction asset reload |

### Stories (each filed when M7 actually enters the active roadmap)

- **M7.0 — Spike: confirm no live-asset-reload API exists.** ~1 hour. Spelunk the actual jar (not just the public SDK reference) for any `loadAsset` / `registerItem` / `addAsset` accessor. If one exists, this whole milestone gets simpler — no restart needed.
- **M7.1 — Texture generation tool.** Node script under `tools/overseer/asset-gen/` calling an image-gen API (Stable Diffusion / DALL-E / local ComfyUI). Saves PNGs to a designated path. LLM-facing tool `generate_texture(concept, size, output_path)`.
- **M7.2 — `.blockymodel` format research spike.** Find documentation, reverse-engineer, or locate an open tool (Blockbench plugin etc.) that emits it. Without this, T3+ is blocked.
- **M7.3 — Voxel composition tool.** Once M7.2 lands, build a `tools/overseer/asset-gen/voxel-compose.js` that takes a structured voxel spec from the LLM and emits a `.blockymodel`. Constrained-generation prompt shape so the LLM doesn't have to do free-form 3D reasoning.
- **M7.4 — `design_weapon` LLM tool (Tier 1 version).** Composes JSON for a new weapon reusing an existing model + LLM-described texture. Writes files to a staging dir; chats back "ready, restart server to activate."
- **M7.5 — Auto-restart flow.** Optional sugar: the design tool offers `--restart` to trigger the existing `tools/server/start-server.js` cycle after writing files. Player confirms before the restart fires.
- **M7.6 — Generalise to other content types** (Tier 2): blocks, consumables, armor textures, etc. Each gets its own `design_X` tool sharing the texture-gen + JSON-write infrastructure.

### Why this is the right shape

**Constrained generation beats free-form.** LLMs are bad at free-form 3D modelling but excellent at *structured spec authoring* ("8×1×24 blade along Y, 6×1×2 crossguard at Y=0, 2×2×6 handle from Y=-6 to Y=0"). The voxel composer translates that into a binary format; the LLM never has to touch bytes.

**Texture generation is already a solved problem.** Image-gen APIs deliver usable 64×64 PNGs from a one-sentence prompt. The texture path is the cheapest leg of the pipeline.

**The restart cycle is fine.** We already have `node tools/overseer/redeploy.js --restart` driving full server cycles in under 30 seconds. Adding a "new content boot" path on top of that is mechanically trivial.

### What this doesn't yet solve

- **Authoring new attack mechanics.** Item JSONs reference `Interactions` by ID (e.g. `"Primary": "Knife_Attack"`). Adding *new* interactions probably requires the same asset reload story as items — research-blocked until M7.0 + a follow-up spike.
- **Quality of LLM-generated 3D models.** Even with constrained voxel specs, LLM-authored weapons will look amateur next to hand-crafted Hytale art. Acceptable for "see what happens" experiments, probably not for shippable mods.
- **Recipe + economy balance.** The LLM picking ingredient quantities and ItemLevel values without any constraint will produce unbalanced items. Could pair with a "validate against existing tier" linter later.

### When this becomes active

M7 enters the active roadmap when M6 (renovation tools) and M5.3 (runtime tool tests) are both green. Until then, file new ideas here so they don't get lost. The dream is real — just not yet.

---

## Builtins Unlocked (post-extractor survey, 2026-05-29)

After extending `tools/sdk/extract-sdk-reference.js` to grab the 35 `com/hypixel/hytale/builtin/*` subpackages, several first-party plugins exposed Java surfaces that close Overseer capability gaps. **Tier 1 detailed below; Tier 2-3 summarized.**

### Tier 1 — build-now candidates

**B-1: `crafting.BenchRecipeRegistry` → recipe-awareness tools** *(in flight)*
- Closes "what can I craft with what I have?" / "how do I make X?" / "what recipes does this Workbench produce?"
- Tools: `lookup_recipe(item_id, direction)`, `bench_recipes(bench_id|category|bench_type)`, `craftable_from_inventory()`
- Surface: `CraftingRecipe.getAssetMap().getAssetMap()` returns `Map<String,CraftingRecipe>`; `BenchRequirement[]` carries `type` / `id` / `categories` / `requiredTierLevel`
- Cost: ~1 day. Read-only.

**B-2: `locate.SpiralSearchUtil` + `PrefabPatternSearchUtil` → "where's the nearest X?"**
- Closes the unbounded-radius gap that `scan_terrain`'s sector binning can't answer.
- Tools: `locate_feature(kind_or_pattern, max_distance)`, `locate_all(pattern, radius)`
- Cost: ~1 day. World-thread; large radius may need watchdog or per-tick chunking.

**B-3: `commandmacro.MacroCommandPlugin` + `MacroCommandBuilder` → register Overseer-defined commands**
- Closes "the Overseer can run commands but can't teach the player a new command."
- Tools: `define_command(name, description, params, body)`, `list_overseer_commands()`, `undefine_command(name)`
- Persistence: per-player BSON sidecar at `<save>/synthoverseer/macros/<uuid>.bson` (reuse `PersistentSidecarStore` pattern).
- v1 caps: 10 macros/player, body ≤ 8 commands, no conditional logic.
- Cost: ~2 days.

### Tier 2 — foundational

**B-4: `asseteditor.AssetEditorPlugin` + `UndoRedoManager` + `AssetTree` → unblock M7 dream**
- If `EditorClient` exposes a server-side write surface that doesn't require restart, M7 collapses from multi-week to 1-week sprint.
- Spike scope (~½ day): identify write methods; verify runtime asset availability; determine writable types; confirm save-to-disk pathway.

**B-5: `hytalegenerator.MaterialSet` + `BlockMask` + `PropRuntime` + `Registry` → terrain-gen primitives**
- Tools (later): `generate_terrain(bbox, biome_or_material_set)`, `place_props(bbox, prop_set, density)`, `terrain_brush(...)`.
- Cost: 1-2 weeks. Backlog until landscape-scale creative asks are routine.

### Tier 3 follow-ups (compressed)

| Package | Capability glimpse | When |
|---|---|---|
| `weather` | `is it raining?` / `when's morning?` enrichment | Pair with biome research |
| `path` | engine-native pathing (nicer than `route_path`'s A*) | After M6 |
| `fluid` | "drain this lake" / spawn/clear water-lava regions | Niche |
| `ambience` | "make this temple feel haunted" — ambient sound zones | Creative-Overseer polish |
| `teleport` | named warp points; pairs with memory | See Full-Extraction Survey below |
| `mounts` / `parkour` / `mantling` | player movement — probably not Overseer-relevant | Skip |
| `blockspawner` / `blocktick` / `randomtick` / `fallingblocks` / `blockphysics` | "make this floor collapse" / emergent content | Interesting niche |
| `instances` / `portals` / `creativehub` / `landiscovery` | multi-world / meta | Far future |
| `npccombatactionevaluator` / `npceditor` | "behave-like-a-guard" customisation | When NPC authoring matters |

---

## Full-Extraction Survey (2026-05-29)

Re-ran extractor with `--full` after discovering the curated allowlist only covered ~8% of the jar. Final count: **915 packages, 4,920 classes** (after excluding `protocol/packets`, `codec/*`, `hytalegenerator` density-asset plumbing — all engine plumbing with no modder-facing API).

Survey delegated to a research agent that scanned `llms.txt` + opened representative `.md`s. Findings ranked by ROI.

### Tier 1 — "World-State Verbs" batch (B-1.5)

All eleven share one pattern: wrap a slash command via our existing dispatcher *or* call a one-line core API. Bundled into a single sprint because they share infra.

| Tool | Source | One-line use |
|---|---|---|
| `set_time` / `get_time` | `server.core.modules.time.commands.TimeCommand` | "skip to morning" / "what time is it?" |
| `set_weather` / `get_weather` | `builtin.weather.commands.{WeatherCommand,WeatherSetCommand,WeatherGetCommand}` | "calm the storm" / "is it raining?" |
| `teleport_player` | `server.core.modules.entity.teleport.Teleport.createForPlayer(...)` (structured API, *not* slash command — has `CompletableFuture` callbacks) | "take me to {coord}", "back", "top", "home", "spawn" |
| `set_warp` / `go_warp` / `list_warps` / `remove_warp` | `builtin.teleport.commands.warp.*` | named bookmarks; pairs with `remember`/`recall` |
| `place_map_marker` / `list_map_markers` / `remove_map_marker` | `server.core.universe.world.worldmap.markers.user.{UserMapMarker,UserMapMarkersStore,UserMarkerValidator}` | player-visible POI pins; pairs with `remember` for a complete loop |
| `give_item` / `give_armor` | `server.core.command.commands.player.inventory.{GiveCommand,GiveArmorCommand}` | grant items in creative/test mode |
| `clear_inventory` / `see_inventory` | same package | reset / inspect |
| `set_player_stat` / `get_player_stat` / `restore_to_max` | `server.core.command.commands.player.stats.*` | "heal me", "what's my stamina cap?" |
| `apply_player_effect` / `clear_player_effects` | `server.core.command.commands.player.effect.*` | "give me night vision" |
| `set_gamemode` | `server.core.command.commands.player.GameModeCommand` | survival/creative/adventure toggle |
| `play_sound_3d` / `play_sound_2d` | `server.core.command.commands.utility.sound.*` | LLM-driven ambience cues |

**Thematic mini-arc**: `remember` (memory) + `place_map_marker` + `set_warp` + `go_warp` → complete "remember this place / pin it / go back" loop using infrastructure we already have.

**Non-obvious wins flagged by survey:**
- `Teleport.createForPlayer(...).setOnComplete(future).withoutVelocityReset()` is richer than the slash command. Use it for `teleport_player`.
- `TeleportRecord.hasElapsedSinceLastTeleport(Duration)` gives free cooldown enforcement.
- `UserMarkerValidator.validatePlacing(...)` returns a `PlaceResult` enum — pre-validation with reasons the LLM can relay.
- `Whereami` + `world.commands.world.{WorldListCommand,WorldLoadCommand}` give world-discovery essentially for free.

### Tier 2 — NPC Director sprint (B-NPC)

`server.npc.commands` (24 classes) + `server.npc.entities.NPCEntity` let the Overseer act as a director. Re-ranked above B-3 (macros) because gameplay value is higher.

| Tool | Source |
|---|---|
| `list_npcs_near` / `inspect_npc` | `server.npc.commands.{NPCAllCommand,NPCDumpCommand}` |
| `spawn_npc` | `NPCSpawnCommand` (keyed by `NPCCommand.NPC_ROLE` arg) |
| `freeze_npc` / `thaw_npc` | `NPCFreezeCommand` / `NPCThawCommand` |
| `npc_say` | `NPCMessageCommand` |
| `npc_attack` | `NPCAttackCommand` |
| `npc_appearance` | `NPCAppearanceCommand` — change clothing/hat |
| `npc_role` | `NPCRoleCommand` — change role at runtime |
| `npc_give` | `NPCGiveCommand` |

**Probe needed first** (~½ day): role/instruction shape; the `NPC_ROLE` argument is a `CommandArgument` type — map valid values from `server.npc.role.*`.

**Anomaly:** `server.core.universe.world.npc` is essentially empty (one interface). The real NPC API lives at `server.npc.*` — don't be misled by the world.npc path.

### Tier 2 — Quest & Reputation (B-Adventure)

`builtin.adventure.*` is the **resolved anomaly** from the earlier survey — 226 classes giving us quest/faction layer.

| Tool | Source |
|---|---|
| `start_objective` / `complete_objective` | `builtin.adventure.objectives.commands.*` |
| `objective_history` / `objective_panel` | same package |
| `get_reputation` / `add_reputation` / `set_reputation` | `builtin.adventure.reputation.command.*` |
| `unlock_lore_memory` | `builtin.adventure.memories.commands.*` (Hytale's "memory of place" — distinct from our chat `remember`) |
| `give_shop_item` / `open_shop` | `builtin.adventure.shop.{ShopAsset,GiveItemInteraction,ShopPageSupplier}` — *not* `npcshop` (empty plugin shell) |

### Tier 2 — Block surgery, mounts, parkour, spawning

- **Block surgery**: `world.commands.block.{BlockGet,Set,GetState,SetState,SetTicking}Command` — single-block coords work that complements bulk `place_structure`.
- **Mounts**: `builtin.mounts.commands.{Mount,Dismount,MountCheck}Command`.
- **Parkour checkpoints**: `builtin.parkour.commands.*`.
- **Spawning control**: `server.spawning.commands.{Populate,Stats,Suppression,Beacons,Markers}Command` — combat session prep / quiet-area requests.
- **Persistent block spawner**: `builtin.blockspawner.command.*` + `server.core.modules.prefabspawner.commands.PrefabSpawnerSetCommand` (has `fitHeightmap`, `inheritSeed`, `defaultWeight` — richer than `place_structure`).
- **Sleep / bed spawn**: `builtin.beds.*` + `utility.sleep.SleepCommand` — fast-forward to morning via sleep mechanic.

### Tier 3 — Stretch / admin / debug

| Tool | Source | Note |
|---|---|---|
| `entity_clone` / `entity_remove` / `entity_count` | `command.commands.world.entity.*` | sandbox / debug; admin role |
| `kill` / `damage` / `respawn` / `reset_player` | `command.commands.player.*` | destructive — admin only |
| `lighting_get` / `lighting_recalc` | `utility.lighting.*` | niche debug |
| `audio_state_set` / `music_force` / `music_clear` | `builtin.audio.commands.*` | mood control |
| `list_paths` / `get_path` | `universe.world.path.*` | cinematic / cutscene |

### Anomalies / surprises

- `adventure.npcshop` is an empty plugin shell; the actual shop content lives in `adventure.shop` (`ShopAsset`, `GiveItemInteraction`, `ShopPageSupplier`).
- `landiscovery` = one slash command + plugin toggle. Only useful for admin "broadcast my server" tool.
- `world.npc` is essentially empty — real NPC API lives at `server.npc.*`.
- `CannedWarpNames` in `builtin.adventure.teleporter.util` is a name-generator for chunk-anchored warps — handy if you want LLM-suggested warp names that don't collide.
- `Teleport.createForPlayer(...)` callback API and `TeleportRecord.hasElapsedSinceLastTeleport` cooldown helper are both nicer than the slash-command path — pattern likely repeats elsewhere.

### B-1.5 sprint plan (World-State Verbs)

**Scope:** 11 tools, single sprint, ~2 days end-to-end. Same dispatcher pattern as our existing builder-tools bridge (`CommandManager.get().handleCommand(...)`) for slash-command-backed ones; structured-API path for `teleport_player` and `map_marker_*`.

**Acceptance:**
- All 11 tools registered with explicit `overseer.tool.<name>.enabled` flags (default-deny except 5 safe: `get_time`, `get_weather`, `whereami`, `list_warps`, `list_map_markers`).
- `teleport_player` uses structured API with `TeleportRecord` cooldown (default 5s).
- `place_map_marker` calls `UserMarkerValidator` and surfaces failure reasons.
- `set_warp` + `place_map_marker` integrate with `remember` so LLM can do all three in one tool-loop ("remember this place" → marker + warp + memory).
- `tools/overseer/verify-cases.json` adds 5 new cases.

**Order within sprint:**
1. Probe `Teleport.createForPlayer` + `UserMapMarkersStore` + `TimeCommand` signatures.
2. Build the slash-command-backed tools first (identical pattern).
3. Build `teleport_player` with structured API.
4. Build `place_map_marker` family with validator integration.
5. Wire, deploy, verify-pass.

### Recommended order of operations (updated)

1. **B-1 (crafting tools)** — in flight. Finish `CraftableFromInventoryTool`, wire, deploy.
2. **B-1.5 (World-State Verbs sprint)** — 11-tool batch, ~2 days.
3. **B-2 (locate tools)** — 1 day.
4. **B-NPC (NPC director sprint)** — re-ranked above B-3 because gameplay value higher.
5. **B-4 (asseteditor spike)** — ½-day, high optionality. M7 unlock if green.
6. **B-3 (command macros)** — ~2 days.
7. **B-Adventure (objectives + reputation)** — quest-aware Overseer.
8. **B-5 (worldgen primitives)** — backlog.

---

## Design Decisions

### Context Providers V1

For the first M2 wave, basic **player** context is **always-on, baked into the prompt**, via a single `PlayerInfoProvider` with a built-in field filter. Reasoning:

- LLM grounding for the most common questions ("where am I", "what am I holding") should be zero-round-trip. Tool calls add 1–3 seconds.
- One bundled provider keeps the surface area small — adding another sub-field is editing one class, not adding a new one.
- Dynamic, less-frequently-needed data (time of day, nearby entities, weather, biome) goes through tool calls (Story 2.7) instead of bloating every prompt.

Filter mechanism for bundled providers: `overseer.context.<name>.fields=field1,field2`. Default = all fields. Honored by system properties, env vars, and `overseer-config.json`. Per-provider `enabled` flag still works as an on/off master switch.

The interface is designed so a provider can flip to lazy-loading if any individual one becomes expensive.

### Tool Calls V1

Tool allowlist is **default-deny**. New tools are registered explicitly in `SynthOverseerPlugin.setup()`. The registry has no concept of "all tools enabled" — even bulk registration is per-name.

Tool calls are **OP-gated by default for any write tool**. Read-only tools accept any sender.

Tool-call iteration is **bounded** (default 4) to prevent the LLM from looping. After the cap, the final response is taken as-is even if it requested more tools.

The LLM is told about available tools via the OpenAI `tools: [...]` schema. We don't enumerate them in the system prompt — that's noisy and the SDK already handles it.

### Per-save Dev Config

Each save can ship a `<save>/dev-server.json` consumed by `tools/server/start-server.js`, `tools/server/stop-server.js`, and `tools/rcon/synth-rcon.js`. Fields are `bind`, `rconHost`, `rconPort`. Resolution order: CLI flag → file → env var → hardcoded Hytale default (`0.0.0.0:5520` / `127.0.0.1:25576`). `start-server.js` also passes `rconHost`/`rconPort` through as JVM system properties (`-Dsynthrcon.host`, `-Dsynthrcon.port`) so the SynthRCON plugin binds where the dev tools expect.

This is the single source of truth for multi-save development — overseer-test on 5550/25577, synthtest-02 on 5520/25576, no collisions.

### Permission Model V1

Read-only commands and read-only tools are open to all players. Write tools default to OP-gated. Per-tool overrides are accepted via a `requiredPermission(...)` annotation on the tool registration call.

Until we have richer auth-aware UX, "OP" means: player UUID appears in `<save>/permissions.json` under a group with `*` permission, **or** the launch arg `--allow-op` is set and the player ran `/op` (Hytale's built-in).

### Prompt Budget

No hard token limit in v0. Each `ContextSegment` reports an `approxTokens` heuristic so the future budget enforcer has something to work with. The PromptBuilder will eventually drop low-priority segments when an overall budget is exceeded, but for now we ship everything.

---

## Open Questions

| Question | Current Lean | Owning Story | Notes |
|---|---|---|---|
| Should the LLM know the player's UUID, or just name? | Both, in the `identity` field of player-info | 2.2 | UUID is needed for future memory keying; players can ignore it. |
| Truncate inventory at N items, or include everything? | Top 8 by quantity, then `… N more`, in the `inventory` field of player-info | 2.2 | Most use cases don't need the full list; oversized prompts cost real money. |
| Per-tool permission overrides, or single global "tool" permission? | Per-tool string (`overseer.tool.place-block`) | 2.6, 2.8 | Lets ops grant individual tools without unlocking everything. |
| How do we surface "LLM is using a tool" to the player? | Inline chat update prefixed `[overseer]` | 2.6 | Streaming responses (3.6) might replace this with mid-message edits later. |
| Should `query-surroundings` include other players' inventories? | No | 2.7 | Privacy boundary; if added later it's behind a separate permission. |
| Hytale's day-cycle constants for the morning/noon/evening/night phases? | Will surface in the `query-surroundings` tool output, not in every prompt | 2.7 | Dynamic data goes through tools; no static world-time provider. |
| What's the failure UX when a tool returns `ok: false`? | LLM gets the error, decides whether to retry or apologize | 2.6, 2.8 | We don't intercept; the LLM is the failure-recovery layer. |

---

## Bugs

(None tracked yet for SynthOverseer specifically. SDK gotchas live in `overseer-discoveries.md`.)
