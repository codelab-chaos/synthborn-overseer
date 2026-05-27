# SynthOverseer Sprint Board

This file is the living backlog, progress board, and completed-story log for SynthOverseer. It is driven by `capabilites.md`, which is the superset capability inventory.

Update this file in place as capabilities are added, changed, started, blocked, completed, or intentionally dropped. Closed stories stay here with notes so project memory remains attached to the work.

Read `design.md` before working on a story. It is authoritative for architecture, threading, config shape, and what is intentionally deferred to v1+. Sprint stories must align with that scope.

**Independence rule:** SynthOverseer does NOT depend on SynthNPCs in v0. No synth-aware stories until v1+. Cross-plugin integration is explicitly out of current scope.

## Status Legend

- `Open` — not started
- `In Progress` — implementation started
- `Blocked` — waiting on API research, design choice, or dependency
- `Closed` — shipped or intentionally dropped

## Current Focus

Current sprint focus: **Milestone 0: Plugin Foundation**

The plugin doesn't exist yet — no jar, no command, no LLM wire. M0 ships a compiling plugin that loads into the test save and can register a placeholder `/os`. M1 then layers in the real LLM client and the four user-facing capabilities listed in `capabilites.md`.

Build/deploy uses **`overseer-test/mods/`** as the SynthOverseer dev save (`gradlew build` then `gradlew deploy`). This is intentionally separate from the team's `synthtest-02` save (which hosts the other crew's SynthNPCs work) so the two streams can advance in parallel. Server-version pin in `build.gradle.kts` is `com.hypixel.hytale:Server:0.5.1`.

## Work Queue

| Lane | Story | Status | Notes |
|---|---|---:|---|
| Done | 0.1 Plugin Skeleton | Closed | Manifest `com.ccnef:SynthOverseer`, Java pkg `com.ccnef.synthoverseer`, main `SynthOverseerPlugin`, command `/os` (registered in story 1.3). `design.md` reconciled. Root `settings.gradle.kts` includes the project. Live-verified: server log shows `Enabled plugin com.ccnef:SynthOverseer`, no version-mismatch warnings. |
| Done | 0.2 OverseerConfig | Closed | Immutable `OverseerConfig` with system-property → env-var → default resolution. `PropertyReader` interface + `SystemPropertyReader` + `MapPropertyReader` test seam. 9 JUnit tests cover precedence, blank-handling, stub-mode detection, timeout parsing, context-override parsing, and result immutability. Context overrides accept system properties only in v0 (env-var → property-name mapping for dashed names left to v1+). |
| Done | 0.3 LlmClient Interface + StubLlmClient | Closed | `LlmClient` interface, `ChatRequest`/`ChatResponse`/`ChatMessage` records with compact-ctor validation (matches SynthNPCs record style), `LlmClientException`, `StubLlmClient` returning the advisory message naming the env vars to set. `SynthOverseerPlugin.setup()` now loads config and instantiates stub (real `OpenAiClient.fromConfig(...)` selection lands with 1.1). 7 JUnit tests pass: deterministic stub reply, env-var hints in message, ChatRequest factory, ChatRequest validation (blank model, empty messages, temperature range, non-positive maxTokens), defensive copy of messages, stub response factory. |
| Done | 0.4 Threading Scaffold | Closed | Folded into 1.1 (executor only earns its keep once there's a real HTTP call to put on it). |
| Done | 1.1 OpenAiClient HTTP + Executor | Closed | Java built-in `HttpClient`, tiny no-deps JSON parser (`Json.java`), `OpenAiClient.fromConfig(...) → Optional<LlmClient>` factory, `Overseer-LLM` daemon scheduled executor in setup/shutdown. Plugin auto-selects real-vs-stub. 8 unit tests via in-process `HttpServer.create(...)` (no network). Opt-in integration test `OpenAiClientIntegrationTest` gated by `-Poverseer.it=true` + `OVERSEER_LLM_*` env vars. Node smoke script still pending — moved to a follow-up. |
| Now | 0.5 JSON config file alongside jar | Closed | `ConfigFileSource` interface + `JsonConfigFileSource` (no-deps JSON reader). Resolution order: system prop → env → file → default. Plugin reads `<save>/mods/overseer-config.json` (opt-in) via `getFile().getParent()`. Deploy task drops `overseer-config.example.json` alongside the jar; never overwrites the real config. 11 tests cover file parsing, missing-file fallback, malformed JSON fallback, and source precedence. Known limitation: numeric `timeout-ms` in JSON isn't read yet (`getString` route only); use a quoted string or env var. Tracked. |
| Next | T Node smoke script under tools/overseer/ | Open | `tools/overseer/smoke-test.js` — Node CLI that hits the configured OpenAI-compatible endpoint with a one-shot prompt and prints the response. Mirrors the synth-rcon.js pattern. Reads `OVERSEER_LLM_*` env vars. Pre-flight tool for fast iteration without gradle. |
| Next | 1.2 PromptBuilder + Baseline Context Providers | Open | `ContextProvider` interface (`name()`, `enabled(config)`, `gather(player, world) → ContextSegment`), `ContextRegistry` ordered list honouring `overseer.context.<name>.enabled`. Ship `PlayerLocationProvider` and `WorldTimeProvider` enabled by default. `PromptBuilder` walks the registry and formats segments as labelled blocks (see `design.md` lines 119–122). Unit tests for both providers and the builder output. |
| Next | 1.3 `/os <prompt>` Command — capability: prompt → LLM → inline reply | Open | `OsCommand` registered via `getCommandRegistry()`. World-thread step: capture `PlayerRef`, send immediate "thinking…" reply, submit LLM call to executor. Executor step: build prompt, call `llmClient.chat(...)`, on completion schedule `world.execute(...)` to post the reply (or a clear failure message) to the same player. Stub-mode replies must be obviously distinguishable from real replies. Acceptance: `/os hello` from in-game chat returns a reply in chat within `timeout-ms`. |
| Next | 1.4 Startup Health Check — capability: log LLM connection at boot | Open | In `start()` (not `setup()` — runs after all plugins are up), if not in stub mode, call `GET ${base-url}/models` with the configured API key. Log INFO on 2xx, WARN with the status and a hint on failure. Do not fail plugin start on health-check failure. Acceptance: log shows either `Overseer health check OK (model=…)` or `Overseer health check FAILED: …` at boot. |
| Next | 1.5 `/os status` — capability: show LLM system status in chat | Open | Subcommand parsed by `OsCommand` (so `/os status` doesn't go to the LLM). Reply lines: mode (stub/live), base-url, model, last health-check result + timestamp, list of enabled context providers. Plain text, one chat message. Acceptance: a player runs `/os status` and sees current configuration. |
| Next | 1.6 Config Surface Documented — capability: configurable | Open | `mods/SynthOverseer/README.md` explains the config surface (system properties vs env vars), an example LM Studio setup, an example OpenRouter setup, the stub-mode default, and how to verify with `/os status`. Acceptance: a fresh reader can configure the plugin against either provider in under 5 minutes from the README alone. |
| Later | 2.1 Tool-call Dispatch | Open | Allowlist-driven `ToolRegistry`. Default empty — ops explicitly registers each callable. Re-read `design.md` v1+ scope and "Open questions" before scoping this story. Depends on 1.3 stabilizing first. |
| Later | 2.2 Conversation Memory | Open | Per-player short history keyed by UUID. `Map<UUID, Deque<ChatMessage>>` capped by message count. Append to prompt as a `[history]` context segment. |
| Later | 2.3 Additional Context Providers | Open | `NearbyEntitiesProvider`, `InventoryProvider`, `RecentChatProvider`. Each ships off-by-default and is toggled by `overseer.context.<name>.enabled`. Build one at a time as real prompts demand more grounding. |
| Later | 2.4 Ambient Watchers | Open | `Watcher` interface alongside `ContextProvider`. Tick-driven, no `PlayerRef` sender. Broadcast or lookup-targeted output. v1+. |
| Later | 2.5 Privacy: `overseer.transport.allow-remote=false` | Open | Hard-fail any non-localhost `base-url` when this switch is set. Cheap to add now; valuable before any deployment that mixes local LLMs and remote providers. Ship before v2.1 unblocks tool calls. |
| Later | 2.6 Per-player Rate Limiting | Open | Token-budget per player per hour, configurable per role (player vs operator). Reject `/os` calls over budget with a clear chat message. |
| Later | 2.7 Streaming Responses | Open | LLM tokens streamed and rendered as chat message edits. Requires `LlmClient` to expose a streaming variant. SDK support for editing-in-place messages needs verification before scoping. |

## Capability Board

One row per capability in `capabilites.md`. Add rows when capabilites grows.

| Capability | Owning story | Status |
|---|---|---|
| OpenAI interface configurable | 0.2 OverseerConfig + 1.6 Config Surface Documented | Open |
| Startup health-check connection logged | 1.4 Startup Health Check | Open |
| `/os status` shows LLM system status in chat | 1.5 `/os status` | Open |
| `/os {prompt}` → LLM → inline chat reply | 1.3 `/os <prompt>` Command | Open |
