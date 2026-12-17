---
name: spec-task
description: Run one NetPackSys LLM-layer spec task (specs/T*.md) end-to-end via specs/README.md's Session protocol. Use when the user says to work on the next spec task, continue the Query Accuracy/Grounded Answer work, says "implement next", or names a task like "do T06".
model: sonnet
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
- ui-fx tasks only: after root tests pass, run `bash tools/mvn.sh -q install -DskipTests`, then
  `bash tools/mvn.sh -f ui-fx/pom.xml verify` once (tests plus the 90% JaCoCo gate), filtering output
  as README step 4 does. Manual `javafx:run` checks need the user — they need a display.
  Don't take or read screenshots to check the UI yourself; list in the Handoff what the user
  should look at, and ask them.

## Reading budget
- Invoking this skill is the go-ahead; this overrides README step 0's "get the go-ahead". If the user
  names a task ("do T06"), skip the next-task rule and the last DONE task's Handoff, and only check
  that its Depends are DONE. Otherwise pick the task by the next-task rule, state it in one line, and
  start in the same turn. Stop to ask only if the last Handoff raised an open decision.
- To apply the next-task rule, don't read the Task index. List candidates with
  `grep -nE '\| (TODO|IN_PROGRESS) +\|' specs/README.md`, then grep only the rows named in their
  Depends column (`grep -nE '^\| (T0X|T0Y) ' specs/README.md`).
- README: read only the "Session protocol" section and grep the Task index row you need
  (`grep -n "| T0X " specs/README.md`), not the whole file.
- Task spec: read up to `## Handoff` (`sed -n '1,/^## Handoff/p'`), then only the latest
  Handoff entry (`tail -n 25`). Read older entries only when the latest one points to them.
- Handoff: append one entry of 10 lines or fewer per session; don't restate earlier entries.

## Session budget
- If the task's tests are not green after about 40 tool calls, stop:
  run `bash tools/spec-status.sh T0X IN_PROGRESS`, write the Handoff (what's done,
  what fails, next step), and propose a `T0Xb` split instead of pushing on.

If either script is missing or broken, fall back to the manual steps `specs/README.md` already describes
rather than blocking.
