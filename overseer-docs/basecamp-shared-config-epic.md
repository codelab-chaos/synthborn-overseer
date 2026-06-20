# Basecamp Shared Config Epic

Status: Parked. Next cross-mod epic after the current in-flight Overseer work settles.

## Problem

Synthborn mods need the same runtime configuration pattern, but each mod should still own
its own behavior, deploy scripts, and release lifecycle. Copying config loaders into
SynthOverseer, SynthUnits/Kyn, and SynthTerrascape would create drift in precedence rules,
dotenv parsing, JSON parsing, tests, and documentation.

The immediate trigger was SynthOverseer model/provider config. We want one canonical
config namespace (`llm.model`, not `provider.model`) and an external `.env` for provider
secrets and machine-specific overrides. SynthTerrascape already has env/property config for
HTTP host/port and asset roots. Kyn does not need much runtime config yet, but will
eventually need the same convention for debug/runtime-validation knobs.

## Recommended Role For Basecamp

`synthborn-basecamp` should own shared Synthborn infrastructure and knowledge:

- common Hytale/Synthborn docs, SDK notes, generated refs, and examples
- tiny shared Java utilities used by Synthborn mods
- repo conventions and bootstrap docs

It should not retake ownership of per-mod deployment or runtime behavior. Each mod repo
continues to own its deployment scripts, save targets, plugin behavior, and typed config
meaning.

## Packaging Recommendation

Basecamp should publish/provide a small Java library artifact, not a Hytale runtime mod.

Proposed artifact:

```text
repo:     synthborn-basecamp
artifact: com.codelabchaos.synthborn:synthborn-basecamp:0.1.0
package:  com.codelabchaos.synthborn.basecamp
```

First package:

```text
com.codelabchaos.synthborn.basecamp.config
```

The library should be embedded into each mod's fat jar. Do not require server operators to
install a separate Basecamp mod/plugin jar unless Hytale later provides a clear shared
library/plugin dependency mechanism.

Why not a mod:

- config loading is a build/runtime utility, not gameplay behavior
- a runtime dependency mod adds operator friction and load-order/version questions
- embedded code makes each mod self-contained and deployable on its own
- other mods can still benefit by depending on the Java library

If Hytale eventually documents first-class shared plugin dependencies, revisit this. Until
then, treat Basecamp as a Java library and docs repo, not as a server mod.

## Config Convention

Every Synthborn mod should support the same precedence:

```text
JVM system property
> process environment
> <save>/mods/<modid>/.env
> <save>/mods/<modid>/config.json
> built-in defaults
```

Use `config.json` for durable, structured, per-save mod configuration:

- ports and bind host
- feature flags
- enabled tools/systems
- gameplay thresholds
- debug/runtime-validation toggles
- profile or mode selection

Use `.env` only for external/operator concerns:

- secrets
- machine-local paths
- deployment-specific overrides
- temporary model/provider experiments

`.env` only works because Synthborn loads it explicitly. Java and Hytale do not load it
automatically.

## Shared Library Scope

Start with boring config plumbing only:

- `PropertyReader`
- dotenv parser/source
- JSON config source
- precedence resolver
- typed access helpers: string, int, long, boolean, list

Keep domain-specific config records in each mod:

- `OverseerConfig`
- `TerrascapeConfig`
- future `KynConfig`

Basecamp should know how to read sources. It should not know what an Overseer tool, a
SynthTerrascape HTTP setting, or a Kyn behavior knob means.

## Migration Plan

1. Create `java/synthborn-basecamp` inside `synthborn-basecamp`.
2. Move the generic config plumbing from SynthOverseer into
   `com.codelabchaos.synthborn.basecamp.config`.
3. Use a Gradle composite build during local development:

   ```kotlin
   includeBuild("../synthborn-basecamp/java/synthborn-basecamp")
   ```

4. Update SynthOverseer to depend on the Basecamp artifact and delete its local duplicate
   config plumbing.
5. Verify each mod's fat jar embeds the Basecamp classes.
6. Port SynthTerrascape's env/property settings to a typed `TerrascapeConfig` using the
   shared source loader.
7. Add Kyn config only when it has real runtime config needs.

## Open Questions

- Should Basecamp publish to `mavenLocal` only for now, or should each mod use Gradle
  composite builds during active development?
- Should each mod use `<save>/mods/<modid>/config.json`, or keep legacy names like
  `overseer-config.json` through one compatibility cycle?
- What is the minimum Hytale-supported Java version across all mods, and should Basecamp
  avoid newer JDK APIs accordingly?
