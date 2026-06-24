# Overseer Tool Training Loop

Purpose: develop one small Overseer tool at a time, with only that tool visible to the model, a matching prompt, and a repeatable runtime check.

## Tool Shape

A focused tool should do one job:

- One verb: read, search, place, preview, confirm, undo, or report. Do not combine workflow steps.
- One clear trigger: the description should tell the model when to use this tool and when not to.
- One bounded schema: prefer explicit integers, enums, and object arrays over free text.
- One stable result contract: return compact JSON for read tools and a concise status JSON for write tools.
- One safety boundary: read tools must not mutate; write tools must validate before changing the world.
- One runtime case: every promoted tool gets a `/os-smoke tool <name>` case.

Avoid broad helper tools whose description says "use this for many things." If a tool needs a paragraph of caveats, split it or tighten the purpose.

## Training Config

Use explicit allowlist mode while training:

```json
{
  "active-profile": "eyesight-sonar-training",
  "tools": {
    "default-enabled": false
  },
  "context": {
    "hytale-lore": { "enabled": false },
    "world-info": { "enabled": false },
    "player-info": { "enabled": false },
    "lidar": { "enabled": false }
  },
  "profiles": {
    "eyesight-sonar-training": {
      "tool": {
        "query_surroundings": { "enabled": true }
      }
    }
  },
  "tool": {
    "list_commands": { "enabled": false },
    "exec_command": { "enabled": false }
  }
}
```

The checked-in starter file is `overseer-config.tool-training.example.json`.

Normal dev saves can keep `tools.default-enabled=true`; the training loop should use `false` so only the tool under test is advertised. The first eyesight pass also disables `player-info` and `lidar`, because those provide the raycast-style gaze path that will get a separate pointing pass.

## Training Prompt

The runtime tool case uses this system posture:

```text
TOOL TRAINING MODE: exactly one Overseer tool is under evaluation.
Use the named tool once when the case asks for it.
Do not use any tool not named in the case.
Every final reply must start with TOOL_OK if the expected tool call succeeded and the tool result was sufficient, or TOOL_WARN if the tool was unavailable, disabled, failed, or insufficient.
Keep the final reply to one concise diagnostic sentence after the prefix.
```

Each tool case adds a concrete task. The first case is:

```text
Use query_surroundings exactly once as sonar sight to scan what is immediately around me. Then answer with one or two concrete observations from the tool result. Do not call any other tool and do not use raycast, lidar, pointing, highlighting, or status behavior for this case.
```

## Current Queue

1. `eyesight.sonar` - active: `query_surroundings`
2. `pointing.raycast` - next: exact look target / crosshair referent
3. `highlighting` - later: `highlight_volume`, `list_highlights`, `clear_highlight`
4. `working_status` - later: report what the Overseer is doing and what remains

## Tool Charters

```yaml
- name: query_surroundings
  focus: eyesight.sonar
  status: active
  core_reason: Give the model a real world-backed 3D surface snapshot instead of letting it guess what is around the player.
  problem_solved: Answers "what is immediately around me?" with reachable open space, visible boundary blocks, notable nearby objects, and compact scan diagnostics.
  llm_should_use_when:
    - The task asks what is around the player.
    - The player wants a room, cave, building footprint, or nearby structure read.
    - The model needs a first world observation before deciding what to do next.
  llm_should_not_use_when:
    - The task is exact crosshair pointing or "that block over there"; reserve that for the raycast pointing pass.
    - The task is long-range terrain planning; reserve that for terrain/route tools.
    - The task is marking a result visually; reserve that for highlighting.
  required_args: []
  optional_args:
    - radius
    - camera_distance
    - center_x
    - center_y
    - center_z
  default_strategy: Call with no args for the first eyesight test so the tool scans around the calling player.
  disabled_while_testing:
    contexts:
      - player-info
      - lidar
    tools: all except query_surroundings
  success_signal: /os-smoke reports PASS expected=query_surroundings observed=query_surroundings, and the final reply starts with TOOL_OK.
  failure_modes:
    - observed=none means the prompt did not trigger the tool or the tool was not advertised.
    - observed=<other> means the config/profile exposed too much.
    - tool error means the tool behavior or world-thread scan failed before prompt tuning matters.
  runtime_tests:
    - /os-smoke tool query_surroundings
```

## Runtime Check

After deploy/restart with the training config active:

```text
/os-smoke tool query_surroundings
```

Expected output:

- Chat shows `[tool-training] PASS expected=query_surroundings observed=query_surroundings`.
- The final reply starts with `TOOL_OK`.
- Server logs include `[tool-training] start`, `[pipeline #N]`, `[tool-registry] query_surroundings ok`, and `[tool-training] complete`.

If the result is WARN:

- `observed=none`: the prompt did not trigger the tool, the tool is disabled, or the intent classifier did not choose a profile that allows it.
- `observed=<other>`: the prompt or profile allows too much.
- Tool error in logs: fix the tool behavior before tuning the prompt.

## Adding The Next Tool

1. Add the tool with a narrow `name`, `description`, and JSON schema.
2. Add a training profile in `overseer-config.tool-training.example.json` with only that tool enabled.
3. Add one `ToolTrainingCaseDeck.Entry`.
4. Deploy with `tools.default-enabled=false` and that profile active.
5. Run `/os-smoke tool <name>`.
6. Inspect chat verdict and server logs.
7. Only broaden prompts/profiles after the one-tool case is stable.
