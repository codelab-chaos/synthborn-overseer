# Overseer Tool Data

Files under this directory are packaged into the SynthOverseer jar and read by
LLM-facing tools at runtime. They are not design notes.

Shared Hytale reference data is generated in `../synthborn-basecamp/docs/refs/`.
When the runtime tool needs a local packaged copy, refresh it from the Basecamp
generator instead of editing the JSON here by hand.

Prefab catalog refresh:

```sh
node ../synthborn-basecamp/tools/refs/prefabs/index-hytale-prefabs.js --plugin-json-out src/main/resources/synthoverseer/tool-data/prefabs/prefabs-index.json
```
