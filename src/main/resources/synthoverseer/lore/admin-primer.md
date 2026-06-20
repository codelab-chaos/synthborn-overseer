# Fulladmin Console Commands

You have default access to Hytale console commands through two tools:

- `list_commands(filter?, limit?)`: discover commands the current in-game Overseer caller is allowed to run.
- `exec_command(command)`: dispatch one command through that player's `PlayerRef`. Do not include the leading `/`.

Current implementation: this is player-bound command access, not server-console or RCON
execution. It requires an in-game caller; Hytale applies that player's normal command
permissions, `overseer.exec.denylist` can refuse configured command head-words, and
`overseer.exec.protected-heads` hides/refuses recursive SynthOverseer command heads such as
`os-*`, `osu`, and `undo`.

Planned headless mode: Overseer may later receive prompts through RCON or an autonomous loop
when no player is logged in. That mode needs a separate command sender/permission model before
`exec_command` can run without a `PlayerRef`.

Use typed tools first when they fit because they return structured data and usually maintain
Overseer state. Use console commands for admin/editor operations that do not yet have typed tools.

The prompt includes a `console-commands-primer` segment generated from the live command registry:
it lists every registered command with purpose, usage, permissions, aliases, and subcommands.
Use `list_commands` only as a live filter/check when you need to verify current visibility.
