# Overseer Skills

This is the starting skill list. Keep it simple: skills are only meant to limit prompt context and normal tool access. Innate skills are always available and cannot be disabled.

For the focused one-tool interactive-core pass, do not use this file as enforcement. Use `tools.default-enabled=false` in config and follow `overseer-tool-review.md`.

## Innate Skills

These are always on:

- `conversation`
- `memory`
- `vision`
- `mark`

## Optional Skills

### Default Enabled

- `query-world`
- `creator`
- `fulladmin`
- `mob_spawner`
- `script_runner`
- `script_author`

### Default Disabled

- `worldgen`

## Tool Inventory By Skill

Starting inventory only. This is not enforcement yet.

### `conversation`

- `/os`

### `memory`

- `remember`
- `recall`
- `list_memories`
- `update_memory`
- `forget`

### `vision`

- `query_surroundings`
- `lidar_sphere`
- `scan_terrain`
- `prospect_blocks`
- `get_weather`

### `mark`

- `highlight_volume`
- `list_highlights`
- `clear_highlight`
- `set_voxel_tag`
- `remove_voxel_tag`
- `/os-mark`

### `query-world`

- `search_prefabs`
- `prefab_details`
- `search_npc`
- `npc_details`
- `lookup_loot`
- `list_voxel_tags`
- `list_highlights`
- `get_spawn_point`
- `get_time`
- `get_weather`
- `lookup_recipe`
- `bench_recipes`
- `craftable_from_inventory`

### `creator`

- `list_placements`
- `undo_last_placement`
- `undo_last_n_placements`
- `list_saved_prefabs`
- `rate_prefab`
- `list_block_roles`
- `list_builder_commands`
- `prefab_placement_sonar`
- `preview_prefab`
- `nudge_prefab_preview`
- `confirm_prefab_preview`
- `cancel_prefab_preview`
- `place_prefab`
- `remove_placement`
- `place_blocks`
- `save_prefab`
- `propose_building`
- `revise_spec`
- `materialize_building`
- `plan_village`
- `undo_village_plan`
- `route_path`
- `run_builder_command`
- `/os-prefab-sonar`
- `/os-prefab-preview`
- `/os-prefab-place`
- `/os-house`
- `/osu`
- `/os-list`

### `fulladmin`

Default-on skill for raw Hytale console command access.

Current implementation: commands require an in-game Overseer caller and dispatch through that
player's `PlayerRef`, so Hytale permissions still apply. `overseer.exec.denylist` can refuse
configured command head-words.

Planned headless mode: RCON/autonomous prompts should be able to run without a logged-in player,
but that needs a separate command sender/permission model before `exec_command` can run without
a `PlayerRef`.

- `list_commands`
- `exec_command`

Reference:

- `hytale-console-commands.md`

### `script_runner`

- `lua_api`
- `list_scripts`
- `read_script`
- `run_script`
- `/os-script`

### `script_author`

- `lua_api`
- `list_scripts`
- `read_script`
- `check_script`
- `save_script`
- `delete_script`
- `run_script`
- `/os-script`

### `mob_spawner`

Tools:

- `list_mobs`
- `spawn_mob`
- `spawn_mob_group`
- `inspect_mob`
- `move_mob`
- `despawn_mob`

Current related tools:

- `search_npc`
- `npc_details`
- `lookup_loot`

### `worldgen`

Disabled for now while the workflow is being reworked.

Backlog: expose worldgen operations as data-driven Java template tools. Worldgen 2 assets are
templates under `Server/HytaleGenerator`; Overseer should inspect, clone, patch, validate, reload,
preview, promote, and roll back through purpose-built template tools.

Planned template tool surface:

- `worldgen_template_docs(topic)`
- `worldgen_asset_list(kind, prefix)`
- `worldgen_asset_read(path_or_id)`
- `worldgen_template_clone_set(template_set, new_id)`
- `worldgen_template_patch(path, patch)`
- `worldgen_template_check_set(paths)`
- `worldgen_modifier_create(id, target, operations)`
- `worldgen_reload()`
- `worldgen_preview(radius_or_instance)`
- `worldgen_promote(paths)`
- `worldgen_rollback(id)`

Current reference:

- `worldgen-2-research.md`
