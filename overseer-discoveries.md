# SynthOverseer Mod Development Discoveries

This file records important resolutions and gotchas hit while building SynthOverseer — things that weren't obvious from the design docs, required a spike to confirm, or cost an unreasonable amount of debugging time.

Use this for *reusable, lasting* lessons about Hytale modding, the SDK, the toolchain, plugin interop, or our own conventions. Not for sprint progress (that lives in `overseer-sprint-board.md`) and not for product specs (that's `design.md` + `capabilites.md`).

Mirrors `mods/SynthUnits/mod-dev-discoveries.md` in spirit — see that file for SDK-level findings from the synth side.

---

## `PrefabStore.getAssetPrefab(id)` needs the `.prefab.json` suffix and throws on miss

**Symptom**: `place_prefab` returned `{"error":"prefab '<id>' not found in asset store or server-saved catalog"}` for every catalog id the LLM tried — including ids confirmed to exist in `hytale-prefabs-index.json`. No further detail in the server log.

**Root cause**: Two things compounding —

1. `PrefabStore.getAssetPrefab(name)` and `getServerPrefab(name)` are both `@Nonnull` and **throw `PrefabLoadException` when the file is missing** (not null). The official handbook (`_references/hytale-api-handbooks/hytale-docs/src/content/docs/modding/content/prefabs.md`) shows the canonical call as `store.getAssetPrefab("buildings/tower.prefab.json")` — the path **includes** the `.prefab.json` suffix.
2. Our `normaliseId()` was doing the opposite — stripping `.prefab.json` to match the bare ids the catalog index emits. So every lookup hit the API with a path the asset loader could not resolve, then `tryLookup` swallowed the throw at `Level.FINE` (invisible at default log level), and the LLM saw a generic "not found".

**Fix** (committed in `PlacePrefabTool.normaliseId`): always *append* `.prefab.json` if absent, never strip. Also widened `resolvePrefab` to try `getAssetPrefab → getAssetPrefabFromAnyPack → getServerPrefab` in order, and bumped the catch logging to `WARNING` with the failing lookup name + thrown message so future "not found" cases are diagnosable from a single log grep.

**Rule of thumb**: when wrapping a Hytale SDK lookup, prefer logging the throw at `WARNING` until the call is well-understood. Silent `FINE` hides exactly the signal you need.

---

## Dev server port map (parallel saves)

- **overseer-test → game 5550, RCON 25577** (this mod's stream)
- **synthtest-02 → game 5520, RCON 25576** (SynthUnits crew)

Authoritative source is each save's `dev-server.json`. Repo CLI tools read it automatically; direct `curl` / `Get-NetUDPEndpoint` calls during debugging must target the right port for the save you mean.

---

## `stop-server.js` only signals SynthRCON — orphan JVMs survive

**Symptom**: `node tools/server/stop-server.js` reports `Stop dispatched.` but the JVM does not actually exit. `start-server.js --background` then either refuses (port-busy guard) or starts a second JVM that fails to bind `0.0.0.0:5550` and silently falls back to `::1:5550` only. Client connects to `localhost:5550` and routes via IPv4 to the **old** JVM — which is still running the **previous** jar. Result: any "I redeployed and restarted" change appears not to take effect; the same crash recurs against a server you think is gone.

**Diagnostic** (PowerShell):
```powershell
Get-NetUDPEndpoint -LocalPort 5550 | Format-Table LocalAddress,OwningProcess
```
Two rows with different `OwningProcess` values = two JVMs sharing the port. The one bound to `0.0.0.0` is the one clients reach.

**Root cause**: `stop-server.js` POSTs `/stop` to SynthRCON's HTTP endpoint and returns as soon as the request is acknowledged. SynthRCON dispatches the shutdown command into the world queue, but the JVM's overall shutdown is not awaited; if anything in the shutdown sequence stalls (or if SynthRCON itself shut down before triggering full JVM exit), the QUIC transport and other modules can keep running with no RCON to receive a follow-up stop.

**Resolution** (when this happens):
1. `powershell.exe -NoProfile -Command "Get-NetUDPEndpoint -LocalPort 5550 | Format-Table LocalAddress,OwningProcess"` — find the orphan PID(s).
2. **Confirm the PID belongs to overseer-test** by checking the `<save>/logs/` directory it writes to (newest log open by that PID). Do **not** kill blindly: parallel work on `synthtest-02` runs a *separate* dedicated server JVM whose PID may also appear in `Get-Process java` listings.
3. `powershell.exe -NoProfile -Command "Stop-Process -Id <pid> -Force"`.
4. Re-run `start-server.js --background` cleanly.

**Prevention**:
- After `stop-server.js`, verify with `Get-NetUDPEndpoint -LocalPort 5550` that the port is fully released before assuming the JVM died. If a row remains, the JVM is still up regardless of what RCON reported.
- A future enhancement to `stop-server.js`: after dispatching the stop, poll `Get-NetUDPEndpoint`/the SynthRCON health endpoint until the JVM is gone, with a fallback `Stop-Process -Force` if it overruns a deadline. Track separately.
- **Never kill all `java.exe` PIDs at once.** Two concurrent dev streams (overseer-test on 5550/25577, synthtest-02 on 5520/25576) regularly coexist; killing the wrong PID destroys the other crew's session.

---

## Data-source principle: prefer live runtime reads over bundled snapshots

**Rule**: if Hytale already loaded the data at boot, our plugin should reach for the live copy, not ship a static bundle of it. Bundling has two costs we keep paying:

1. **Version drift** — when Hytale ships a patch that changes item/NPC stats or labels, our bundle is stale until we rebuild the jar.
2. **Mod blindness** — modded items / NPCs / lang strings appear in Hytale's runtime asset store but NEVER in our bundle. We become structurally unable to answer questions about them.

**Reach-for-live techniques we've confirmed work**:

- **NPC catalog**: subscribe to `AllNPCsLoadedEvent`. `event.getLoadedNPCs()` gives an `Int2ObjectMap<BuilderInfo>` of everything Hytale just loaded, including mod-added entries. Each `BuilderInfo.getPath()` points at the source JSON on disk — read on demand. (Shipped 2026-05-28 in `NpcSearchIndex` + `NpcDetailReader`.)

**Reach-for-live techniques worth implementing**:

- **Lang strings (`server.lang`)**: discover the Hytale install path at runtime (env, JVM args, or walk from a known asset's path) and read `Server/Languages/<locale>/server.lang` directly. Mod lang files live in mod packs; same I18nModule loads them — find the union. This replaces the current bundled `en-US-items.properties` used by `LabelResolver`.
- **Recipes / Items / Blocks**: each has an analogous "loaded" event or asset-store accessor. Map the same pattern when those tools land.

**Known compromises (live as of 2026-05-28)**:

- `en-US-items.properties` is still bundled. Defensible for v0 because items are referenced in nearly every LLM reply and the bundle is small (3696 entries, ~50KB), but it has the drift+mod problem and should be replaced with a runtime-discovered lang read.

**Anti-pattern (don't do this)**: bundling a snapshot of the asset tree just because parsing the live tree is slightly more code. The architectural cost compounds — every new tool that bundles becomes another bundle to maintain.

---

## UI SDK — see `customui-learnings.md`

All UI-specific findings live in [`customui-learnings.md`](customui-learnings.md), including the running-log retractions for things that turned out *not* to be the binary the official Java docs implied. That file is also where input-handling lessons that pair with the UI live (e.g. binding a custom hotkey to open a drawer, since the packet pattern is inseparable from the UI use case in practice).

Touch `customui-learnings.md` for anything Custom UI / HUD / input-event shaped; leave this file for the rest of the SDK and ops surface.

---

## SynthRCON's `BufferedCommandSender` must override `getUsername()` (server 0.5.1+)

**Symptom**: every command sent via SynthRCON throws `java.lang.AbstractMethodError: SynthRCONPlugin$BufferedCommandSender does not define or inherit an implementation of the resolved method 'abstract java.lang.String getUsername()' of interface CommandSender`. The HTTP response is `500 {"ok":false,"messages":[]}` with no diagnostic.

**Root cause**: Hytale 0.5.x added an abstract `getUsername()` to `com.hypixel.hytale.server.core.command.system.CommandSender`. Any custom `CommandSender` implementation (such as our `BufferedCommandSender`) must implement it. Stale `.jar` files compiled before this method was added load fine — but crash the moment `CommandManager.handleCommand(sender, ...)` is invoked.

**Resolution**: rebuild SynthRCON from current source (the source already has `getUsername()` returning `"SynthRCON"`). The bug was always a stale-jar issue, not a missing fix. **When you see this error, do a fresh `gradlew :SynthRCON:deploy` before debugging further.**

**Prevention**: when bumping the server SDK version pinned by `compileOnly`, redeploy every dependent plugin jar — old jars compiled against earlier SDKs can survive class loading but break at first call.

---

## AssetModule scans every entry under `mods/`, including subdirectories

**Symptom**: log spam at every boot:
```
[AssetModule|P] Skipping pack at <name>: missing or invalid manifest.json
```

**Root cause**: `AssetModule` walks `<save>/mods/` and probes every entry (file *or* directory) as a potential asset pack. Anything without a valid `manifest.json` at its root produces a `WARN`. We initially moved SynthOverseer's config files into a `synthoverseer/` subdir hoping that would hide them — it didn't. The scanner sees the subdir, opens it, finds no `manifest.json`, and warns.

**Resolution**: functionally harmless — config still loads, plugin still works. The warning is cosmetic. Two real options to silence it:
- Stop putting config files in `<save>/mods/` entirely; pick a sibling location like `<save>/synthoverseer/` (outside the mods tree). The plugin can resolve `getFile().getParent().getParent().resolve("synthoverseer/...")`.
- Drop a minimal `manifest.json` stub into our config subdir so the scanner stops warning. Feels hacky.

For now we live with the warning. Tracked.

**Prevention**: don't park non-jar deployment artifacts under `mods/` — choose a sibling save-level directory.

---

## SynthRCON can trigger commands but cannot see async replies

**Symptom**: `node tools/rcon/synth-rcon.js os ping` returns immediately with only `[overseer] thinking…` in `messages` — never the LLM reply. The reply does eventually post (visible in chat for connected players), but RCON is gone by then.

**Root cause**: `BufferedCommandSender` buffers `sendMessage` calls during the *synchronous* execution of `CommandManager.handleCommand`. SynthRCON's HTTP handler waits up to `COMMAND_TIMEOUT` (5 seconds in the current code) and returns the buffered messages. Our `OsCommand.execute()` runs on the world thread, captures the context, posts `"thinking…"`, then *submits the LLM call to a separate executor*. The synchronous window ends immediately. The LLM call's eventual `context.sendMessage(...)` writes to a buffer no HTTP request is reading anymore.

**Resolution**: this is a real limitation of the SynthRCON-driven validation path for async commands. Workarounds:
- **In-game test** — connect via client, run `/os ping` in chat; the player sees both messages naturally.
- **Pure-Java integration test** — `OpenAiClientIntegrationTest` already exercises the LLM round-trip without going through the command pipeline. Use it for "does the LLM work" checks; don't try to validate that via SynthRCON.
- **Future SynthRCON enhancement** — `/command` could accept an `?await=<ms>` parameter and re-poll the buffered sender for new messages until either the buffer settles or the timeout fires. Not in scope for v0.

**Prevention**: design synchronous commands for RCON-driven validation. Async commands need a different validation surface.

---

## Distinct saves are the cleanest way to run parallel servers on one box

**Symptom**: two crews stepped on each other when SynthOverseer's gradle deploy targeted `synth-test-01` while SynthUnits/SynthRCON targeted `synthtest-02` — neither side saw the latest of the other's jar. Worse, the same machine ran two `java.exe` HytaleServer processes both trying to bind `5520` / `25576`.

**Root cause**: a Hytale save dir is the unit of "server instance" — config, world, mod jars, logs all live inside one save. A plugin's gradle `modsDir` default determines which save receives that plugin. Without coordination, two plugin authors silently target two saves.

**Resolution**: pick a single canonical save per crew/stream and document it. For us:
- `overseer-test` → SynthOverseer dev (this stream)
- `synthtest-02` → SynthUnits dev (other crew)

`tools/server/start-server.js` defaults to `overseer-test`. SynthOverseer's gradle defaults to `overseer-test/mods`. SynthRCON's default still points at `synthtest-02` (it's shared infrastructure); we deploy it to `overseer-test` via `-PmodsDir=...` override.

**Prevention**: any new plugin should add `<plugin-name>-discoveries.md` and an explicit "canonical save" call-out so the deploy target isn't surprising.

---

## Running two HytaleServers on one machine requires non-default ports for BOTH game and SynthRCON

**Symptom**: starting a second server fails with `EADDRINUSE` on `5520` (game / QUIC) or `25576` (SynthRCON HTTP).

**Resolution**: pass `--bind 0.0.0.0:5550` for the second server's game port, **and** set `SYNTH_RCON_PORT=25577` (env var) or `-Dsynthrcon.port=25577` (system property) for the second SynthRCON. Our CLI tools (`synth-rcon.js`, `stop-server.js`) read `SYNTH_RCON_PORT` so they automatically follow.

For SynthOverseer's overseer-test, `tools/server/start-server.js` defaults to bind `0.0.0.0:5550` so the team's synthtest-02 (on default 5520) can keep running. SynthRCON stays on default 25576 because we kill synth-test-01 first and synthtest-02's RCON binds to a different machine (or isn't running locally).

**Prevention**: document the port plan in the sprint board's "Current Focus" section so it doesn't drift.

---

## "Play" in the Hytale launcher starts a second server on the same save

**Symptom**: massive disk thrashing right after connecting; chunks generating twice; sometimes one of the two server processes shuts down a minute later for no obvious reason.

**Root cause**: clicking **Play** on a save in the Hytale launcher does *not* connect to a running dedicated server — it starts the launcher's own embedded server in `Singleplayer` mode (auth mode SINGLEPLAYER, plugin `Hytale:SingleplayerModule`, with a `Client PID:` line in the log), pointed at the same save directory. If you already have a dedicated server running on that save, two JVMs now own the universe files. Both load/generate chunks, both write. The launcher's server eventually gives up or the user closes the client; in the meantime the disk is melted.

**How to spot it**: `grep "Auth mode: SINGLEPLAYER\|Client PID:" <save>/logs/*.log` — any hit means a launcher-embedded server ran against that save. Compare PIDs in `Get-Process java` against the one our `tools/server/start-server.js` reported; an extra mid-sized java.exe with `SingleplayerModule` loaded is the smoking gun.

**Resolution**: don't use the launcher's Play button for dev. Always connect to the dedicated server via the Hytale client's **Multiplayer → Direct Connect → `localhost:<port>`**. For overseer-test that's `localhost:5550`.

**Prevention**: a save's `client_metadata.json` likely controls how the launcher treats the save — if it ever becomes a problem, marking the save as "dedicated-only" (if Hytale supports such a flag) would prevent the launcher from offering Play on it. For now, discipline + this note.

---

## OAuth device credentials are per-save, not per-machine

**Symptom**: bringing up a fresh save and booting a dedicated server against it works, plugins load, port binds — but every client connection is rejected for auth. The boot log shows `No server tokens configured. Use /auth login to authenticate.` even though you ran the device flow yesterday on a different save.

**Root cause**: the `auth persistence Encrypted` credential store lives inside the *save directory* — it is bound to that one save, not the user account or the machine. The walkthrough in `tools/server/README.md` previously labelled it "one OAuth dance, then never again," which is wrong. It is "one dance per save."

**Resolution**: redo the device flow for the new save:

```bash
node tools/rcon/synth-rcon.js -- auth login device
# grab URL + user_code from the server log
grep -E "Visit|user_code" "$APPDATA/Hytale/UserData/Saves/<this-save>/logs/"$(ls ...)
# open URL, enter code, approve
node tools/rcon/synth-rcon.js -- auth persistence Encrypted
node tools/rcon/synth-rcon.js -- auth status   # verify
```

The credentials get encrypted into the new save's data directory and persist across reboots of that save. Tokens auto-refresh on the hour, so you do this once per save and forget about it (until the refresh chain breaks).

**Prevention**: whenever we add a new dev save (or onboarding doc someone else into this project), call out that they have to do the OAuth dance for *that* save before /os will work.

---

## Fresh save's `config.json` disables third-party mods by default

**Symptom**: brand-new save (created via the Hytale launcher), deploy SynthOverseer + SynthRCON to `mods/`, boot the server, both jars appear in the boot listing, then immediately:

```
[PluginManager] - com.codelabchaos:SynthOverseer from path SynthOverseer-0.1.0.jar
[PluginManager] Skipping mod com.codelabchaos:SynthOverseer (Disabled by server config)
[PluginManager] - com.codelabchaos:SynthRCON from path SynthRCON-0.1.0.jar
[PluginManager] Skipping mod com.codelabchaos:SynthRCON (Disabled by server config)
```

`/os` returns "command not found" in chat because the plugin never registered.

**Root cause**: the Hytale launcher seeds a save's `config.json` with a `Mods` map that lists every known third-party mod with `"Enabled": false`. SynthOverseer and SynthRCON are in that list. Until you explicitly flip them to `"Enabled": true`, the plugin manager skips them at boot even though the jar is present.

**Resolution**: edit `<save>/config.json`:

```json
"Mods": {
  "com.codelabchaos:SynthOverseer": { "Enabled": true },
  "com.codelabchaos:SynthRCON":     { "Enabled": true }
}
```

**Prevention**: when bootstrapping a new dev save, sanity-check `<save>/config.json` `Mods.*.Enabled` before assuming a boot failure is something else.

---

## SynthRCON port is a JVM system property — the plugin doesn't read `dev-server.json`

**Symptom**: two HytaleServer instances on the same machine, each with SynthRCON installed. The first to boot binds `127.0.0.1:25576`; the second silently fails to bind. The CLI `tools/rcon/synth-rcon.js --save second-save --health` always answers — but from the *first* server's SynthRCON, not the one we expected. `/os` queries return data from the wrong save.

**Root cause**: SynthRCON's `start()` reads `synthrcon.host` / `synthrcon.port` from JVM system properties (or `SYNTH_RCON_HOST` / `SYNTH_RCON_PORT` env vars), defaulting to `127.0.0.1:25576`. Our `dev-server.json` was steering only the CLI tools, not the plugin itself. Both servers were JVM-defaulting to 25576 and racing for the bind.

**Resolution**: `tools/server/start-server.js` now reads `dev-server.json`'s `rconHost` / `rconPort` and passes them through as JVM args:

```
-Dsynthrcon.host=127.0.0.1 -Dsynthrcon.port=25577
```

So the plugin binds where the file says, and our CLI tools (which also read `dev-server.json`) target the same place. Single source of truth per save.

**Prevention**: any new plugin that binds a network port from its own configuration needs the same pattern — read from the save's `dev-server.json` if we want one config to drive both the plugin and the dev tooling. Document the property name (`synthrcon.port`, etc.) in `dev-server.json` schema.


## Hytale prefab `name` rejects `"Air"` — prefabs are block-only by convention

**Symptom**: a `.prefab.json` we wrote that included `{"x":0,"y":0,"z":0,"name":"Air"}` entries (intended as "clear this voxel before pasting") was rejected on load. Hytale's prefab loader does not accept `"Air"` as a valid block-id `name`.

**Root cause**: the shipped asset convention is that prefab files only enumerate non-air blocks; air is implicit (absence of an entry at that coord). Inspecting any built-in prefab under `_Assets/Server/Prefabs/` confirms this — none contain `"Air"` rows. The `name` field is validated against the block registry, and `Air` isn't a placeable block from that perspective; it's a sentinel.

**Resolution**: prefabs we author stay block-only. Any "clear this volume before pasting" intent moves into out-of-band catalog metadata on the sidecar (e.g. a `clear_volume: {min:[…],max:[…]}` or `interior_clear: true` flag on the catalog entry next to `prefab_path`). The materializer applies the clear at paste time via separate `place_blocks(Air, …)` calls, then `PrefabStore` pastes the pure-block prefab on top.

**Prevention**: `SpecCompiler` and any future tool that writes `.prefab.json` should filter `name == "Air"` entries from the block list before serialising. Validation pass: assert no Air entries before `PrefabStore.saveServerPrefab(...)`.
