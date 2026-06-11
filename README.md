# SynthOverseer

## Dev Deploy

Working rule: after a meaningful code change, build, deploy to the remote `overseer-test`
server, restart it, run the health check, and smoke-test the changed path when practical.

Use one command from this repo for the normal Mac test loop:

```sh
node tools/overseer-dev.js
```

That command builds SynthRCON and SynthOverseer, stops `overseer-test`, deploys the jars/config to
`macbook-server`, starts the server, waits for RCON, and verifies the SynthOverseer setup log.

Useful variants:

```sh
node tools/overseer-dev.js status
node tools/overseer-dev.js stop
node tools/overseer-dev.js start
node tools/overseer-dev.js --max-ram 8
```

Expected connection targets:

```text
Game: macbook-server.org:5550
RCON: macbook-server.org:25577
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
