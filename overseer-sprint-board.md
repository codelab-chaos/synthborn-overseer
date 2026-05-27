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

Build/deploy follows the SynthRCON pattern: `gradlew build` then `gradlew deploy` into `synth-test-01/mods/`. Server-version pin in `build.gradle.kts` should match the rest of the repo (`com.hypixel.hytale:Server:0.5.1`).

## Work Queue

| Lane | Story | Status | Notes |
|---|---|---:|---|
| Now | 0.1 Plugin Skeleton | Open | `manifest.json` (Group `com.ccnef`, Name `SynthOverseer` — reconcile with `design.md` which currently says `Overseer`), `build.gradle.kts` mirroring SynthRCON, `OverseerPlugin extends JavaPlugin` with `setup/start/shutdown` no-ops. Acceptance: `gradlew build` produces a jar; `gradlew deploy` drops it into the test save; server boots without errors and logs `Enabled plugin com.ccnef:SynthOverseer`. |
| Now | 0.2 OverseerConfig | Open | Read system properties first, then env vars, then defaults. Fields per `design.md` table: `base-url`, `api-key`, `model`, `timeout-ms`, plus `context.<name>.enabled` map. Static `OverseerConfig.load()` returns an immutable record. Unit test with a thin `PropertyReader` seam so we can stub `System.getProperty`/`getenv`. |
| Now | 0.3 LlmClient Interface + StubLlmClient | Open | Interface `chat(ChatRequest) → ChatResponse`. `StubLlmClient` is loaded when `base-url` or `model` is unset; returns the canned message from `design.md` line 142. `OverseerPlugin.setup()` picks the client via `OpenAiClient.fromConfig(config).orElseGet(StubLlmClient::new)`. Unit test for stub behavior. |
| Now | 0.4 Threading Scaffold | Open | Single-thread `ScheduledExecutorService` named `Overseer-LLM` created in `setup()`, shut down in `shutdown()`. Daemon thread so it doesn't block JVM exit. Verified by submitting a no-op task on plugin start and confirming it runs without freezing world tick. |
| Next | 1.1 OpenAiClient HTTP | Open | Java built-in `java.net.http.HttpClient`. POST `${base-url}/chat/completions` with the standard OpenAI body shape. Parse `choices[0].message.content`. Honour `timeout-ms`. Surface HTTP non-2xx and network errors as `LlmClientException` with the upstream message preserved. Unit test against a stub HTTP server (e.g., `HttpServer.create(...)`). |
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
