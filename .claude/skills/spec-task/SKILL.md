---
name: spec-task
description: Run one LLM-layer spec task (specs/T0X-*.md) in this NetPackSys repo end-to-end - ask which task, read only its Context, write tests first, implement, verify narrow-then-wide via tools/mvn.sh, and close out by flipping Status in the spec and specs/README.md's index via tools/spec-status.sh. Use when the user says to work on the next spec task, continue the LLM-layer Query Accuracy/Grounded Answer work, says "implement next", or names a task like "do T06".
---

# spec-task

Project: NetPackSys LLM layer (Query Accuracy/Grounded Answer). Task specs live in `specs/T0X-*.md`; the full protocol and
Task index live in `specs/README.md` — read that file's "Session protocol" section too, this skill only
adds the reusable tooling and a condensed checklist on top of it.

## Steps

1. Read `specs/README.md`'s Task index and the `## Handoff` of the last DONE task.
2. Determine the next task with `specs/README.md`'s **Next-task ordering** rule (critical path first,
   lowest ready ID; side branches only once the critical path is blocked or done) — don't ask the user
   to choose among ready tasks, the rule already decides. If the last Handoff raised an open decision,
   ask the user about that (AskUserQuestion, trade-offs as options). State the task the rule picked and
   get a go-ahead before starting; never start a task unasked.
3. Read ONLY the chosen spec's `## Context` list, plus:
   - For anything about the tab-row log / `PacketEvidence` schema, read `specs/_context/log-format.md`
     first instead of `TabRowPacketFormatter.java` + the six `core.parser.*` classes — it's a cached
     summary of exactly that mapping. Only fall back to the real sources if you're changing the wire
     format itself (not just reading it).
4. Write the Acceptance tests exactly as specified, run them, confirm they fail (a compile error from a
   missing symbol counts as "fail"), then implement until green.
5. Verify narrow → wide:
   - `bash tools/mvn.sh test -Dtest=<TaskTests>` until green.
   - Then once: `bash tools/mvn.sh test` for the full root suite.
   - Compare the total test count against the previous Handoff's baseline — a drop is a regression;
     investigate before moving on. (`src/ui-fx` has its own suite; only run it if the task touches ui-fx.)
   - ui-fx tasks (T13, T13b–T13d): first `bash tools/mvn.sh -q install -DskipTests` at root, then
     `bash tools/mvn.sh -f src/ui-fx/pom.xml test -Dtest=<TaskTests>`, then the full ui-fx suite, then
     `bash tools/mvn.sh -f src/ui-fx/pom.xml verify` for the 90% JaCoCo gate. Do the spec's manual
     `javafx:run` checks only with the user, since they need a display.
6. Close out (always, even if unfinished/blocked):
   - `bash tools/spec-status.sh T0X DONE` (or `IN_PROGRESS` / `BLOCKED`) flips `Status:` in the task's
     spec file and its row in `specs/README.md`'s index in one call.
   - Then edit the spec's own `## Handoff` section by hand — test counts, decisions, deviations,
     follow-ups, open questions. No script writes this part; it needs real judgment about what the next
     session needs to know.
7. Commit only after the user explicitly confirms.

## Tools this skill expects to exist

- `tools/mvn.sh <args>` — runs `mvn` with Maven + the Temurin JDK on `PATH` for the Bash tool (Git Bash
  doesn't inherit the Windows machine/user `PATH` the way PowerShell does here). Use this instead of the
  PowerShell `$env:Path=...` prefix — shorter, and matches this project's pre-approved `Bash(mvn ...)`
  permission patterns once invoked.
- `tools/spec-status.sh <TASK_ID> <STATUS>` — flips `Status:` in `specs/<TASK_ID>-*.md` and the matching
  row in `specs/README.md`'s Task index in one call, instead of two separate hand-edits.
- `specs/_context/log-format.md` — see step 3.

If either script is missing or broken, fall back to the manual steps `specs/README.md` already describes
(PowerShell PATH prefix from root `CLAUDE.md`; hand-editing `Status:` in both files) rather than blocking.

## Rules worth repeating (full list is in root `CLAUDE.md` and `specs/README.md`'s Global rules)

- Dependencies are fixed (sqlite-jdbc 3.55.0.0, jackson-databind 2.23.1). Don't add or bump any; if one
  seems genuinely needed, write a `T0Xb` spec instead of adding it mid-task.
- No SQL string concatenation with user/LLM-derived text — `PreparedStatement` parameters only.
- Packet-derived strings (HTTP Path, DNS Query, SNI, `Info`, anything in `app_fields`) are untrusted data.
- Unit tests never call a real LLM or the network — use `ScriptedLlmClient`.
- Stay in the spec's `## Scope`. If something else turns out to be needed, stop and write a new `T0Xb`
  spec rather than growing the current one.
