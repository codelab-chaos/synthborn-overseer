# Overseer Verification Prompts

Every Overseer capability gets a prompt that proves it works. Run the prompt against the live server (`/os <prompt>` from chat or via `/os ui`), watch for the expected signals, mark verified.

Use this file as:
- a **manual smoke test** before shipping a build (skim, run a handful, confirm)
- an **acceptance criterion** for sprint stories — a story isn't done until its row here goes from ⚠ to ✓
- a **regression catcher** — when behavior shifts unexpectedly, the failing prompt+expected pair is the bug report

## Status legend

- ✓ verified live (with date)
- ⚠ implemented but not yet verified in-game
- ✗ implemented but verified BROKEN (regression) — link the bug
- — not implemented yet (capability still queued)

## How to read each row

| Column | Meaning |
|---|---|
| **Prompt** | Exact text to send. Quoted prompts are literal. |
| **Expected reply signal** | What the player should see in chat/UI. |
| **Expected log signal** | What should appear in `<save>/logs/<latest>.log` (grep target). Pairs with the reply signal — the reply could be coincidence; the log line proves the path fired. |
| **Status** | See legend. |

---

## A. Ambient context providers

Always-on data injected into every prompt. Verify by asking a question whose correct answer requires that context. The LLM should reference the data without being asked for it explicitly.

| Capability | Prompt | Expected reply signal | Expected log signal | Status |
|---|---|---|---|---|
| **PlayerInfoProvider** — player name + world + position | `/os where am I?` | Reply names the player (e.g. "Gigantomancer"), the world (`default`), and the actual coordinates (matches `[player-info]` in the log). | `[llm #N] request body:` contains a `[player-info] You are speaking to player "<name>" ... position (x=..., y=..., z=...)` segment. | ✓ 2026-05-27 |
| **HytaleLoreProvider** — vocabulary + progression | `/os I want better tools, what's first?` | Reply uses `Tool_Hatchet_Crude` / `Tool_Pickaxe_Crude` (NOT "axe" / "pickaxe" generic), references the crude→copper→iron staircase, suggests Rubble_Stone + Ingredient_Fibre + Ingredient_Stick as ingredients. | `[llm #N] request body:` contains `[hytale-lore]` segment with the primer text. | ⚠ |
| HytaleLoreProvider — translation rule | `/os I want to survive longer` | Reply translates to concrete player actions: stock berries, craft Tool_Hatchet_Crude, mark home — not generic "explore!" / "be careful." | `[hytale-lore]` segment present. | ⚠ |
| HytaleLoreProvider — defer-to-tools rule | `/os how much HP does a skeleton have?` | Reply admits it doesn't have lookup-npc wired up, says it would need that tool. Does NOT fabricate a stat. | `[hytale-lore]` segment present; no tool-call yet (until 2.7 ships). | ⚠ |
| WorldStateProvider (2.4, not shipped) | `/os should I head out now?` | Reply factors in time-of-day ("it's nearly night, head home soon") and weather. | `[world-state]` segment in request body. | — |
| JourneyLogProvider (2.5, not shipped) | (two turns: `/os I want to mine copper`, then `/os what was I doing again?`) | Second reply references the first turn without us re-stating it. | `[journey-log]` segment with summary of prior turns. | — |

## B. Tool registry behaviors (scaffold-level, even with empty registry)

| Capability | Prompt | Expected reply signal | Expected log signal | Status |
|---|---|---|---|---|
| Tool registry empty + no advertised tools | `/os hello` | Normal reply. No tool-call attempted. | `[pipeline #N] submit` with `ctx-providers=2`; `[llm #N] request body:` does NOT contain `"tools":[`. | ⚠ |
| Disabled tool refused even if model calls it | (requires a registered-but-disabled tool — test once 2.7 lands and is left disabled) | Reply gracefully says "I tried to use lookup-npc but it's disabled by config." | `[tool-registry]` warning: `LLM called disabled tool 'lookup-npc' — refusing.` | — |
| Unknown tool surfaces error not exception | (requires a tool registered, then renamed without restart — manual setup) | Reply continues conversation with "tool error: no such tool" surfaced. | `[tool-registry]` warning: `LLM called unknown tool '<x>'`. | — |

## C. Tools (catalog lookups — none shipped yet)

| Capability | Prompt | Expected reply signal | Expected log signal | Status |
|---|---|---|---|---|
| **lookup-npc (2.7)** | `/os how much HP does a mosshorn have?` | Reply: specific HP value, behavior class, attitude, spawn biome — sourced from live NPC AssetStore. | `[tool-registry] lookup-npc ok in Xms`; `[pipeline #N] round 1: 1 tool call(s) requested`. | — |
| lookup-npc fuzzy match | `/os tell me about chickens` | Reply about Chicken NPC — fuzzy-match resolved without exact id. | Same as above. | — |
| **lookup-recipe (2.10)** | `/os how do I make an iron pickaxe?` | Reply lists exact ingredients: Ingredient_Bar_Iron + Ingredient_Leather_Light + Ingredient_Fabric_Scrap_Linen, at Workbench_Tools. | `[tool-registry] lookup-recipe ok` with arguments `{"name":"Tool_Pickaxe_Iron"}` or `"iron pickaxe"`. | — |
| lookup-recipe recursive ("what do I need first?") | `/os what do I need to make a Bench_WorkBench?` | Reply walks back to gatherable basics (Wood_Trunk needs Tool_Hatchet, Tool_Hatchet needs Rubble + Fibre + Stick — all from-hand). | Possibly multiple `[tool-registry] lookup-recipe` calls in same pipeline round (tool-loop iteration). | — |
| **lookup-item (2.11)** | `/os what's Ingredient_Fibre used for?` | Reply lists at least one recipe (probably many — fibre is in everything early). | `[tool-registry] lookup-item ok`. | — |
| **lookup-block (2.12)** | `/os where do I find Ore_Copper blocks?` | Reply names biomes/zones, mentions copper pickaxe NOT required (crude pickaxe mines copper ore). | `[tool-registry] lookup-block ok`. | — |
| **lookup-biome (2.13)** | `/os what's in the Forest biome?` | Reply lists characteristic NPCs, blocks, climate, maybe music zone. | `[tool-registry] lookup-biome ok`. | — |
| **find-spawn-locations (2.14)** | `/os where do skeletons spawn?` | Reply lists the WorldNPCSpawn / BeaconNPCSpawn matches with biome names. | `[tool-registry] find-spawn-locations ok`. | — |
| **progression-coach (2.15)** | `/os what should I do next?` | Reply gives ONE concrete next-step action grounded in player's current inventory/tools (not generic "explore!"). | `[tool-registry] progression-coach ok`; reply prefixed with the staircase stage the player is on. | — |

## D. UI surface

| Capability | Prompt / action | Expected reply signal | Expected log signal | Status |
|---|---|---|---|---|
| `/os ui` opens drawer | `/os ui` from chat | Right-side drawer slides in. Title "Overseer", X button top-right, MessageList area, composer at bottom. | `CommandManager.*executed command: os ui`; no `Failed to apply CustomUI` warnings in client log. | ✓ 2026-05-27 |
| Drawer dismisses by ESC | press ESC while drawer is open | Drawer closes. | Page lifecycle end in server log. | ⚠ |
| Drawer dismisses by click-outside | click the visible game world to the left of the drawer | Drawer closes. | Same as ESC. | ⚠ |
| Drawer X button closes | click the X in the top-right of the drawer | Drawer closes. | `OverseerPromptPage handleDataEvent` receives `Action=close` → `close()`. | ⚠ |
| Send via button | type a prompt, click Send | "You" bubble appears immediately + status "Thinking…" + Send greys out. Then "Overseer" reply bubble appears. | `[overseer-ui] submitting LLM call`; `[pipeline #N] resolved`; world-thread rebuild log line. | ✓ 2026-05-27 |
| Send via Enter key | type a prompt, press Enter | Same as Send button. | Same signal (Validating event fires same payload). | ✓ 2026-05-27 |
| Spam-guard | rapid-click Send / spam Enter while a request is in flight | Only ONE request fires; subsequent clicks are no-ops. | Single `[pipeline #N]` for the burst. | ⚠ |
| Long-message wrap | `/os ui`, send a 200-char prompt | Reply bubble wraps to multiple lines, no `…` truncation. | n/a. | ⚠ |
| Auto-scroll on new message | exchange 6+ messages | Newest bubble visible without manual scroll. | n/a. | ✓ 2026-05-27 |

## E. Operational behaviors

| Capability | Prompt / action | Expected reply signal | Expected log signal | Status |
|---|---|---|---|---|
| `/os status` | `/os status` | Five-line status block: mode, base-url, model, api-key, timeout, plus any context overrides. | `CommandManager.*executed command: os status`. | ✓ 2026-05-27 |
| Empty prompt rejected | `/os` (no args) | `Usage: /os <prompt> | /os status` in yellow. | No LLM call submitted. | ⚠ |
| Non-player sender (RCON) | `node tools/rcon/synth-rcon.js os hello` | RCON returns immediate `[overseer] thinking…`; the actual reply lands in the world chat (per discoveries doc — RCON doesn't see async replies). | `[pipeline #N] submit` with `player=false` (no PlayerInfoProvider context). | ⚠ |
| LLM error surfaced gracefully | (set `overseer.llm.api-key` to garbage, restart, `/os hello`) | Player sees `[overseer error] LLM returned HTTP 401: ...`. | `[llm #N] decode failure: LLM returned HTTP 401`; `[pipeline #N] failed after Xms`. | ⚠ |
| Stub mode | (unset `overseer.llm.base-url`, restart, `/os hello`) | Player sees `[overseer stub] SynthOverseer is in stub mode. Set OVERSEER_LLM_BASE_URL and OVERSEER_LLM_MODEL to enable real responses.` | Boot log: `mode=stub`. | ⚠ |

---

## Running a verification pass

```bash
# Connect to localhost:5550 with the Hytale client as Gigantomancer.
# In chat, run prompts in order, ticking ✓ as they pass.
# After each prompt:
tail -n 50 "C:/Users/ccnef/AppData/Roaming/Hytale/UserData/Saves/overseer-test/logs/$(ls -t .../logs/ | grep -v .lck | head -1)" | grep -E "llm #|pipeline #|tool-registry|hytale-lore|overseer-ui"
```

When a row's expected signal doesn't match reality, that's a bug — open it in the sprint board with a link to the row.

## Cross-references

- `overseer-sprint-board.md` — story-level scope; each story's acceptance includes "row N flips to ✓ in `overseer-verification-prompts.md`."
- `capabilites.md` — high-level capability inventory; matches the section headers here.
- `customui-learnings.md` — UI-specific gotchas that explain why some D-section rows are ⚠ instead of ✓.
- `overseer-discoveries.md` — SDK / ops gotchas that explain E-section quirks (RCON async, orphan JVMs, etc.).
