# Physics Ability Spike Fields

## Purpose

Explore Hytale 0.5.4's `ApplyForceInteraction` / velocity feature as a way to create visible, physics-flavored world events that the Overseer can author or trigger.

The first target is a spike-field effect: spawn many one-voxel-wide spikes of varied lengths in a ring, circle, or sphere, give them falling motion, and make them stick or materialize where they land.

## Current SDK Read

`ApplyForceInteraction` is an ability/interaction feature, not a general rigid-body block physics API.

It can:

- Apply velocity to an acting entity through `Direction` + `Force`.
- Use `ChangeVelocityType` as `Set` or `Add`.
- Shape movement with `VelocityConfig` (`AirResistance`, `GroundResistance`, threshold, linear/exp style).
- Apply force over a short `Duration`.
- Wait for `Ground`, `Collision`, or timer completion before advancing the interaction.
- Branch to different follow-up interactions when ground or collision is reached.

It does not directly:

- Turn a placed voxel into a simulated falling rigid body.
- Simulate arbitrary block debris.
- Expose a raw per-block physics object API.
- Let Lua scripts move physical blocks without an entity/projectile wrapper.

## MVP Concept

Player asks:

> Make a ring of dark stone spikes rain down around that point.

The Overseer creates a bounded spike field:

- Shape: `ring`, `circle`, `sphere`, or `dome`.
- Origin: player position, look target, explicit coordinates, or saved tag.
- Count: hard-capped, probably 8-64 for v1.
- Radius: hard-capped, probably 2-16 blocks for v1.
- Spike length: min/max, e.g. 2-8 voxels.
- Direction: usually downward, with optional inward/outward/random tilt.
- Noise: deterministic seed so a preview can match final placement.
- Material: exact block id, e.g. `Rock_Stone`, `Obsidian`, ice, crystal-like block.
- Lifetime: permanent, temporary, or journaled for undo/removal.

The visual goal is not a perfect rigid-body simulation. The goal is a convincing authored effect: spikes appear to fall, collide, and stick, then become real voxels.

## Candidate Implementation Paths

### Path A: Simulated Falling Voxels

Drive the animation ourselves with an active script/game-object scheduler:

1. Generate spike descriptors from the shape + noise seed.
2. For each spike, start above its final ray origin.
3. Each update, move the spike downward by replacing temporary blocks or emitting particles.
4. Raycast/scan downward to find a landing voxel.
5. On impact, place the final voxel column and journal it.
6. Clear the temporary animation blocks.

Pros:

- Works with current Overseer world-write capabilities.
- Fully deterministic and undoable.
- Does not require custom entity assets.

Cons:

- It is fake physics.
- Temporary block animation can be noisy/destructive if not carefully bounded.
- Needs cleanup guarantees on script stop/error.

### Path B: Projectile/Entity Spike Actors

Create a lightweight spike actor or projectile asset and use `ApplyForceInteraction` / velocity to move it. On ground/collision, place the voxel spike at the impact point.

Pros:

- Uses the 0.5.4 force/collision ability more directly.
- Better visual motion if the asset can render as a spike.
- Collision/landing can be interaction-driven instead of manually polled.

Cons:

- Requires asset/entity/projectile authoring.
- Collision-to-world-placement hook needs proof.
- Harder to make undo and cleanup airtight.

### Path C: Hybrid MVP

Use particles/debug visuals during falling, then place real voxel spikes on impact.

Pros:

- Fastest visible prototype.
- Avoids temporary block spam.
- Can later swap particles for projectile actors.

Cons:

- Less physical-looking.
- The "spike" only becomes voxel-real at the end.

## Preferred MVP

Start with Path C or Path A.

The first implementation should be a deterministic, undoable spike-field tool before we expose raw force parameters. The public tool should speak in authored effect terms, not physics internals.

Proposed tool:

```json
spike_field({
  "shape": "ring",
  "origin_x": 100,
  "origin_y": 64,
  "origin_z": 100,
  "radius": 8,
  "count": 24,
  "min_length": 2,
  "max_length": 7,
  "material": "Rock_Stone",
  "seed": 12345,
  "mode": "preview"
})
```

Modes:

- `preview`: show projected impact points and spike lengths with particles/highlights.
- `commit`: place the final spikes and journal the placement.
- `animate`: run the falling effect, then commit.
- `clear`: remove a prior journaled spike field.

## Noise And Layout

Use deterministic noise/jitter so preview and commit match.

Ring/circle:

- Even angular distribution plus seeded angular jitter.
- Radius jitter so it feels organic.
- Length from seeded noise, not pure random.
- Optional gaps and clusters.

Sphere/dome:

- Sample directions on a hemisphere/sphere.
- Raycast from outside toward the origin or downward from a shell.
- Bias lengths by noise and distance from center.

Potential algorithms:

- Seeded PRNG for v1.
- Value noise/simplex later if we need smoother clumps.
- Golden-angle sampling for sphere/dome distributions.

## Landing And Sticking Rules

For each spike:

1. Choose a spawn point above or outside the target region.
2. Choose a motion vector.
3. Find impact by ray/column scan.
4. Reject impact if unloaded, out of bounds, protected, or too close to player.
5. Orient spike along motion vector if we support angled placement; otherwise place vertical columns.
6. Place blocks from impact backward along spike direction.
7. Store every changed block in the placement journal.

V1 should probably place vertical columns only. Angled voxel spikes are more expensive because they need line rasterization and collision checks.

## Guardrails

- Hard cap count, radius, length, and total blocks.
- Require exact block ids.
- Default to preview before commit for destructive/permanent placement.
- Journal all final blocks for undo/remove.
- Refuse placement inside the player bbox or too close to uninvolved players.
- Skip unloaded chunks; report skipped spikes.
- Use deterministic seed and return it.
- For animated mode, enforce max runtime and cleanup temporary state on error.

## Open Questions

- Can an authored projectile/entity reliably report impact position back to server-side mod code?
- Can a projectile carry a custom visual model that reads convincingly as a one-voxel spike?
- Is `ApplyForceInteraction` practical for non-combat environmental actors, or mostly for NPC/player ability chains?
- What server event fires on projectile collision, and can it place blocks safely on the world thread?
- Should temporary animated blocks be placed as real blocks, ghost/debug shapes, particles, or a custom non-colliding entity?

## Next Spike

1. Build a command-only prototype first: `/os-spikefield preview|commit`.
2. Implement deterministic ring generation and impact scan.
3. Place vertical journaled columns, no animation.
4. Add particle preview.
5. Add animated falling once the placement math is stable.
6. Revisit `ApplyForceInteraction` for a projectile/entity-backed version after the static MVP is proven.
