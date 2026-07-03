# SynthOverseer

## Shared Reference Docs

Shared Synthborn/Hytale reference material lives in [`../synthborn-basecamp/docs/`](../synthborn-basecamp/docs/README.md). For generated lookup data, start at [`../synthborn-basecamp/docs/refs/`](../synthborn-basecamp/docs/refs/README.md): SDK signatures, labels, recipes/loot, prefab indexes, and asset notes.

Overseer-specific design notes and the sprint board live in [`docs/`](docs/). Start with [`overseer-sprint-board.md`](docs/overseer-sprint-board.md) for the active backlog and [`overseer-tool-review.md`](docs/overseer-tool-review.md) for the current interactive-core tool pass. Current spikes include [`physics-ability-spikes.md`](docs/physics-ability-spikes.md), which tracks the Hytale 0.5.4 force/velocity ability feature and the proposed spike-field MVP.

Runtime lookup data consumed by Overseer tools lives under `src/main/resources/synthoverseer/tool-data/`. Basecamp remains the canonical generator/source for shared Hytale reference data; refresh the packaged prefab catalog with:

```sh
node ../synthborn-basecamp/tools/refs/prefabs/index-hytale-prefabs.js --plugin-json-out src/main/resources/synthoverseer/tool-data/prefabs/prefabs-index.json
```

## Dev Deploy

Working rule: after a meaningful code change, build, deploy to the remote `overseer-test`
server, restart it, run the health check, and smoke-test the changed path when practical.

In-game deterministic smoke test:

```text
/os-smoke run [interval_seconds] [count]
/os-smoke step
/os-smoke tool <tool_name>
/os-smoke status
/os-smoke stop
```

`/os-smoke` is the repeatable version of the YOLO loop: fixed diagnostic prompts, no random
selection, and a read-only system guard so model/provider changes can be compared across runs.
Use `/os-smoke tool query_surroundings` with `overseer-config.tool-training.example.json` to run
the first one-tool sonar eyesight case.

Use one command from this repo for the normal Mac test loop:

```sh
node tools/deploy.js restart
```

That command builds SynthRCON and SynthOverseer, stops `overseer-test`, deploys the jars/config to
`macbook-server`, starts the server, waits for RCON, and verifies the SynthOverseer setup log.
The older `node tools/overseer-dev.js` command remains as a compatibility wrapper over this
repo-local deploy script.

Useful variants:

```sh
node tools/deploy.js targets
node tools/deploy.js status
node tools/deploy.js stop --force
node tools/deploy.js start --wait
node tools/deploy.js logs -n 120
node tools/deploy.js grep "SynthOverseer setup complete|yolo|ERROR" -n 80
node tools/deploy.js restart --max-ram 8
```

Combined integration target:

```sh
# Remote Mac integration save with SynthRCON + SynthUnits + SynthOverseer + SynthTerrascape
node tools/deploy.js --target combined restart

# Local integration save; set HYTALE_LOCAL_SAVES/HYTALE_LOCAL_INSTALL if platform defaults do not apply
node tools/deploy.js --target combined --local restart
```

`combined` uses save `synthborn-combined`, game port `5522`, RCON port `25579`, and
Terrascape HTTP port `5961`.

Remote configuration is repo-local:

```sh
cp remote-host.env.example remote-host.env
```

Expected connection targets:

```text
Game: macbook-server.org:5550
RCON: macbook-server.org:25577
Combined game: macbook-server.org:5522
Combined RCON: macbook-server.org:25579
```


```
Lua test phrases
      - “Call lua_api and summarize the Lua host functions.”
      - “Use check_script on a script that says hello and reads get_time().”
      - “Run an inline Lua script that calls player(), get_block under my feet, and particle('Blue_Beam', ...).”
      - “Run a Lua script that places one Rock_Stone next to me, then list placements.”
      - “Run a Lua script that fill_box 2x2x1, then remove that placement.”
      - “Run a Lua script that places a small known prefab at my position plus offset.”
```      
