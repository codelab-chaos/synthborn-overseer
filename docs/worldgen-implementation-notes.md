# Worldgen Implementation Notes

Last updated: 2026-06-10

## Loader Visibility Issue

During the first live `overseer-test` loop, `worldgen_promote` wrote files into
`<save>/mods/synthoverseer-worldgen`, but `worldgen reload --clear` logged only the stock Hytale
asset pack in `WorldGenerator`'s active pack list.

Observed promoted files existed on disk:

- `mods/synthoverseer-worldgen/manifest.json`
- `mods/synthoverseer-worldgen/Server/HytaleGenerator/Biomes/Scratch/RollingDeepwood.json`
- `mods/synthoverseer-worldgen/Server/HytaleGenerator/Assignments/Scratch/RollingDeepwood_Trees.json`
- `mods/synthoverseer-worldgen/Server/HytaleGenerator/Assignments/Scratch/RollingDeepwood_Grasses.json`
- `mods/synthoverseer-worldgen/Server/HytaleGenerator/WorldStructures/Scratch/RollingDeepwood_Zone.json`

Observed reload list:

```text
WorldGenerator] Loading world-gen with the following asset-packs (highest priority first):
WorldGenerator] - [  0] Hytale:Hytale:0.0.0 - [.../Assets.zip]
```

Follow-up restart evidence showed the loose pack does load through the general asset module:

```text
Loaded pack: com.codelabchaos:SynthOverseerWorldgen from synthoverseer-worldgen
```

The total asset counts also increased for HytaleGenerator asset stores, including `BiomeAsset`,
`AssignmentsAsset`, and `WorldStructureAsset`. A warning from
`AssetStore|AssignmentsAsset` against a promoted `RollingDeepwood_Grasses.json` file proved the
promoted pack was visible to the HytaleGenerator asset-store loader.

Refined implication: the old `WorldGenerator` reload log is not a reliable proof of promoted
HytaleGenerator asset visibility. Promote publishes files correctly, but the test loop needs a
direct live asset-store status check before preview.

Potential fixes:

- Add a `worldgen_asset_status` tool that checks `BiomeAsset`, `AssignmentsAsset`, and
  `WorldStructureAsset` live asset maps directly.
- Update Overseer guidance to run promote -> status -> preview, with restart as the known-good
  fallback if status reports inactive.
- Keep `worldgen_reload` available for chunk regeneration, but stop using it as the asset
  visibility signal.

## Command Wrapper Timeout

`worldgen reload --clear` and `viewport --radius 5` both dispatched successfully, but the current
30s tool await timed out before the command future resolved. Later log lines showed the commands
continued and completed.

Potential fixes:

- Increase timeout for worldgen reload/preview.
- Treat matching post-command log lines as success.
- Return `started=true` plus a follow-up status/log hint instead of presenting a timeout as failure.
