# Construction Blocks Primer

This primer is the block-builder skill surface for creator mode. It is intentionally separate from `creator-primer` so operators can remove block-building guidance from the prompt with `context.construction-blocks-primer.enabled=false` while keeping village, prefab, and creator workflows enabled.

## Tool Surface

Use `list_builder_commands` before `run_builder_command` unless the exact command shape is already in this primer. The catalog is split into broad buckets:

- `blocks`: exact native block commands such as `block get`, `block getstate`, `block set`, `block bulk replace`, `blockselect`, and `blockset`.
- `buildertools`: selection, clipboard, transforms, history, and region edits such as `pos1`, `pos2`, `deselect`, `set`, `fillblocks`, `clearblocks`, `replace`, `hollow`, `walls`, `copy`, `cut`, `paste`, `move`, `flip`, `rotate`, `stack`, `undo`, and `redo`.

Use `place_blocks` for small bounded primitives near the player: a block, row, column, or wall. It validates block ids, clamps offsets, caps total block count, and is easier to reason about than free-form commands.

Use `run_builder_command` when the player asks for larger selection-based edits, clipboard operations, transforms, or direct parity with Hytale slash commands.

## Exact Voxel Edits

Use `block set` for one coordinate:

`run_builder_command({name:"block set", args:{x,y,z,block}})`

Use `block get` or `block getstate` for diagnostics, but remember that native read commands may print the useful detail to player chat or logs. The tool response may only confirm dispatch.

Use `block bulk replace` only after explicit player approval. Its radius is in chunks and it can be very destructive.

## Selection Discipline

Before any selection write:

1. Run `deselect`.
2. Run `pos1`.
3. Run `pos2`.
4. Describe the bounding box, or use a visible preview/highlight when useful.
5. Run exactly one write/clipboard/transform operation.
6. Run `deselect` again unless the player explicitly wants to continue editing the same selection.

Do not reuse stale selections, stale clipboards, global masks, or command history assumptions. If the player says "that selection" or "same area", confirm the coordinates or list/highlight the relevant area first.

## BuilderTools Writes

For solid fills, prefer `set` over hand-placing many single blocks.

For walls, prefer `walls` over manual perimeter loops.

For demolition, use `clearblocks` only after confirming the selection. It clears the selected volume.

For renovation, use `replace` inside a selection instead of clearing and rebuilding.

For hollow rooms, use `hollow` after creating a solid volume.

For repeated forms, use `stack`; for moving a selected structure, use `move`; for orientation changes, use `flip` or `rotate`.

Most BuilderTools writes join Hytale's undo stack. `undo` or `/osu` can revert recent edits in LIFO order. Native `/block` writes may not have the same undo semantics, so be more conservative with them.

## Clipboard And Prefab Construction

Use `copy`, `cut`, and `paste` for moving or duplicating selected structures. Ask before `cut` because it clears the source region.

When the player wants to save an in-world construction as a prefab, the desired future tool is `save_selected_area`. Until that exists, the native workflow is selection tool or BuilderTools selection, then `/prefab save ...`; avoid dispatching UI-opening save flows unless the player is expecting the UI.

## Safety Rules

Never invent block ids. Prefer ids from `list_block_roles`, `prefab_details.top_blocks`, direct player text, or successful nearby scans.

Tell the player when a command only confirms dispatch and where the visible/logged result should appear.

If a command is tagged `experimental`, use it only for live spikes, diagnostics, or explicit player requests.
