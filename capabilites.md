# Overseer Capabilities

## Purpose

This is the superset list of capabilities this project has, wants, or is considering.

If any capability below is not confirmed as implemented, it must have one or more story entries in `overseer-sprint-board.md`. The sprint board tracks the work needed to create, verify, close, or intentionally drop that capability.

Use this file as the capability inventory. Use `overseer-sprint-board.md` as the living backlog, progress board, and completed-story ledger.


## ## Capability Inventory

Unfinished capabilities stay above the divider. When a capability is complete and verified, move it below the divider.


### [ ] an open ai interface configuration should be configurable with a config of some sort

### [ ] on start-up a health status connection to the llm would be made and logged 

### [ ] console command /os status should show the LLM system status in chat

### [ ] /os {prompt} [enter] should send a chat message to the llm interface and OS should respond inline in console. 

### [ ] overseer llm is given guidance to add memeories to a file unique to the player
So for SynthOverseer, if you want conversation memory or prompt/response logs:

<save>/mods/synthoverseer/
  conversations/<player-uuid>.json     # per-player chat history
  prompts.log                          # append-only debug log



---