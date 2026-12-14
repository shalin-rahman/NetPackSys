---
name: spec-task
description: Run one LLM-layer spec task (specs/T0X-*.md) in this NetPackSys repo end-to-end - ask which task, read only its Context, write tests first, implement, verify narrow-then-wide via tools/mvn.sh, and close out by flipping Status in the spec and specs/README.md's index via tools/spec-status.sh. Use when the user says to work on the next spec task, continue the LLM-layer Query Accuracy/Grounded Answer work, says "implement next", or names a task like "do T06".
---

# spec-task

Project: NetPackSys LLM layer (Query Accuracy/Grounded Answer). This skill is a thin wrapper around
`specs/README.md`'s own "Session protocol" (task ordering, Context-reading rule, test-first, narrow-to-wide
verify, Handoff closeout, no subagents) — read and follow that section directly; don't restate it here.
This file adds only the two helper scripts below and a ui-fx verify note.

## What this skill adds

- `tools/mvn.sh <args>` — runs `mvn` with Maven + the Temurin JDK on `PATH` (Git Bash doesn't inherit the
  Windows machine/user PATH the way PowerShell does here). Use it instead of the PowerShell `$env:Path=...`
  prefix from root `CLAUDE.md`.
- `tools/spec-status.sh <TASK_ID> <STATUS>` — flips `Status:` in `specs/<TASK_ID>-*.md` and its matching
  row in `specs/README.md`'s Task index, in one call.
- For the tab-row log / `PacketEvidence` schema, read `specs/_context/log-format.md` instead of
  `TabRowPacketFormatter.java` + the six `core.parser.*` classes, unless the task changes the wire format itself.
- ui-fx tasks only: after root tests pass, also run `bash tools/mvn.sh -f src/ui-fx/pom.xml test`, then
  `... verify` for the 90% JaCoCo gate. Manual `javafx:run` checks need the user — they need a display.

If either script is missing or broken, fall back to the manual steps `specs/README.md` already describes
rather than blocking.
