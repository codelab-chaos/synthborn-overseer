# How To Spawn Effects And Particle Effects

Status: working guide for the current local SDK/reference set. The direct
particle APIs compile and run in SynthOverseer, but recent live tests did not
show either the older `query_surroundings` ripple or the newer LLM-busy
ellipsis. Treat the code patterns below as the correct initiation paths, then
verify actual visibility with an in-world test command before using particles
as the only user feedback.

## Effect Types

Hytale uses several related systems that are easy to conflate:

- **World particle systems** are the main path for visual markers at a world or
  voxel position. Server code calls `ParticleUtil.spawnParticleEffect(...)`.
- **Particle assets** define what the visual does. A `.particlesystem` references
  one or more particle spawner groups, and `.particlespawner` assets define
  texture, shape, spawn rate, lifespan, burst behavior, wave delay, velocity,
  collision, light influence, attractors, and similar visual behavior.
- **Interaction / damage effects** are data-driven effect bundles used by item,
  combat, or interaction systems. They can include `WorldParticles`,
  `ModelParticles`, sounds, camera effects, knockback, and `ViewDistance`.
- **NPC `SpawnParticles` actions** are data-driven NPC actions. The docs mark the
  action as work-in-progress, with `Once`, `ParticleSystem`, `Range`, and
  `Offset`.
- **Entity effects** are buffs/debuffs or gameplay status effects. They are not
  a visual-only particle tool, though an entity effect can include damage or
  interaction visuals through its config.

For SynthOverseer's world markers, busy indicator, bbox preview, sonar pings,
and future "show effect" tool, use direct world particles first.

## Direct World Particle Spawn

The SDK reference for
`com.hypixel.hytale.server.core.universe.world.ParticleUtil` exposes these
useful overload families:

```java
ParticleUtil.spawnParticleEffect(String systemId, Vector3d pos, store);
ParticleUtil.spawnParticleEffect(String systemId, Vector3d pos, audience, store);
ParticleUtil.spawnParticleEffect(String systemId, double x, double y, double z, audience, store);
ParticleUtil.spawnParticleEffect(WorldParticle particle, Vector3d pos, audience, store);
```

There are also overloads with rotation, source entity, scale, color, and an
explicit final `float` that appears to be a distance/range parameter. Prefer the
simpler audience-list overload until a live test proves the exact behavior of
the more complex overloads.

Basic player-local voxel effect:

```java
import com.hypixel.hytale.component.Ref;
import com.hypixel.hytale.protocol.Color;
import com.hypixel.hytale.protocol.Direction;
import com.hypixel.hytale.server.core.asset.type.particle.config.WorldParticle;
import com.hypixel.hytale.server.core.universe.world.ParticleUtil;
import com.hypixel.hytale.server.core.universe.world.storage.EntityStore;
import java.util.List;
import org.joml.Vector3d;
import org.joml.Vector3f;

WorldParticle particle = new WorldParticle(
        "Blue_Beam",
        new Color((byte) 127, (byte) 64, (byte) 0),
        1.0f,
        new Vector3f(0, 0, 0),
        new Direction(0f, 0f, 0f));

Vector3d voxelCenter = new Vector3d(x + 0.5, y + 0.5, z + 0.5);
ParticleUtil.spawnParticleEffect(
        particle,
        voxelCenter,
        List.of(playerEntityRef),
        store);
```

Notes:

- Use voxel centers (`blockX + 0.5`, `blockY + 0.5`, `blockZ + 0.5`) for markers
  that should visually sit inside a voxel.
- `Color` is byte-based in the protocol. Existing SynthOverseer code uses
  `0..127` channel values, for example orange `(127, 64, 0)`, green
  `(0, 127, 0)`, and blue `(0, 64, 127)`.
- `WorldParticle` lets code override color, scale, position offset, and rotation
  offset around the particle system asset.
- The audience list controls who receives the effect. For private Overseer
  feedback, pass only the calling player's `Ref<EntityStore>`.

## Visibility And Audience

Use audience targeting when possible. It is the least ambiguous way to make an
effect visible to only the player who asked for it:

```java
ParticleUtil.spawnParticleEffect(systemId, pos, List.of(playerEntityRef), store);
```

Other effect paths have their own visibility fields:

- Interaction/damage `DamageEffects` include `ViewDistance`, defaulting to
  `75.0` in the local interaction reference.
- NPC `SpawnParticles` uses `Range`, defaulting to `75.0`, and requires the
  particle system asset.
- Some generic interaction docs list `ViewDistance` defaulting to `96.0`.
- `ParticleUtil.DEFAULT_PARTICLE_DISTANCE` exists in the SDK and example mods use
  it to collect nearby recipients from a spatial structure before spawning.

If an effect does not render, do not assume the spawn call failed. Test these
variables independently:

- particle system id, including whether the asset is actually loaded;
- scale;
- color range;
- fixed coordinate vs player-relative coordinate;
- voxel center vs eye/foot position;
- audience list with only player vs nearby spatial recipients vs no audience;
- distance/range overload;
- world-thread execution.

## Repeat Time, Duration, And Ticking

`ParticleUtil` initiates an emission. It does not own repeat time for a marker.
Repeat behavior usually lives in one of these places:

- the `.particlesystem` asset's own `lifeSpan`, `cullDistance`, and
  `boundingRadius`;
- the `.particlespawner` asset's own `spawnRate`, `lifeSpan`, `waveDelay`,
  `spawnBurst`, `totalParticles`, and `maxConcurrentParticles`;
- the data-driven action/interaction system that triggers the effect;
- your server code scheduling repeated emissions.

SynthOverseer should schedule repeated visual markers itself:

```java
ScheduledFuture<?> handle = plugin.executor().scheduleAtFixedRate(
        () -> world.execute(() -> {
            if (!playerEntityRef.isValid()) {
                return;
            }
            ParticleUtil.spawnParticleEffect(systemId, pos, List.of(playerEntityRef), store);
        }),
        0L,
        500L,
        TimeUnit.MILLISECONDS);
```

For a timed effect, store the `ScheduledFuture<?>` and cancel it on expiration,
clear, disconnect, or tool replacement. `HighlightVolumeTool` already uses this
pattern for bbox corner pulses.

One important LLM-pipeline pitfall: if the LLM call occupies the same single
executor used for scheduled pulses, the particle task will not tick until after
the LLM returns. The current busy-indicator spike avoided that by using a tiny
daemon ticker thread that enqueues `world.execute(...)` particle spawns. If we
keep a busy visual, it needs either a separate scheduler or a shared effect
service that is not blocked by the LLM HTTP/tool pipeline.

## Player-Relative Placement

For an effect about five voxels in front of the player and three to the left,
derive the horizontal basis from player yaw, then snap to voxel centers:

```java
double yawRad = Math.toRadians(rotation.yaw());

double forwardX = -Math.sin(yawRad);
double forwardZ = -Math.cos(yawRad);
double rightX = Math.cos(yawRad);
double rightZ = -Math.sin(yawRad);
double leftX = -rightX;
double leftZ = -rightZ;

double x = playerPos.x + forwardX * 5.0 + leftX * 3.0 + rightX * dotIndex;
double y = playerPos.y + 1.35;
double z = playerPos.z + forwardZ * 5.0 + leftZ * 3.0 + rightZ * dotIndex;

Vector3d voxel = new Vector3d(
        Math.floor(x) + 0.5,
        Math.floor(y) + 0.5,
        Math.floor(z) + 0.5);
```

Use `PlayerLookTracker` when available, because the transform rotation may lag
the user's current camera direction. This is how `BusyParticleIndicator` tries
to track the player now.

For an animated ellipsis, spawn one dot per tick, with separate voxel positions:

- tick 0: orange dot at leftmost position;
- tick 1: green dot one voxel to the right;
- tick 2: blue dot one voxel to the right again;
- repeat while the LLM pipeline is busy.

## Asset Discovery

There are hundreds of particle systems under the shared assets directory. Useful
PowerShell discovery commands:

```powershell
Get-ChildItem -Recurse C:\Users\ccnef\git\hytale-mods\_Assets -Filter *.particlesystem |
  Select-Object BaseName,FullName

Get-ChildItem -Recurse C:\Users\ccnef\git\hytale-mods\_Assets -Filter *.particlespawner |
  Select-Object BaseName,FullName
```

Runtime validation can use asset maps:

```java
ParticleSystem.getAssetMap().getAsset(systemId);
ParticleSpawner.getAssetMap().getAsset(spawnerId);
```

Known local assets include:

- `Blue_Beam` at `_Assets\Server\Particles\Spell\BlueBeam\Blue_Beam.particlesystem`
- `Dust_Sparkles_Fine`
- `Block_Build_Generic_Dust`
- `Block_Gem_Sparks`
- many `Block_Break_*`, `Block_Hit_*`, `Block_Run_*`, and combat impact systems

`Blue_Beam` references two spawners with Y offsets and a delayed second spawner.
It is a plausible marker asset, but it has not been proven visible in the live
SynthOverseer test.

## Data-Driven Effect Paths

### Interaction And Damage Effects

The local interaction reference documents `DamageEffects` fields:

- `ModelParticles`: first-person particle systems;
- `WorldParticles`: third-person/world particle systems;
- `LocalSoundEventId`, `WorldSoundEventId`, `PlayerSoundEventId`;
- `ViewDistance`;
- `CameraEffect`;
- knockback and stamina side effects.

Use this path when the visual should be part of a real gameplay interaction,
damage event, or item effect. Do not use it as the primary implementation for
ad-hoc Overseer markers.

### NPC SpawnParticles Action

The NPC docs list `SpawnParticles` as a work-in-progress action with:

- `Once`: execute only once, default `false`;
- `ParticleSystem`: required particle asset;
- `Range`: maximum visibility range, default `75.0`;
- `Offset`: offset relative to the NPC footpoint and heading.

Use this for NPC behaviors, not arbitrary player-local tool feedback.

### Entity Effects

Entity effects are gameplay statuses with duration, infinity flags, debuff
flags, overlap behavior, stat modifiers, damage calculators, and optional damage
visuals. Use them for buffs/debuffs. They are the wrong tool for "show three
dots in front of the player while the LLM is busy."

## Current SynthOverseer Patterns

`HighlightVolumeTool`:

- uses `ParticleUtil` for repeated bbox corner particles;
- schedules pulses every 500 ms;
- stores the `ScheduledFuture<?>` so highlights can expire, clear, or be evicted;
- targets only the calling player.

`SurroundingsTool`:

- schedules a short query ripple;
- emits a few rings around the scan center instead of one particle per sampled
  voxel;
- targets only the calling player;
- this was intended to show a query happened, but live visibility has not been
  confirmed.

`BusyParticleIndicator`:

- spawns orange, green, blue ellipsis dots near the player while the async LLM
  pipeline is busy;
- computes "front" and "left" from player yaw and uses `PlayerLookTracker` when
  possible;
- uses a daemon ticker because the normal plugin executor can be occupied by
  the LLM request;
- compiles, but the player did not see the effect in live testing.

## Recommended Overseer Effect Tool

Add a small `EffectService` and a deterministic `/os-particle-test` command
before relying further on particle feedback.

### Overseer Avatar Beam Target

Live test note: the attempted `Blue_Beam`/sparkle avatar beacon rendered as a
large cyan cloud that occluded the view, not as a narrow map-marker beam. The
busy "thinking dots" particle path can also create unwanted visual noise. Both
are disabled in code until we have a proven effect.

Desired result: a narrow vertical beam or pylon at the Overseer's current
position, stretched toward the sky, readable from a distance, with little or no
screen-filling haze.

Research order:

- Check whether world-map/user-map marker APIs can produce an in-world marker,
  not only a map UI entry. Local SDK/assets references include
  `MapMarker`, `WorldMapClearMarkersCommand`, `SharedUserMapMarkers.json`, and
  `BlockMapMarkers.json`.
- If map markers are UI-only, build/test a custom narrow beam effect with the
  harness below instead of reusing broad combat/weather particles.
- Keep beam rendering separate from avatar state so visible/hidden movement
  remains reliable even if effects are disabled.

`/os-particle-test` should support:

- fixed world coordinate;
- look-target coordinate;
- player-relative coordinate;
- single dot, three-dot ellipsis, line, ring, and bbox corners;
- several particle ids;
- scale variants;
- color variants;
- player-only audience, nearby audience, and broad/default audience;
- optional explicit distance/range overload.

The test should print the exact combination used and record the combinations
that are actually visible in `overseer-discoveries.md`.

`EffectService` should expose a small set of safe primitives:

- `dot(position, color, ttl)`
- `ellipsis(player, whileBusy)`
- `ring(center, radius, ttl)`
- `line(points, ttl)`
- `bboxCorners(box, ttl)`
- `queryPing(center, radius)`

Default behavior should be player-local, rate-limited, bounded by TTL, and
cancelable. This service should replace ad-hoc particle calls in
`query_surroundings`, `highlight_volume` where appropriate, and any future
LLM-busy indicator.

## Backlog Notes

The particle/effect backlog should explicitly say:

- We need a better particle effect tool for the Overseer, not more one-off
  particle calls.
- Previous attempts to show query feedback via `query_surroundings` particles
  did not visibly work in live testing.
- The LLM-busy orange/green/blue ellipsis also compiled and ran but did not
  visibly work in live testing.
- The next step is a deterministic test harness that proves particle id,
  visibility, repeat timing, color, scale, audience, and range behavior before
  we wire particles into critical UX.

## Source Notes

Primary local sources used for this guide:

- `docs/sdk-reference/com.hypixel.hytale.server.core.universe.world.md`
- `docs/sdk-reference/com.hypixel.hytale.server.core.asset.type.particle.config.md`
- `_references/hytale-modding-site/content/docs/en/server/interaction-reference.mdx`
- `_references/hytale-modding-site/content/docs/en/official-documentation/npc-doc.mdx`
- `_references/hytale-api-handbooks/hytale-docs/src/content/docs/modding/systems/entity-effects.md`
- `_references/example-sourcecode-mods/Aetherhaven/.../routevisual/RouteParticleRenderer.java`
- `src/main/java/com/codelabchaos/synthoverseer/tools/highlight/HighlightVolumeTool.java`
- `src/main/java/com/codelabchaos/synthoverseer/tools/surroundings/SurroundingsTool.java`
- `src/main/java/com/codelabchaos/synthoverseer/llm/BusyParticleIndicator.java`

Public API references checked:

- `https://release.server.docs.hytale.com/com/hypixel/hytale/server/core/asset/type/particle/config/ParticleSystem.html`
- `https://release.server.docs.hytale.com/com/hypixel/hytale/server/core/asset/type/particle/config/ParticleSpawner`
- `https://release.server.docs.hytale.com/com/hypixel/hytale/server/core/asset/type/particle/commands/package-summary`
- `https://release.server.docs.hytale.com/com/hypixel/hytale/component/class-use/Ref.html`
