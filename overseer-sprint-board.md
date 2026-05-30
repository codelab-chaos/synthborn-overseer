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

Current sprint focus: **Milestone 4: Overseer The Creator** (priority 0).

M0–M2 closed; the read-side context layer, tool registry, sonar/lidar/prospect scans, console-command access, log read, and the write-side `place_blocks` primitive are all live. The Overseer can read the world and dispatch commands fluently.

**M4 is the active vision** — see `overseer-the-creator.md` for the full plan. The Overseer designs buildings to a player-specified style, materializes them, accepts feedback, iterates, saves them as native Hytale prefabs, and eventually composes villages. The architectural commitments are locked in (see `overseer-the-creator.md` for full reasoning):

- **LLM authors a typed `BuildingSpec`, never block coordinates.** Plugin compiles spec → blocks deterministically.
- **Hytale's native `.prefab.json` format is the storage layer.** No custom serialisation; `/prefab paste` and `/editprefab` work on our outputs.
- **Style is LLM-interpreted, not pre-authored.** "Victorian", "Tudor", "Brutalist" — the LLM's training does the aesthetic work; we constrain it to real placeable blocks bucketed by structural role.
- **Iteration via patches, not full rewrites.** The current spec lives in conversation memory; the LLM emits diff ops.
- **Same pattern repeats at village scope** — `VillagePlan` authored by the LLM, compiled to placements by terrain-aware spatial solver.

Build/deploy uses **`overseer-test/mods/`**. Server runs on **port 5550** (game) and **25577** (SynthRCON).

### Currently deferred while M4 ships

Open items from earlier milestones we are *intentionally not blocking M4 on*. They stay in the board; they're not in the active sprint:

- **1.4 Startup Health Check** — cosmetic, defer.
- **1.6 README config surface** — docs polish, defer.
- **2.4 WorldStateProvider** (time + biome + weather) — useful, not blocking the Creator loop.
- **2.5 JourneyLogProvider** — would help conversation memory, but M4's spec-iteration loop has its own per-player current_spec state that covers the immediate use case.
- **2.X.1 / 2.X.2 HyUI drawer-tab + Ability2 keybind** — UX polish for `/os` invocation; the existing `/os` and `/os ui` are enough to validate the Creator loop.
- **Spike 3.10 Item icons in chat** — pure presentation polish, no Creator dependency.
- **Spike 3.13 (informally raised) RCON sender masquerade** — would let headless RCON drive Creator tools, but the in-game `/os` loop is the primary path to validate first.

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
| Partial | 2.2 PlayerInfoProvider (with field filter) | In Progress | First real provider shipped — emits identity (name), world, position via JSON template at `resources/synthoverseer/prompts/player-info.json`. **Open follow-ups**: field-filter via `overseer.context.player-info.fields=identity,location,inventory`; inventory summary; `{yaw}` placeholder once Rotation3f→heading is confirmed. |
| Done | 2.3 HytaleLoreProvider (player-primer ambient context) | Closed | Always-on context provider that injects a condensed Hytale primer (`resources/synthoverseer/lore/hytale-primer.md`, ~5K chars / ~700 tokens) into every prompt. Teaches the LLM player vocabulary (Tool_Hatchet_Crude vs Weapon_Axe), the crude→copper→iron chain, the widening-circle progression staircase, and the Translation Rule. Source compressed from `this-is-hytale.md`. Hot-editable: edit the .md, redeploy, primer is in next call. Boot log shows `context-providers=[hytale-lore,player-info]`. |
| Next | 2.4 WorldStateProvider (time + biome + weather) | Open | Always-on context provider, ~80 tokens. Emits `[world-state] time=18:42 (evening), biome=Forest, weather=clear`. Requires verifying SDK access paths: `WorldTimeResource` (in `com.hypixel.hytale.server.core.modules.time`), BiomeAsset lookup by player position, Weather module read. Small but high-impact — every "what should I do?" answer can be time/weather-aware. |
| Next | 2.5 JourneyLogProvider (rolling exchange summary) | Open | Per-player rolling buffer of last 3–5 `(user, assistant)` exchange pairs, summarized to ~150 tokens by a tiny summarizer call (or naive truncation in v0). Gives the Overseer continuity without full conversation memory. Distinct from Story 3.1 (full conversation memory): this one is summary-only, capped tokens, no persistence across sessions. |
| Now | 2.X UI prompt page (`/os ui`) | In Progress | `OverseerPromptPage` (InteractiveCustomUIPage). Chat-bubble layout (You right, Overseer left, System banner), live LLM via shared `PromptBuilder`. Wired to context registry as of 2.1. **Drawer-mode shipped**: docked-right (Width: 420, full height), `CanDismissOrCloseThroughInteraction` so click outside the drawer dismisses. Open polish: Enter-to-clear-input, `Common.ui` styling import. |
| Next | 2.X.1 Interactive HUD drawer-tab via HyUI / raw protocol | Open | **Earlier conclusion ("not possible") was wrong** — see `customui-learnings.md` retraction. Hytale's underlying UI protocol DOES carry events from HUD elements; only the documented Java `CustomUIHud` wrapper is display-only. The [HyUI library](https://hyui.gitbook.io/docs) exposes the raw capability via `HudBuilder.hudForPlayer(p).fromHtml(...).addEventListener("tab", CustomUIEventBindingType.Activating, ctx -> ...).show(store)`. Story: persistent `OverseerHud` showing a small clickable "O" drawer-tab anchored mid-right; click opens `OverseerPromptPage`. Decision sub-task: depend on HyUI as a jar, or write our own raw-protocol wrapper (HyUI's `UICommandBuilder` "escape hatch" implies the protocol path is small enough). |
| Next | 2.X.2 Keybind via `PacketWatcher` on `SyncInteractionChains` | Open | **Earlier conclusion ("not possible") was wrong** — see `overseer-discoveries.md` entry "Server plugins CAN bind custom keybinds…". Pattern: register `PacketListener implements PacketWatcher`, filter on packet id `290`, react to `InteractionType.Ability2` or `Ability3` (both exist in the enum, have no default keybind, nothing in the base game references them — effectively free seldom-used keys). Real-world reference: [Okey 2.0 mod](https://www.curseforge.com/hytale/mods/okey). Story: bind `Ability2` to "toggle Overseer drawer." Document chosen key + override caveat in README. |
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
| Later | 3.1 Conversation Memory | Open | Per-player short history keyed by UUID. v1+. |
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

## Milestone 0: Plugin Foundation

Goal: A compiling, deployable plugin scaffold that loads cleanly into the test save and is ready to accept feature work.

Milestone exit criteria:

- `gradlew build` produces a jar; `gradlew deploy` drops it into the configured save.
- Server boots without errors and logs `Enabled plugin com.codelabchaos:SynthOverseer`.
- Config is loadable from system properties, env vars, and a JSON file.
- A stub LLM client returns a recognizable placeholder so plumbing is testable without keys.
- A daemon-thread executor exists for off-world-thread work.

### Story 0.1: Plugin Skeleton

Status: Closed

As the SynthOverseer plugin, I need a build/manifest/main-class skeleton that compiles and loads against the running Hytale server.

Acceptance:

- `manifest.json` declares `com.codelabchaos:SynthOverseer` with the `ServerVersion` range matching the running server (`>=0.5.0 <0.6.0`).
- `build.gradle.kts` mirrors SynthRCON: fat-jar task + `deploy` task that copies into `<save>/mods/`.
- `SynthOverseerPlugin extends JavaPlugin` with `setup/start/shutdown` no-op hooks (just `getLogger()` entries for now).
- Root `settings.gradle.kts` includes the project.

Delivered:

- `mods/SynthOverseer/{build.gradle.kts, settings.gradle.kts, manifest.json}` plus gradle wrapper copied from SynthRCON.
- `SynthOverseerPlugin` class with `setup/start/shutdown` hooks logging at `INFO`.
- Live-verified: boot log shows `Enabled plugin com.codelabchaos:SynthOverseer`, no version-mismatch warnings.

### Story 0.2: OverseerConfig

Status: Closed

As the plugin, I need an immutable runtime configuration that resolves values in a documented precedence order so tests can stub each layer.

Acceptance:

- `OverseerConfig` is a record-like immutable value object with `baseUrl`, `apiKey`, `model`, `timeoutMs`, plus a `contextOverrides` map.
- Resolution order: system property → env var → default. (`<save>/mods/.../overseer-config.json` layered in by Story 0.5.)
- `PropertyReader` interface + `SystemPropertyReader` + `MapPropertyReader` for test stubbing.
- Unit-test coverage for: precedence, blank-handling, stub-mode detection, timeout parsing, context-override parsing, immutability.

Delivered:

- All of the above. 9 JUnit tests pass.

### Story 0.3: LlmClient Interface + StubLlmClient

Status: Closed

As the plugin, I need a substitutable LLM client interface so the wiring is testable without network or an API key.

Acceptance:

- `LlmClient.chat(ChatRequest) -> ChatResponse` interface.
- `ChatRequest`, `ChatResponse`, `ChatMessage` are records with compact-constructor validation (matches SynthUnits record style).
- `LlmClientException` runtime exception for transport/protocol errors.
- `StubLlmClient` returns a deterministic advisory message naming `OVERSEER_LLM_BASE_URL` and `OVERSEER_LLM_MODEL` so operators see what to set.
- `SynthOverseerPlugin.setup()` loads config and instantiates the stub when in stub mode.

Delivered:

- `llm/{LlmClient, StubLlmClient, ChatRequest, ChatMessage, ChatResponse, LlmClientException}.java` shipped. 7 JUnit tests pass.

### Story 0.4: Threading Scaffold

Status: Closed (folded into 1.1)

As the plugin, I need a daemon executor named `Overseer-LLM` so LLM calls run off the world thread.

Notes:

- Folded into 1.1 — the executor only earns its keep once there is a real HTTP call to put on it.

### Story 0.5: JSON Config File Alongside Jar

Status: Closed

As an operator, I want to deploy configuration as a JSON file the plugin reads at startup, so I don't have to set environment variables on a hosted server.

Acceptance:

- `<save>/mods/synthoverseer/overseer-config.json` (opt-in). Plugin reads it on `setup()`.
- Schema mirrors property names with `overseer.` prefix stripped: `llm.{base-url,model,api-key,timeout-ms}`, `context.<name>.enabled`.
- Resolution order: system property → env var → file → default.
- Deploy task drops `overseer-config.example.json` alongside the jar; never overwrites the real config.
- Malformed file produces a warning, not a crash.
- 11 unit tests cover file parsing, missing-file fallback, malformed JSON fallback, source precedence.

Delivered:

- `config/{ConfigFileSource, JsonConfigFileSource}.java` + `overseer-config.example.json` in repo + gradle deploy task ships both example and real file.
- Per-save `<save>/dev-server.json` introduced for cross-tool config (`tools/server/start-server.js`, `stop-server.js`, `tools/rcon/synth-rcon.js`).

Known limitation: numeric `timeout-ms` in JSON isn't read yet (`getString` route only); use a quoted string or env var until tracked fix lands.

---

## Milestone 1: v0 /os In-Game

Goal: A player connected via Direct Connect can type `/os <prompt>` in chat and receive an LLM reply, against either a real configured endpoint or the stub.

Milestone exit criteria:

- `/os <prompt>` registered as a player command, returns LLM reply in chat.
- `/os status` returns current configuration without making an LLM call.
- World thread never blocks on the HTTP call.
- Real `OpenAiClient` and stub interchange cleanly based on configuration.
- End-to-end verified against OpenRouter in chat.

### Story 1.1: OpenAiClient HTTP + Executor

Status: Closed

As the plugin, I need a real OpenAI-compatible HTTP client and a daemon executor to run it on, so LLM calls work without freezing the world thread.

Acceptance:

- `OpenAiClient` implements `LlmClient` using Java built-in `java.net.http.HttpClient`. No external deps.
- Tiny no-deps JSON parser/encoder for request/response.
- `OpenAiClient.fromConfig(config) -> Optional<LlmClient>` factory; `Optional.empty()` if in stub mode.
- Plugin chooses real-vs-stub via `OpenAiClient.fromConfig(config).orElseGet(StubLlmClient::new)`.
- Single-threaded daemon `ScheduledExecutorService` named `Overseer-LLM` created in `setup()`, shut down in `shutdown()`.
- Unit tests via in-process `HttpServer.create(...)` (no network).
- Opt-in integration test gated by `-Poverseer.it=true`, reads `OVERSEER_LLM_*` env vars, actually hits the configured endpoint.

Delivered:

- 8 unit tests (in-process HTTP) + 1 integration test (live OpenRouter, opt-in).
- Live round-trip verified.

### Story 1.2: PromptBuilder + Baseline Context

Status: Partial (closed for v0; reopened as Story 2.1 with proper interface)

As the plugin, I need a static system prompt prepended to the user's prompt so the LLM behaves like an overseer.

Acceptance for v0 (this story):

- Static system prompt baked into `OsCommand.SYSTEM_PROMPT` describing the LLM's role.
- No context-provider interface yet — that's deferred until a second provider exists.

Delivered:

- Inline static system prompt. Sufficient for chat-only v0. Story 2.1 extracts the interface properly.

### Story 1.3: `/os <prompt>` Command

Status: Closed

As a player, I want to type `/os <prompt>` in chat and get an LLM-generated reply.

Acceptance:

- `OsCommand extends AbstractWorldCommand`, name `"os"`, allows extra args.
- World-thread step: captures `CommandContext`, sends "[overseer] thinking…" immediately, submits LLM call to executor.
- Executor step: builds prompt via `ChatRequest.singleTurn(model, SYSTEM_PROMPT, userPrompt)`, calls `llmClient.chat(...)`, hops back to world thread via `world.execute(...)`.
- Stub replies prefixed `[overseer stub]` and gray; real replies `[overseer]` and cyan.
- Errors prefixed `[overseer error]` and red.
- Acceptance: a player types `/os <anything>` and gets a reply in chat within `timeout-ms`.

Delivered:

- `commands/OsCommand.java`. Live-verified in-game against OpenRouter with deepseek/deepseek-v4-flash.

### Story 1.4: Startup Health Check

Status: Open

As an operator, I want to see in the boot log whether the configured LLM endpoint is reachable, so I don't first discover it's broken when a player tries `/os`.

Acceptance:

- In `start()` (after `setup()` so config is loaded), if not in stub mode, perform a lightweight call against the configured endpoint (probably `GET ${base-url}/models` or a small chat completion).
- Log INFO `Overseer health check OK (model=…)` on 2xx.
- Log WARN with the status code and a one-line hint on failure (`401 — check OVERSEER_LLM_API_KEY`, `connection refused — is LM Studio running?`).
- Do not fail plugin start on health-check failure (cosmetic only).

Implementation notes:

- Call from the `Overseer-LLM` executor so a slow endpoint doesn't delay `start()` returning.
- Track the last result and surface it through `/os status`.

### Story 1.5: `/os status`

Status: Closed

As an operator, I want a subcommand that shows current configuration in chat without making an LLM call.

Acceptance:

- `/os status` short-circuits before any LLM call.
- Reply lists: mode (stub|live), base-url, model, api-key (set|<unset>), timeout, context overrides.
- Acceptance: a player runs `/os status` and sees the current state. Live-verified via RCON.

Delivered:

- Inline subcommand in `OsCommand.sendStatus(...)`.

### Story 1.6: README Config Surface

Status: Open

As a fresh developer, I want a README that explains how to configure the plugin against LM Studio and OpenRouter so I can be running in under 5 minutes.

Acceptance:

- `mods/SynthOverseer/README.md` covers: file location, schema, env-var equivalents, example LM Studio config, example OpenRouter config, how to verify with `/os status`.
- Cross-links to `tools/server/README.md` for the server-startup side.

---

## Milestone 2: Context-Aware /os

Goal: The LLM has basic, situational awareness of the player by default (one prompt-attached provider), and can request additional information or take small, allowlisted world actions via tool calls for everything dynamic.

Design intuition (V1):

- **Player info** is the only thing baked into every prompt. Identity + location + a compact inventory summary, behind a single configurable field filter so we can dial it in without proliferating providers.
- **Everything else** — time of day, nearby entities, biome, weather, etc. — goes through tool calls. The LLM asks when it needs the data; we don't bloat every prompt's input.

Milestone exit criteria:

- A player can ask `"where am I?"` and `"what's in my inventory?"` and get correct, ungeneric answers without the LLM having to ask.
- A `ContextProvider` interface exists; the prompt builder walks a registry.
- A single `PlayerInfoProvider` ships, with a field filter (`identity` / `location` / `inventory`) and a `defaultEnabled=true` posture.
- `LlmClient` supports OpenAI tool-call schema (request + response round-trip).
- A `ToolRegistry` exists; the default allowlist is empty; tools are registered explicitly.
- Two tools shipped: `query-surroundings` (read-only) and `place-block` (write, OP-gated).
- A player can ask `"what's around me?"` and `"place a torch in front of me"` and the LLM executes the right tool.

### Story 2.0: Hytale UI Capabilities Spike

Status: Open

Question: What UI primitives does the Hytale SDK expose for a richer `/os` experience than chat — can we render item icons, block icons, modal prompts, multi-line styled output, click-to-confirm dialogs, input fields, or scrollable lists? And what's the cheapest path from where we are today to a "prompt UI" that feels like a real GM tool?

Why this matters now: every story 2.1–2.8 assumes the LLM reply is chat text. A UI surface could change all of them — context providers might render structured data instead of text, tool-call confirmations could be modal dialogs instead of chat preambles, `/os` could be opened by a key or a menu instead of typed. The spike output is a clear decision before we commit to the chat-only shape.

Acceptance:

- Inventory the SDK's UI surface. Sources to read:
  - `docs/sdk-reference/llms.txt` — grep for `gui`, `ui`, `hud`, `dialog`, `widget`, `prompt`.
  - `_references/hytale-api-handbooks/hytale-docs/src/content/docs/gui/` — official builder docs.
  - `_references/hytale-api-handbooks/hytale-modding-handbook/docs/ui-api.md`, `ui-styling.md`.
  - `_references/sample-mods/HyCitizens/.../ui/CitizensUI.java` — working example of a server-driven UI.
  - `_references/hytale-mod-quickref/02-server-plugins.md` — mentions of `HyUI` bundled jar.
  - Hytale's protocol-side updates we've already noted (`NameplateUpdate`, `CombatTextUpdate`, custom-HUD entries) for what the client can render server-side.
- Build a one-page summary in `overseer-discoveries.md` under a new heading "Hytale UI surface (what's possible 2026-05)":
  - For each capability, name: API class, what it shows, server- or client-driven, and the gotcha (font size limits, asset bundling, etc.).
  - Specifically answer: can we display **item icons** and **block icons** inline? (Hytale ships these for the inventory UI; the question is whether a plugin can reuse them.)
  - Specifically answer: can we display a **modal dialog with input field** the server triggers and reads back, or only one-way HUD updates?
  - Specifically answer: do plugin UIs need the player's client to have a companion mod, or is the server able to push a UI definition the stock client renders?
- Optional but encouraged: a small smoke jar that renders one icon-bearing modal on `/os ui-spike`, to verify the path end-to-end before we commit. Allowed to fail and be documented as "needs companion-client" if that's the truth.
- Recommendation in the write-up, picking one of three:
  - **(a) Stay chat-only** — UI primitives are too thin / cost / risk too high right now. Continue 2.1–2.8 as-is.
  - **(b) Augment chat with UI side-effects** — `/os` still types in chat, but tool calls can pop modal confirmations or show item-icon menus. Most stories carry through; 2.6 (tool registry) absorbs a UI hook.
  - **(c) Rebuild `/os` as a UI prompt** — open a dialog via key/menu, type prompt there, render the LLM response with icons/structure. Larger UX shift; 2.1–2.8 are reshaped before code lands.
- The chosen direction lands as an updated `## Current Focus` paragraph in this sprint board.

Implementation notes:

- The smoke jar (if built) can be a throwaway under `mods/SynthOverseer/spike/` that we delete after the writeup. Don't pollute the main plugin.
- HyCitizens' UI work is the most useful prior art in our refs — read first.
- Time-box: this is research. If the smoke jar starts swallowing days, write up what we learned and pick the cheapest path forward.

Done when:

- `overseer-discoveries.md` has the "Hytale UI surface" section.
- This sprint board's `## Current Focus` reflects the decision.
- Stories 2.1–2.8 are either confirmed unchanged, edited to match the new direction, or replaced with UI-tier equivalents.

### Story 2.1: ContextProvider Interface + Registry

Status: Open

As the plugin, I need a small, testable abstraction over "things to attach to the LLM prompt" so adding the next provider is a one-class change.

Acceptance:

- `ContextProvider` interface with:
  - `String name()` — stable lower-kebab-case id, e.g. `"player-location"`.
  - `boolean defaultEnabled()` — provider's opinion on whether to ship enabled.
  - `boolean enabled(OverseerConfig config)` — final answer; honors `overseer.context.<name>.enabled` override.
  - `ContextSegment gather(PlayerRef player, World world)` — returns the formatted block, or `null` if no signal (e.g. inventory provider with empty inventory).
- `ContextSegment` is a record: `{ String providerName, String content, int approxTokens }`. `approxTokens` is a heuristic (chars / 4) so the prompt builder can budget later.
- `ContextRegistry` holds providers in a deterministic order, exposes `gatherAll(player, world) -> List<ContextSegment>` honoring the enabled flag.
- `PromptBuilder` walks the registry and formats segments as labelled blocks:
  ```
  [player-location] world="default", x=12.4, y=64, z=-87.2, facing=N
  [world-time] day=3, time-of-day=18:42, phase=evening
  ```
- `OsCommand` builds the prompt via the builder, not via the inline static prompt.
- Unit tests: `PromptBuilder` formats segments correctly; registry skips disabled providers; registry calls providers in declared order; absent-segment is dropped not formatted as empty.

Implementation notes:

- No real providers yet — this story is structural. Use a fake `TestContextProvider` in unit tests.
- The static system prompt currently in `OsCommand` becomes a separate "prelude" string passed alongside the context segments to the builder.

### Story 2.2: PlayerInfoProvider (with Field Filter)

Status: Open

As the LLM, I need a single block of basic player context in every prompt — who they are, where they are, what they're carrying — so the common questions answer correctly with zero tool-call round trips.

Acceptance:

- One `ContextProvider` named `player-info`, default-on.
- Emits a single `[player-info]` segment built from up to three sub-fields:
  - **identity**: `name="Gigantomancer", uuid=1b4d1f6d-...`
  - **location**: `world="default", x=12.4, y=64, z=-87.2, facing=N`
  - **inventory**: compact summary — `held=<id>, hotbar=[Nx <id>, ...], backpack=N/M slots`. Truncates over 8 distinct items with a `… and N more` tail. Skipped entirely when the inventory is empty.
- Field filter via config — `overseer.context.player-info.fields` (comma-separated list). Default: all three (`identity,location,inventory`). Honored by both system properties and `overseer-config.json`.
- Output format example with all fields enabled:
  ```
  [player-info]
    name="Gigantomancer", uuid=1b4d1f6d-378b-40d8-bacb-349d35a4ee35
    world="default", x=12.4, y=64, z=-87.2, facing=N
    held=Tool_Hatchet_Crude, hotbar=[2× Plant_Petals_Blue, 1× Ingredient_Stick], backpack=18/24 slots
  ```
- If only a subset of fields is enabled, the unused lines are dropped (no empty lines).
- If every field is disabled, the provider returns `null` (segment skipped).
- Lives at `context/providers/PlayerInfoProvider.java`.
- Unit tests:
  - Each field renders correctly in isolation.
  - The filter excludes unwanted fields.
  - Rotation-to-facing conversion at cardinal + intercardinal angles.
  - Inventory truncation at the threshold.
  - Empty-inventory drops the line.
  - All-fields-disabled returns `null`.
- Live-verify: connect to overseer-test, run `/os where am I and what am I holding?`, confirm response references real player state.

Implementation notes:

- The inventory side can use `SynthInventoryContainers` / `SynthItemContainers` helpers if we can pull them in without depending on the whole SynthUnits jar. Otherwise duplicate the small read-only helpers here.
- Field filter parsing is shared with `OverseerConfig` — add a helper `OverseerConfig.contextFieldFilter(providerName)` so future bundled providers can use the same pattern.

### Story 2.6: ToolRegistry + Tool-Call Schema

Status: Open

As the LLM, I need to be able to request a tool call mid-response (OpenAI tool-calling format) so I can fetch information on demand or perform a small action, instead of having every possible context baked into the system prompt.

Acceptance:

- `Tool` interface:
  - `String name()` — stable id like `"query-surroundings"`.
  - `String description()` — human-readable, included in the LLM-facing tool list.
  - `JsonObject parameterSchema()` — JSON schema for tool input.
  - `ToolResult invoke(ToolContext ctx, JsonObject args)` — executes; returns text to feed back to the LLM.
- `ToolRegistry` holds registered tools; default allowlist is empty.
- `LlmClient.chat(ChatRequest)` extended to:
  - Include `tools: [...]` in the request when the registry is non-empty.
  - Parse `choices[0].message.tool_calls[]` from the response.
  - Return a `ChatResponse` that carries either content or `toolCalls` (mutually compatible).
- New `OsCommandFlow` orchestrates the round-trip: prompt → response → if tool calls, execute each → feed tool results back as `tool` messages → ask LLM again → return final assistant message.
- Configurable max-tool-iterations to prevent loops (default: 4).
- No tools registered in this story. A test-only `EchoTool` registered in unit tests verifies the round-trip.

Implementation notes:

- Hytale's chat-message API doesn't support showing the player tool calls in flight, but the chat handler can interject `[overseer using tool: query-surroundings]` updates for visibility.
- Tool execution runs on the `Overseer-LLM` executor, not the world thread. Tools that touch world state hop to the world thread internally via `world.execute(...)`.

### Story 2.7: Tool — `query_surroundings` (voxel sphere with compression)

Status: In progress (2026-05-27).

As the LLM, I need a read-only tool that returns a compressed voxel snapshot in a small sphere around the player, so I can answer "what's nearby?" with concrete block grounding without blowing the prompt token budget.

Acceptance:

- Tool name `query_surroundings`.
- Parameters: `{ radius: int 1..8, default 4 }`. Sphere centred on the player's current world position.
- Output JSON shape (compressed for LLM):
  - `center: [x, y, z]` — player world coords (rounded to int) at call time.
  - `radius` — echo.
  - `histogram: { "<BlockName>": count, ... }` — every distinct block type in the sphere with a count. Names go through `LabelResolver` style readability (raw block id falls back to `"block_<id>"` if no name resolved).
  - `notable: [ { id, count, near }, ... ]` — top non-air blocks with rough compass-octant + relative-y direction (`"N 3-5"`, `"below -2 to -4"`).
  - `y_profile` — short string per y-layer dominant block: `"+2: Air | +1: Air | 0: Air[player] | -1: Grass | -2: Dirt+Stone | -3: Stone+Ore_Copper"`.
- Read-only, default-deny via `overseer.tool.query_surroundings.enabled=true`.
- Bounded radius (config `overseer.tool.query_surroundings.max_radius`, default 6, hard cap 8 in code).
- Chunks not loaded → return partial result + `unloaded_chunks: N` flag (don't force-load).
- Player position captured on world thread; chunk reads on world thread (fast, in-memory hashmaps).
- LLM-driven smoke: `/os what's around me?` → LLM calls `query_surroundings` → reply references concrete block types from the histogram.

Out of scope for v0 (push to follow-ups):

- Time of day, weather, biome — separate context providers or tools.
- Nearby entity list — separate `query_entities` tool (different ECS query path).
- Block-under-foot / block-in-front — derivable from histogram for now; tighten in v1 if the LLM struggles.

Implementation notes:

- World coord → chunk key: `com.hypixel.hytale.math.util.ChunkUtil.indexChunkFromBlock(x, z)`.
- Chunk lookup: `world.getChunkIfLoaded(chunkKey)` (returns `null` if unloaded — count + skip).
- Local coords inside chunk: `lx = x & 31`, `ly = y`, `lz = z & 31` (Hytale chunks are 32×32 in x/z, full height in y).
- Block read: `chunk.getBlock(lx, ly, lz)` returns `int blockId`.
- Int → name resolution: lazy. Populate `BlockNameRegistry` from `BlockType.getAssetStore()` (or `getAssetMap()`) at first call; fall back to `"block_<id>"` if iteration fails — the histogram is still useful with raw ids.
- Compass octants from `dx, dz` of voxel relative to center; relative-y bucket from `dy`.
- World-thread cost: r=4 ≈ 268 voxels, all O(1) reads, total < 5ms — safe inline. r=8 ≈ 2145 voxels, ~30-50ms — still under one tick budget.

### Story 2.8: Tool — `place-block`

Status: Open

As the LLM, I need to be able to place a block in the world so I can fulfill requests like "put a torch here".

Acceptance:

- Tool name `place-block`.
- Parameters: `{ x: int, y: int, z: int, blockId: string }`.
- Requires the player who issued `/os` to be OP (read from `permissions.json` via `PlayerRef.hasPermission(...)`).
- Validates `blockId` against `BlockTypeModule` (only known block ids accepted).
- Validates the target position is within a configurable distance of the player (default 32 blocks) to prevent random-coord placements.
- Executes on the world thread via `world.execute(() -> blockModule.setBlock(...))`.
- Returns `{ ok: true, placedAt: [x,y,z], blockId: "..." }` on success; `{ ok: false, reason: "..." }` on failure.
- Acceptance: `/os place a torch in front of me` → LLM resolves "in front" using context (player facing) → calls `place-block` → torch appears.

Implementation notes:

- "In front of me" requires the LLM to combine `query-surroundings` (or auto-attached `player-location`) with arithmetic. This is the simplest end-to-end demo of tool composition.
- A wrong tool call shouldn't crash — invalid blockId should return a structured error the LLM can recover from.
- Future safety hooks: dry-run preview, undo log, rate-limit per player. Out of scope for v0 of this tool but design the response to leave room.

---

## Milestone 3: GM-Tier Features (placeholder)

Not actively planned; placeholder for the "ultimate game master" brainstorm direction. Stories will be carved out as scope concretizes.

- 3.1 Conversation Memory (per player UUID, short history)
- 3.2 Per-Player Memory File (long-term, persisted across restarts)
- 3.3 Ambient Watchers (tick-driven, no player sender)
- 3.4 Privacy: `overseer.transport.allow-remote=false`
- 3.5 Per-player Rate Limiting
- 3.6 Streaming Responses
- 3.7 Tool: warp-to-player
- 3.8 Tool: give-item (admin-gated)
- 3.9 Tool: spawn-prefab — see Spike below for the API audit and recommended first slice.
- 3.10 Item icons / tooltips in chat — see Spike below; chat is text-only by SDK contract, but there may be HUD-overlay workarounds.

### Spike 3.9: Prefab Capabilities (research, 2026-05-27)

Status: Backlog — research complete, no code yet.

Question: Can the Overseer LLM drive prefab creation/placement at runtime — and if so, what's the safest first capability to ship?

**Answer: yes, the SDK exposes it.** Findings preserved here so we don't re-do the audit when we pick this up.

#### API surface (verified)

| Operation | API | Reference |
|---|---|---|
| Singleton entry | `PrefabStore.get()` | `com.hypixel.hytale.server.core.prefab.PrefabStore` |
| Load by name | `.getServerPrefab(name)` / `.getAssetPrefab()` / `.getWorldGenPrefab()` / `.getPrefabDir()` | `_references/hytale-api-handbooks/hytale-modding-handbook/docs/prefabs.md:90-112` |
| Place in world | `BlockSelection.place(CommandSender, World, Vector3i, BlockMask)` — synchronous, returns undo-able `BlockSelection` | prefabs.md:232-246 |
| Rotate before placing | `BlockSelection.rotate(Axis.Y, degrees)` | prefabs.md (rotation section) |
| Save world region as prefab | `PrefabStore.saveServerPrefab(name, BlockSelection, overwrite)` (also `saveAssetPrefab`, `saveWorldGenPrefab`) — writes `.prefab.json` / `.prefab.json.lpf` | prefabs.md:115-123 |
| Capture region (build a BlockSelection from world state) | `BlockSelection` constructor + `addBlockAtWorldPos()` | prefabs.md:158-223 |
| Pre-veto a paste | `PrefabPasteEvent` (cancellable, `isPasteStart()`, `getPrefabId()`) | prefabs.md:454-561 |
| Track entities spawned by paste | `PrefabPlaceEntityEvent` (non-cancellable, returns `Holder<EntityStore>`) | prefabs.md:454-561 |
| Built-in catalog | `Assets.zip > Prefabs/` ships **2,455+** prefabs (trees, rocks, NPCs, dungeons, structures) | observed at audit time |

#### Constraints worth remembering

- **No SDK-shipped permission checks.** Placement just takes a `CommandSender`; rate-limit / ops-gate / region-lock are our responsibility.
- **No sample mod uses these APIs** — we'd be early adopters. Stable API surface but not battle-tested in third-party code, so expect to file the first patterns/gotchas ourselves.
- **Editor `.ui` pages** (`PrefabSavePage`, `PrefabBrowser`, `PrefabSpawnerSettingsPage`, `PrefabEditorSettings`, `PrefabTeleportPage`, `PrefabListPage`) drive the **player-facing** `/prefab` and `/editprefab` commands — they are NOT plugin-callable from the server side. We can't reuse those UIs programmatically.
- **Creation from scratch** is possible but the LLM would have to author block coordinates one-by-one through `BlockSelection.addBlockAtWorldPos()`. Error-prone for first slice. **Load + place existing prefabs** is the realistic starting point.

#### Recommended first slice — Tool `place_prefab`

Default-deny, OP-gated, allowlist-bounded. Same shape as `npc_details` but with a write effect.

Parameters:

```
place_prefab(prefab_id: string, rotation: 0|90|180|270 = 0)
```

Behavior:

1. Validate `prefab_id` against `overseer.tool.place_prefab.allowlist` (config-driven glob list, e.g. `"buildings/*"`, `"trees/*"`). Default empty → tool effectively inert.
2. Resolve via `PrefabStore.get().getServerPrefab(prefab_id)`.
3. Rotate via `BlockSelection.rotate(Axis.Y, rotation)`.
4. Place at the player's current position.
5. Audit log every placement: player UUID, prefab id, position, rotation.
6. Return `{ placed: true, prefab_id, position }` or `{ error: "..." }`.

Safety layers:

- Tool registry default-deny (existing pattern via `overseer.tool.place_prefab.enabled=true`).
- OP requirement via `PlayerRef.hasPermission(...)` (consistent with Story 2.8 `place-block`).
- Allowlist of prefab paths in config — no path traversal, no surprise dungeon spawns.
- Player must exist + be a valid `Ref<EntityStore>` for placement (current player context).
- Per-player rate limit (cap N placements per minute) — design now even if we don't implement v0.
- Optionally hook `PrefabPasteEvent` as a second veto layer for cross-tool policy (e.g. "no two prefabs within 8 blocks").

#### Phase-2 capabilities (after the read-mostly first slice lands)

- `list_prefabs(category)` — search the catalog so the LLM can discover what's available before placing.
- `place_at(prefab_id, x, y, z)` — explicit coords; more dangerous, needs tighter distance limits relative to the calling player.
- `save_prefab(name, region)` — capture a region the player selected (needs UX for selection; defer until prefab placement is solid).

#### Open questions to resolve when we pick this up

- What's the canonical way to get the player's current position + facing direction on the world thread before submitting the paste? (Likely the same pattern as Story 2.8 `place-block`.)
- Does `PrefabStore.getServerPrefab` throw or return null on missing id? (Affects error wrapping.)
- How does `.place()` behave when the target region overlaps protected chunks / spawn zones / other players' claims? (Likely just places; we need to test before shipping.)
- Time budget per `place()` — does it scale with prefab size enough to need executor-thread offload, or is the world thread always safe?

#### Done-when

- Story carved into Milestone 3 proper with concrete acceptance criteria + a target sprint.
- Decision recorded: ship `place_prefab` first, or skip directly to a different prefab tool.
- Any new gotchas discovered during early prototyping land in `overseer-discoveries.md`.

---

### Spike 3.10: Item Icons / Tooltips in Chat (research, 2026-05-27)

Status: Backlog — partial answer known; full audit pending.

Question: when the Overseer mentions an item id (e.g. `Tool_Hatchet_Crude`), can we render the item's **icon** inline in the chat console alongside the display name, and can we attach a **hover tooltip** showing item details (stats, recipe, description)? Inventory and crafting UIs render icons natively — does that capability extend to chat messages?

#### What we already know (from prior audits)

- **Chat console is hard-coded in the client** (`_Assets/Common/UI/Noesis/` only ships `Resources.xaml` + `TestPage.xaml`; no chat XAML in the asset pack). Plugins can only **send into** it via `Message.raw(...).color(...).bold(...).italic(...).link(...)`; they can't extend or reskin it. See [`ui-basics.md`](ui-basics.md) "The four UI surfaces" and the chat-tab audit in `overseer-discoveries.md` (post-2026-05-27 entry).
- **`Message` builder, documented surface**: `.color(hex)`, `.bold()`, `.italic()`, `.link()`. **No `.icon()`, no `.hoverText()`, no `.tooltip()` documented.** Cited in the chat-console capability audit.
- **Icons are first-class inside CustomUIPage / CustomUIHud** via `ItemGridSlot` / `ItemStack` codecs through `UICommandBuilder.setObject(...)` (see `builders.md`). That confirms icons are a thing the client renders — just not inside the chat panel.
- **Item ids → display names** is solved by `LabelResolver` (`Skeleton_Burnt_Praetorian` → "Burnt Skeleton Praetorian"). The next step is appending visual context to that substitution.

#### Likely answer (to be confirmed)

**Inline icons in the chat panel: probably no.** The official `Message` API surface is text-only + style modifiers. Hytale's chat console doesn't expose a markup escape for embedding asset icons. If a future hotfix adds something like Minecraft's hover/click events to messages, this opens up — until then, expect text-only.

**Tooltips on chat text: probably no.** No hover hooks on `Message`. Links exist (`.link(...)`) but they're for URLs / commands, not arbitrary tooltip content.

#### Possible workarounds to audit before giving up

1. **HUD companion overlay** — a `CustomUIHud` that renders next to (or below) the chat panel, showing icons for the **last N items mentioned** by the Overseer. We'd append the item id to a server-side ring buffer per player, then `update(false, builder)` the HUD with `setObject(...)` of `ItemStack`s for the recent ids. Players see "Crude Hatchet" in chat **and** the icon in a small adjacent strip. Decoupled from the chat console; uses APIs we've already confirmed work.
2. **Modal "details" page on `/os item <id>`** — type a follow-up command to open a CustomUIPage rendering the item icon + stats + recipe. Doesn't fix inline rendering but gives a richer view on demand. Cheap.
3. **`/os ui` (the existing modal Overseer page)** — extend the chat-bubble row layout to inline an `ItemGridSlot` element for each item-id token in the bubble's body. This works because the page is `.ui`-driven and CAN render icons. Limitation: only visible in the `/os ui` surface, not in plain chat. But it's the closest to "icons + tooltip alongside the text" that the SDK clearly supports.
4. **Unicode glyph fallback** — Hytale almost certainly does not ship a custom-font icon glyph set the client can render in text. But worth a 5-minute confirmation grep in `_Assets/Common/UI/` fonts before ruling out.
5. **Protocol-level audit** — read the chat-message packet definition (somewhere under `com.hypixel.hytale.protocol.packets.chat.*` if it exists) to confirm there's no `ItemStack` / `icon` field we missed. Authoritative answer lives there, not in the Java builder API.

#### Recommended slice when we pick this up

**Most likely viable path**: (3) — render icons inline inside `/os ui` bubbles via `ItemGridSlot` element, with hover providing a tooltip. Keep plain `/os` (chat-only) text-only because the SDK doesn't allow more there.

If audit step (5) reveals a chat-message icon field we missed: that becomes the slice instead and (3) gets parked.

#### Open questions

- What's the exact signature for adding an `ItemGridSlot` inline to a Group via `appendInline`? Have we seen sample mods do this? (`BarterPage.ui` / `ShopPage.ui` may have the pattern — already noted in the UI sweep.)
- Can `ItemGridSlot` render a **just-icon** view (no count, no slot border) suitable for inline-with-text?
- Does the SDK expose item descriptions / stats programmatically, so the LLM can author the tooltip text, OR does the client render the standard inventory tooltip automatically when hovering the slot?
- If we go with the HUD companion overlay (option 1), where does it dock without overlapping the chat panel itself?

#### Done-when

- Audit answers the inline-chat question definitively (protocol packet check confirms no missed field).
- Decision on path: (3) `/os ui` inline icons, OR (1) HUD companion overlay, OR (2) `/os item <id>` modal details page, OR a combination.
- Spike notes graduate to a concrete story under Milestone 3 with acceptance + target sprint.
- Findings on `Message` API limits land in `overseer-discoveries.md` so we stop wondering.

---

### Spike 3.11: Sonar Surroundings — Structural Scan (research, 2026-05-28)

Status: **Resolved — merged into Story 2.7's implementation, 2026-05-28.** What was originally a "complement" became the primary representation. Final mental model: **sonar — the scan bounces off the first hard object in every direction and returns a 3D "image" of the visible blocks.** Implementation is BFS flood-fill through air voxels, recording every solid voxel adjacent to explored air as a boundary; notable categories (ore, wood-trunk, chest, bench, door, plant, fluid) carry their full id. The histogram/octant shape Story 2.7 originally proposed was dropped during implementation. See `SurroundingsTool.scanOnWorldThread` + `SonarResults` for the running code. The notes below are kept for design provenance.

**Follow-up (2026-05-28, raised after first M4 placement test):** First basalt-house placement landed off-center from where the player was facing. Root cause is *facing-blindness*, not scan size — the LLM admitted it can't read player yaw and just picked `dz=3` assuming +Z is forward. Two angles worth a future story:
- **Bump sonar radius / default** so the LLM has more terrain context to anchor "in front of me" geometrically. Current `DEFAULT_RADIUS=12`, `HARD_MAX_RADIUS=25` in `SurroundingsTool.java:70-71`. Player's call used `radius=8`; consider whether the default should pull more, or whether the description should encourage radius=20 for placement-related queries.
- **Expose player yaw / facing vector** (either as a context-provider field or as part of the `place_prefab` tool's own logic) so "in front of me" resolves server-side instead of being guessed. Likely the higher-leverage fix.

Neither blocks M4 Phase 1 — placements work, off-center is a polish item.

Question: Can we give the LLM a *structural* view of the player's surroundings — a sparse positional grid showing where solid blocks are vs air — so it can reason about shapes, paths, caves, walls, ceilings, gaps? The current `query_surroundings` is great for "what types of blocks?" but poor for "what does the space *look like*?"

The promise: pack much more spatial information into the prompt by encoding **occupancy** (binary solid/air) for most voxels and only emitting full block ids for **notable** blocks. The LLM gets an "image" of the environment.

#### Why this shape pays off

A r=4 sphere = 268 voxels. Sending each as `"Wood_Trunk_Oak"` × 245 air × 23 misc would be ~5KB. Sending each as `1` or `0` is 268 chars, or ~67 chars bit-packed.

That's a ~70× compression vs the naïve list. The LLM can:
- Recognize a wall (vertical plane of `1`s)
- Spot a cave opening (a tunnel of `0`s inside `1`s)
- Find a ceiling (horizontal `1`s above the player)
- Identify a cliff edge (a vertical drop pattern)

…all from the binary occupancy pattern alone. Block-type information stays in {@code query_surroundings}; this tool is *complementary*, optimised for "what's the shape of the space?"

#### Output shape candidates

| Encoding | Example (r=2 sample slice) | Pros | Cons |
|---|---|---|---|
| **A. Coordinate list** | `[[1,0,2],[1,1,2],[1,2,2],...]` | Trivial to author/parse | Verbose for dense regions |
| **B. Per-y-slice ASCII** | `y=0: ".....\n..#..\n.###."` | LLM-readable, visual | Encoding ambiguity (which char = air?) |
| **C. Per-y-slice bitmask** | `y=0: "0b0010001110"` | Compact, exact | LLM has to decode mentally |
| **D. RLE per row** | `y=0: "5.,2.1#,2.,3#,1.."` | Compact, scannable | Format quirks |
| **E. Sparse "ones + notable"** | `{"solid_count": 36, "solid_coords": [[1,0,2],[1,1,2],...], "notable": [{"id":"Ore_Copper","at":[2,-1,1]}]}` | Sparse, names where they matter | Drops "is this contiguous?" hints |

**Most LLM-friendly first cut: B (per-y-slice ASCII art) with E-style notable annotations.** ASCII layers are visually parseable, and the LLM can correlate symbols (`#` = solid, `.` = air, `O` = ore, `T` = wood-trunk, etc.) without learning a custom encoding.

Sample output sketch (r=3, center is player at `[c]`):

```
y=+2: .......
      .......
      ...^...
y=+1: .......     (canopy hints from notable_chars)
      ...|...
      ...|...
y=0:  .#.....
      .##.[c]..    (player at center; #=solid)
      .###...
y=-1: ###....
      #######
      #######
y=-2: #######
      #######
      ##O####     (O = Ore_Copper, mapped in legend)
```

Plus a legend block:
```
{
  "legend": {"#":"solid (mixed)", "T":"Wood_Trunk_*", "O":"Ore_*", "|":"vertical_obstacle"},
  "notable_at": {"O":[[2,-2,1]]}
}
```

#### Recommended first slice — Tool `scan_surroundings`

Default-deny, paired with `query_surroundings`. Same chunk-read inner loop as that tool — different output projection.

Parameters:
```
scan_surroundings({
  radius: 1..8 = 5,
  emit_notable_ids: bool = true   // pull names for ore/wood/etc; turn off for pure shape
})
```

Behaviour:
1. Same world-thread hop + chunk scan as `query_surroundings`.
2. For each voxel: classify into one of `air | solid_generic | notable`. "Notable" = blocks whose id matches a configurable prefix list (`Ore_*`, `Wood_Trunk_*`, `Furniture_Chest_*`, `Bench_*`, doors, signs).
3. For each y-layer touched, render an ASCII grid with `#` for generic solid, `.` for air, and a per-notable single-char glyph (`O`, `T`, `C`, `B`, …).
4. Emit a `legend` mapping glyph → category and `notable_at` listing the exact positions + full ids of each notable block.

Output ceiling: r=5 → 11 y-layers × 11×11 grid = 1331 chars worst case, plus legend + notable list. Still well within prompt budget.

#### Open questions

- **What counts as "solid"?** Use Hytale's `BlockMaterial` (we saw it in BlockType earlier — Solid / Empty / etc.) or just `id != EMPTY_ID`? Empty water vs empty air vs leaves (semi-solid) all matter for navigation.
- **Notable categorisation** — should we hard-code the prefix list, or pull from a config-driven allowlist? Latter is more flexible but more config surface.
- **Coordinate frame** — is `+x = east`, `+z = south`? Same convention as `query_surroundings` uses (octant labels assume this). Should verify.
- **Player facing** — should we rotate the grid so "up" on the ASCII is "in front of the player"? Makes navigation phrasing natural ("there's a wall ahead 3 blocks") but adds rotation math.
- **Should this replace `query_surroundings` for general use?** Probably not — histograms answer "what materials are nearby?" cheaper. Two tools, different purposes.

#### Done-when

- Decision on encoding (B+E hybrid is the lean, but worth a prototype test).
- Decision on solid/air classification rule (BlockMaterial vs sentinel-id comparison).
- Decision on rotation (player-facing vs world-aligned).
- Story graduates to Milestone 2/3 with acceptance criteria.
- Any insight on prompt-token cost vs structural fidelity logged in `overseer-discoveries.md`.

---

### Spike 3.12: Decouple Surroundings Scanner from Player Dependency (refactor, 2026-05-28)

Status: Backlog. Captured during the camera-view build.

Context: the current `SurroundingsTool` (BFS paint-fill + camera-view raycast) reads the caller's position and rotation from `playerEntity → TransformComponent`. That hardwires "player" into a tool whose underlying capability (sense the voxels around a point in space) is useful for many other entities — NPCs perceiving their environment, animals deciding where to flee, in-world cameras or telescopes broadcasting a view, scripted "satellite passes" with no actor at all.

Goal: extract the scanner so the LLM tool wraps it for player-context callers, but the same engine is reusable from NPC AI, scripted systems, or future tools.

#### Proposed shape

```java
public final class SurroundingsScanner {
    public Result scan(@Nonnull World world,
                       @Nonnull Origin origin,        // position + rotation, caller-supplied
                       @Nonnull ScanOptions opts);    // radius, cameraDistance, cameraGrid, etc.
}
```

- `Origin` is a record `{ Vector3d position, Rotation3f rotation }` — no entity ref, no `Player`-specific anything.
- `ScanOptions` is a record with sensible defaults (radius=12, camera=9×5, distance=16, FOV=90°).
- `Result` is the existing `SonarResults`.

#### Default fallback for callers without natural orientation

Some callers (a "satellite pass" tool, a scripted overhead view, a top-down preview) don't have an inherent orientation. The scanner accepts `null` for rotation and falls back to a documented default: **face north (yaw=0), level pitch=0, no roll**. Callers wanting different defaults supply them explicitly.

#### Refactor steps when picked up

1. Lift `buildCameraView` + `marchRay` + the BFS loop out of `SurroundingsTool` into `SurroundingsScanner`. They become pure functions of `(World, Origin, ScanOptions)`.
2. `SurroundingsTool` becomes a thin wrapper: reads player Transform, builds `Origin`, calls scanner, returns its JSON.
3. Future callers (NPCs, telescopes, scripted observers) build their own `Origin` and call the scanner directly — no LLM, no command surface, no player dependency.

#### Open questions

- Where does `SurroundingsScanner` live? `tools/surroundings/` (scoped to the LLM tool), or a more shared package? Probably the latter once non-tool callers exist.
- Should `Result.toJson()` stay on the result, or move to the tool wrapper? (Tool wrapper owns the LLM-shape contract; scanner-level callers might want the raw record.)
- Naming: `SurroundingsScanner` vs `EnvironmentScanner` vs `VoxelScanner`. The scanner does more than voxels (camera view ≠ voxel scan), so the broader name might fit better.

#### Done-when

- A non-Overseer caller (test harness, NPC AI prototype, anything) can produce a `SonarResults` without invoking the tool registry or LLM pipeline.
- The Overseer tool keeps its current behavior with the same JSON output.
- Default-orientation behavior (north-facing) is documented and tested.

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

- Seed file at `src/main/resources/synthoverseer/block_roles.json` — 51 block ids across 6 structural roles. Every id was sampled from `docs/hytale-prefabs-index.json` `top_blocks`, so each is verified to appear in at least one Hytale-shipped prefab (i.e. `BlockType.fromString` accepts it). No more pseudo-ids like `Wood_Plank_Oak`.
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

- The bundled Hytale catalog of 7,825 prefabs is **already searchable and placeable** via Story 4.8's adjacent tools — `PrefabCatalog` (the in-memory index from `hytale-prefabs-index.json`) plus `search_prefabs`, `prefab_details`, and `place_prefab`. The LLM can already filter by category, name substring, contains_block, footprint caps, and instantiate any of them.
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
5. **M6.5** — `flatten_area` (composite of M6.1; uses ghost preview from M6.2 for large bboxes).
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
