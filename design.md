# Overseer — Design Draft

Status: design draft, not committed to sprint. Created 2026-05-26.

An in-game "overseer" / gamemaster plugin that lets a player ask an LLM about world state and (eventually) request world-changing actions, via a `/os <prompt>` chat command. Targets any OpenAI-compatible API endpoint (LM Studio local, OpenRouter, OpenCode Go, llama.cpp servers, etc.) configured at runtime.

Plugin id: `com.codelabchaos:SynthOverseer`. Lives at `mods/SynthOverseer/` alongside `SynthUnits` and `SynthRCON`. Java package `com.codelabchaos.synthoverseer`; main class `SynthOverseerPlugin`. Chat command is `/os` (kept short).

## Why a Java plugin, not a sidecar

The first instinct was a Node sidecar that drives the server via [SynthRCON](../SynthRCON/README.md). Rejected because the use case requires in-game player chat as both input (the `/os` command) and output (replies addressed to that specific player). RCON-from-outside cannot bind to a server-registered chat command, cannot resolve "the player who issued the command" as a `PlayerRef`, and cannot post a chat message back to a specific player. Those three constraints force the integration in-process.

The sidecar pattern is still the right shape for **ambient** work that doesn't need a player sender — village management, scheduled audits, error-detection bots. Out of scope for v0; revisit when needed.

## Target prompts (sanity check for the design)

The two prompts the user wants to support drive scope:

- `/os how many monsters are around me?` — needs player position + nearby-entity scan, conversational reply
- `/os where did I misplace the stack of wheat at?` — needs inventory + recent-action history, possibly a "tool-call" to scan nearby containers

Both must be answered without blocking the world thread or freezing the player's client.

## v0 scope (chat-only MVP)

- `/os <prompt>` registered as a player command
- Minimal auto-attached context (player position + world time)
- One-shot prompt → LLM → chat reply (no conversation memory)
- Stub responder when no LLM endpoint is configured, so the plumbing is testable without an external service
- No tool calls. No world mutation. Reply is chat text only.

## v1+ scope (deferred, but designed-for)

- Tool-call dispatch with explicit allowlist (`give-item`, `teleport`, `spawn-synth`, `query-nearby`, etc.)
- Conversation memory per player UUID
- Modular context providers (toggled via config) — inventory, nearby entities, recent chat, synth state, biome, weather
- Ambient mode (village management, error-detection watchers) — likely a `Watcher` registry inside the same plugin, ticked off the scheduled executor
- Per-player rate limiting and a global cost cap
- Streaming responses (LLM tokens incrementally rendered as chat message edits) — only worth doing once we have streaming-capable transport in `LlmClient`

## File layout

```
mods/SynthOverseer/
  build.gradle.kts
  manifest.json
  src/
    main/
      java/com/ccnef/synthoverseer/
        SynthOverseerPlugin.java           # lifecycle, registers /os, owns LlmClient + ContextRegistry
        commands/
          OsCommand.java                   # /os <prompt> — schedules LLM call off world thread
        context/
          ContextProvider.java             # interface: name(), enabled(config), gather(player, world) → ContextSegment
          ContextSegment.java              # { providerName, content, tokenEstimate }
          ContextRegistry.java             # ordered list, honours `overseer.context.<name>.enabled`
          providers/
            PlayerLocationProvider.java    # ships on
            WorldTimeProvider.java         # ships on
            # v1+: NearbyEntitiesProvider, InventoryProvider, RecentChatProvider, SynthStateProvider
        llm/
          LlmClient.java                   # interface: chat(ChatRequest) → ChatResponse
          OpenAiClient.java                # OpenAI-compatible HTTP (built-in HttpClient, no deps)
          StubLlmClient.java               # default when no endpoint configured; canned echo reply
          PromptBuilder.java               # system prompt + context segments → ChatRequest
          ChatRequest.java
          ChatResponse.java
        config/
          OverseerConfig.java              # system props + env vars; honours per-provider toggles
        tools/                             # v1+ — empty in v0
          ToolRegistry.java                # future: allowlisted tool dispatch
    test/
      java/com/ccnef/synthoverseer/
        # JUnit 5 (already in repo build): PromptBuilder, ContextRegistry, StubLlmClient tests
```

## Threading model

The world thread cannot block on a remote HTTP call. Pattern matches `SynthUnitsPlugin`'s scheduled executor:

```java
@Override
protected void setup() {
    instance = this;
    config = OverseerConfig.load();
    contextRegistry = new ContextRegistry(config);
    llmClient = OpenAiClient.fromConfig(config).orElseGet(StubLlmClient::new);
    executor = Executors.newSingleThreadScheduledExecutor(r -> {
        Thread t = new Thread(r, "Overseer-LLM");
        t.setDaemon(true);
        return t;
    });
    getCommandRegistry().registerCommand(new OsCommand(this));
}
```

`OsCommand.execute()`:
1. Captures the sender's `Ref<EntityStore>` (null for non-player senders).
2. Sends an immediate "thinking…" message to the player.
3. Hands off to `plugin.pipeline().send(...)` and returns. The pipeline owns the rest.

Errors (HTTP failure, parsing failure, stub-without-config) post a clear failure message to the same player on the world thread — guaranteed by `PromptPipeline`'s contract that the completion callback always lands world-thread.

### PromptPipeline (Story 2.Y)

One class — `llm/PromptPipeline.java` — owns the end-to-end LLM round-trip so the two player-facing surfaces (`OsCommand` for `/os <prompt>` and `OverseerPromptPage` for `/os ui`) don't reimplement the threading/error/build dance. Caller just provides system prompt, user prompt, optional player ref, store, world, and a completion callback:

```java
plugin.pipeline().send(SYSTEM_PROMPT, userPrompt, senderRef, store, world,
    (response, error) -> {
        if (error != null) { /* show error */ }
        else { /* show response.content() */ }
    });
```

Sequence (one call):

```
caller (world thread)         Overseer-LLM thread             OpenRouter / LM-Studio
─────────────────────────────────────────────────────────────────────────────────────
plugin.pipeline().send() ─┐
  PromptBuilder.build()   │  ← gathers live context here (world thread)
    ContextRegistry.gather()
    ContextProvider.gather() per provider
    PromptTemplate.render()
  executor.submit(task) ──┼──► task.run()
                          │     LlmClient.chat(req) ──HTTP──► /chat/completions
                          │                          ◄──HTTP── 200 OK + body
                          │     world.execute(λ) ──┐
                          │                        │
completion.onComplete() ◄─┘ ◄──────────────────────┘  ← world-thread hop
```

This is the seam Story 2.Y carves out so M3+ work (streaming, tool calls, conversation memory, rate limiting) extends the pipeline alone, never the caller surfaces. See `src/main/java/.../llm/package-info.java` for the full extension-point map.

## Context providers

The interface stays small so adding providers stays cheap:

```java
public interface ContextProvider {
    String name();                                          // e.g. "player-location"
    boolean enabled(OverseerConfig config);                 // checks overseer.context.<name>.enabled
    ContextSegment gather(PlayerRef player, World world);   // null if no signal
}
```

`PromptBuilder` walks the registry, gathers segments, formats each into the system prompt as a labelled block:

```
[player-location] world="default", x=12.4, y=64, z=-87.2, facing=N
[world-time] time-of-day=18:42, phase=evening
```

This keeps prompts small in v0 and gives the future LLM tool-call layer named handles to refer to ("re-fetch nearby-entities").

## LLM client and configuration

`LlmClient` is an interface so the stub and the real client are interchangeable for testing.

`OpenAiClient` uses Java's built-in `java.net.http.HttpClient`. Request body is the standard OpenAI chat-completions shape; reply parses `choices[0].message.content`. No SDK dependency.

Config sourced via system properties first, then env vars, then defaults:

| Property | Env var | Default | Notes |
|---|---|---|---|
| `overseer.llm.base-url` | `OVERSEER_LLM_BASE_URL` | *(unset → stub)* | e.g. `http://localhost:1234/v1` (LM Studio), `https://openrouter.ai/api/v1` |
| `overseer.llm.api-key` | `OVERSEER_LLM_API_KEY` | *(unset → empty header)* | Required for hosted providers. |
| `overseer.llm.model` | `OVERSEER_LLM_MODEL` | *(unset → stub)* | Provider-specific model id. |
| `overseer.llm.timeout-ms` | `OVERSEER_LLM_TIMEOUT_MS` | `30000` | HTTP read timeout. |
| `overseer.context.<name>.enabled` | — | `true` for v0 providers | Per-provider toggle. |

If `base-url` or `model` is unset, the plugin loads `StubLlmClient` and `OsCommand` replies: *"Overseer is in stub mode. Set `OVERSEER_LLM_BASE_URL` and `OVERSEER_LLM_MODEL` to enable real responses."* This keeps the plugin shippable in CI and dev without secrets.

## Open questions / things to revisit before v1

- **Privacy.** Player chat and inventory shipping to a remote API is sensitive in the general case. Local LM Studio sidesteps; OpenRouter/OpenCode does not. A `overseer.transport.allow-remote=false` switch that hard-fails any non-localhost `base-url` would be cheap insurance.
- **Cost.** No rate limit in v0. A single player can run the bill up. Token-budget per player per hour is a small add but worth costing in early.
- **Tool-call safety.** v1's tool registry should be opt-in per tool, not opt-out. Default-allowlist is empty; ops explicitly adds `give-item`, `teleport`, etc.
- **Conversation memory.** Per-player short history is cheap; per-world long-term memory of "the overseer knows things about this world" is the interesting hard problem. Keep it out of v0.
- **Ambient mode and village management.** Same plugin, but the ambient watchers are a different code path (no `PlayerRef`, runs on a tick schedule, posts to broadcast or to specific players via lookup). Don't graft onto `OsCommand`; introduce a `Watcher` interface alongside `ContextProvider` when the time comes.

## Why not lift this into SynthUnits

Could fold Overseer into the SynthUnits jar. Reasons not to:
- Different concern: Overseer is a *player-tooling/admin* layer, SynthUnits is an *NPC simulation* layer. The plugin manifest's identity matters when reasoning about dependencies and toggles.
- Shipping SynthUnits to a server that doesn't want LLM integration would force them to disable a chunk of code they didn't ask for.
- The two plugins will likely want to *depend on* each other (Overseer queries SynthUnits state via the optional-dependency pattern from `02-server-plugins.md`), not be one jar.
