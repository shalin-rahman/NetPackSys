# T19 — Move the JavaFX viewer from `src/ui-fx/` to top-level `ui-fx/`
Status: DONE | Depends: T04h | RQ: – | Size: M

## Goal
Stop VS Code reporting every ui-fx file as "not on the classpath of project org.example-NetPackSys". To do that, move
the viewer's Maven project out of the root project's source folder, so each file belongs to exactly one project.

## Motivation
Raised 2026-12-15 by the user after T04h. The root `pom.xml` has `<sourceDirectory>src</sourceDirectory>` and hides
ui-fx from javac with `<exclude>ui-fx/**</exclude>`. Maven honours the exclude, so the build was never broken.
VS Code's Java tooling still assigns `src/ui-fx/**` to the root project, as excluded files. As a result, it reports only
syntax errors for those files and the Problems panel shows the warning on each one. No editor setting fixes this: the
source folders themselves must not overlap. A standard `src/main/java` layout for core was considered and rejected. It
touches about 77 files and every `src/core` path in the specs; moving ui-fx touches about 8 code/build files plus doc paths.

## Scope
- Move: `git mv src/ui-fx ui-fx` (history kept). Untracked leftovers: delete `src/ui-fx/target/`. Move
  `packet_analysis_log.txt`/`packet_analysis_live_log.txt` by hand, without reading them.
- Modify (build/code):
  - `pom.xml` (root): drop the `<exclude>ui-fx/**</exclude>` line; keep `tests/**`.
  - `ui-fx/pom.xml`: change the `${project.basedir}/../../docs` and `../../assets` resource dirs to `../docs` and `../assets`.
  - `src/core/llm/LlmConfig.java`: `locateFile`'s repo-root fallback becomes `workingDir/../llm.properties` (was
    `../../`), with its Javadoc.
  - `ui-fx/presenter/UserManual.java`: update the user-facing hint "mvn -q compile in src/ui-fx" and the pom comment.
  - Tests: `src/tests/core/llm/LlmConfigTest.java` and `ui-fx/tests/presenter/LlmSettingsPresenterTest.java` build
    `src/ui-fx` temp dirs; they become `ui-fx` with a one-level fallback.
  - `ui-fx/run_admin.ps1`: check it for relative paths (grep).
- Modify (docs/tools): replace `src/ui-fx` with `ui-fx` in `CLAUDE.md`, `README.md`, `RUNBOOK.md`, `USER_MANUAL_DRAFT.md`,
  `tools/README.md`, `.claude/skills/spec-task/SKILL.md`, `specs/README.md` (the commands and the package-layout block),
  `specs/_context/toolchain.md`, and the Scope/Context/Done-when sections of specs that are not `DONE`. Leave Handoff
  entries as they were written. Also fix CLAUDE.md's "Not on the classpath" bullet: its "permanent on `src/ui-fx`"
  sub-point goes away.
- `docs/USER_MANUAL.md` mentions `src/ui-fx`, but `docs/` is off-limits to agents. Ask the user before editing it,
  or leave it as a user step.
- Out of scope: any multi-module/aggregator pom, the core `src/main/java` layout, renaming packages.

## Contract
- After the move, `git grep -n "src/ui-fx"` matches only Handoff/history lines in specs. There are no matches in code,
  poms, scripts, `CLAUDE.md`, `README.md`, `RUNBOOK.md` or `tools/`.
- `LlmConfig.locateFile(env, workingDir)`: `NPS_LLM_CONFIG` if set, otherwise the first file that exists of
  `workingDir/llm.properties` and `workingDir/../llm.properties`, otherwise `workingDir/llm.properties`. The viewer
  started from `ui-fx/` still reads the repo-root `llm.properties`. The settings dialog delegates to the same method,
  unchanged.
- Root and ui-fx test totals are unchanged by the move (only the paths inside tests change). The baseline after T04h is
  root 213 and ui-fx 170.

## Acceptance tests
1. `LlmConfigTest.locateFile_fallsBackToRepoRootFromUiFxWorkingDir`: work dir `<tmp>/ui-fx`, file at `<tmp>/llm.properties` → found.
2. `LlmConfigTest.locateFile_localFileWinsOverRepoRoot_noneFoundMeansLocal`: the same cases, re-rooted at `<tmp>/ui-fx`.
3. `LlmSettingsPresenterTest.locateConfigFile*`: the same re-rooting; still equal to `LlmConfig.locateFile`.

## Done when
- [x] No other Claude session is running (`ListAgents`). The T04h work is committed, so the move is its own commit.
- [x] `bash tools/mvn.sh clean test` (root) green 213; `bash tools/mvn.sh -q install -DskipTests`;
      `bash tools/mvn.sh -f ui-fx/pom.xml clean verify` green 170, coverage gate met. No new warnings.
- [x] `git grep -n "src/ui-fx"` shows only Handoff/history lines.
- [x] User runs "Java: Reload Projects" (or reopens the folder). Opening `ui-fx/presenter/LlmSettingsPresenter.java`
      shows no "not on the classpath" warning, and getDiagnostics reports real diagnostics for ui-fx files.
- [ ] User runs `mvn javafx:run` from `ui-fx/`. The viewer starts, the user manual opens, and LLM Settings shows the
      repo-root `llm.properties` path.

## Context
`pom.xml`, `src/ui-fx/pom.xml`, `src/core/llm/LlmConfig.java` (`locateFile` only), `src/tests/core/llm/LlmConfigTest.java`
(locateFile tests), `src/ui-fx/presenter/UserManual.java`, `src/ui-fx/tests/presenter/LlmSettingsPresenterTest.java`
(location tests). For the docs, use `git grep -n "src/ui-fx"`; don't read whole docs.

## Handoff
- 2026-12-15: Done in the T04h session at the user's request ("fix it now"), before T04h was committed. Commits need the user's OK,
  so the move and the T04h changes are in one working tree. A whole-folder `git mv src/ui-fx ui-fx` failed with
  "Permission denied": a process, likely the VS Code Java server, held a handle. The 62 tracked files were instead
  `git mv`'d one by one (renames are kept). `src/ui-fx/target` was deleted. The empty `src/ui-fx` folder is still held
  ("busy"); delete it after a reload.
- Root pom: the `ui-fx/**` exclude is gone. ui-fx pom: `../docs`, `../assets`. `LlmConfig.locateFile` fallback is `../`.
  `UserManual` hint text and `ui-fx/README.md` links (`../../specs` → `../specs`) are updated, along with the docs and the
  Scope/Context text of specs that are not DONE (Handoffs untouched). CLAUDE.md's "Not on the classpath" bullet is
  rewritten.
- Tests: root `clean test` **213/213**; ui-fx `clean verify` **170/170**, coverage gate met; only the known noise.
  `git grep src/ui-fx` matches only Handoffs, DONE specs, this spec and `docs/USER_MANUAL.md`. That last one was
  not edited because `docs/` is off-limits; ask the user.
- Open (user): "Java: Reload Projects" (VS Code now shows "Project configuration is not up-to-date with pom.xml"), then
  check that no ui-fx file says "not on the classpath"; delete the empty `src/ui-fx`; run `mvn javafx:run` from `ui-fx/`
  (it should start, open the manual, and show the repo-root `llm.properties` in LLM Settings).
- 2026-12-15 (after commits 497d9f2/737f740): the user reloaded VS Code. getDiagnostics reports no warnings anywhere, and
  `ui-fx/presenter/LlmSettingsPresenter.java` is clean (no "not on the classpath"). Still open: `docs/USER_MANUAL.md` still
  says `src/ui-fx`; the user approved the edit, but the agent's permission rules block `docs/`, so the user edits it. The
  empty `src/ui-fx` folder is still held "busy"; delete it after VS Code restarts. Then `mvn javafx:run` from `ui-fx/`.
- 2026-12-16: `mvn javafx:run` from `ui-fx/` passed: viewer starts, F1 opens the manual, LLM Settings shows the repo-root `llm.properties`. DONE.
  Seen, not fixed (LLM Settings, not T19): every field label is cut to "..."; with a comma list in `api_key_env` the warning says `NPS_LLM_API_KEY` "is used instead of" a list that contains it.
