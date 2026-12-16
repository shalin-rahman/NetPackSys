# T13i — LLM settings: one config-file location, and saved settings take effect
Status: DONE | Depends: T13e | RQ: – | Size: S

## Goal
The LLM settings dialog edits the same `llm.properties` that `LlmConfig.load()` reads, and a saved change is
used by the next Ask without restarting the viewer.

## Motivation
Raised 2026-12-14 by a whole-codebase code review (findings 5 and 6, confirmed against the code the same day).
1. **Two locators disagree.** `LlmSettingsPresenter.locateConfigFile` uses `NPS_LLM_CONFIG`, then the first
   existing of `./llm.properties` and `../../llm.properties`. `LlmConfig.load()` uses only `NPS_LLM_CONFIG`, then
   `./llm.properties`. Under `mvn javafx:run` (working dir `ui-fx`) with the file at the repo root (where it
   is today), the dialog loads, saves and "Test connection"s `../../llm.properties` successfully, but the Ask
   client never reads it.
2. **The client is built once.** `PacketLogViewer.rebuildAskService` creates `askLlm` only when it is null, and
   nothing resets it after the dialog saves. A provider or model change is ignored until restart.
   `askLlmConfigError` is never cleared either. A later log load does retry a failed client (`askLlm` is still
   null), but the stale error string stays.

## Open decision (ask at session start)
Which locator wins?
- **Move the fallback into core (recommended):** `LlmConfig` gets the `../../llm.properties` fallback too,
  and `LlmSettingsPresenter.locateConfigFile` delegates to it. `mvn javafx:run` then works with the root file.
- **Drop the fallback from the UI:** simpler, but the dialog then edits an empty `ui-fx/llm.properties`.
  Users would have to set `NPS_LLM_CONFIG` or copy the file.

The Contract assumes the first.

## Scope
- Modify: `src/core/llm/LlmConfig.java` (a public static `Path locateFile(Map<String,String> env, Path workingDir)`
  that `load()` uses), `ui-fx/presenter/LlmSettingsPresenter.java` (`locateConfigFile` delegates to it),
  `ui-fx/PacketLogViewer.java` (dialog save → reset the Ask client)
- Tests: `src/tests/core/llm/LlmConfigTest.java`, `ui-fx/tests/presenter/LlmSettingsPresenterTest.java` (add cases)
- Out of scope: the env-var-over-file precedence and the API-key handling (unchanged; keys never go in files).

## Contract
- `LlmConfig.locateFile(env, workingDir)`: if `NPS_LLM_CONFIG` is set, return that path (`load()` still throws if
  it is missing). Otherwise return the first existing of `workingDir/llm.properties` and
  `workingDir/../../llm.properties`, and if neither exists, `workingDir/llm.properties`. `load()` =
  `locateFile(System.getenv(), Path.of("").toAbsolutePath())` and then reads it as today.
- `LlmSettingsDialog` exposes a save callback (a `Runnable onSaved`, or whatever its current API makes simplest;
  record it in the Handoff). `PacketLogViewer` uses it to set `askLlm = null` and `askLlmConfigError = null`,
  then calls `rebuildAskService()` if an evidence session is open. An Ask already running keeps its old client.
- `rebuildAskService` clears `askLlmConfigError` when the client builds successfully.

## Acceptance tests
`LlmConfigTest`:
1. `@TempDir` layout `root/llm.properties` + `root/ui-fx/` as the working dir → `locateFile` returns the root
   file.
2. With `./llm.properties` present as well, it wins over the `../../` fallback.
3. `NPS_LLM_CONFIG` set → that path, even when the others exist.

`LlmSettingsPresenterTest`:

4. `locateConfigFile` returns exactly what `LlmConfig.locateFile` returns for the same env and dir (cases 1-3
   through the presenter).

## Done when
- [ ] `bash tools/mvn.sh -q test -Dtest=LlmConfigTest` green, root `mvn -q test` green, `install -DskipTests`
- [ ] ui-fx `-Dtest=LlmSettingsPresenterTest` green, full `mvn -q test` green, `mvn verify` keeps the 90% gate
- [ ] Manual (needs a display; leave to the user): `mvn javafx:run` → Tools → LLM Settings shows the root file's
      values; change the model and save → the next Ask's transparency pane shows the new model, with no restart

## Context
- `src/core/llm/LlmConfig.java` lines 60-90, `src/core/llm/LlmClientFactory.java`
- `ui-fx/presenter/LlmSettingsPresenter.java` lines 55-75, `ui-fx/LlmSettingsDialog.java` (save path only)
- `ui-fx/PacketLogViewer.java` lines 320-326 and 888-945
- `specs/T13e-llm-settings-dialog.md` Handoff (origin of the `../../` fallback)

## Handoff
- 2026-12-15 (implementation session; open decision answered by the user: **move the fallback into core**):
  `LlmConfig.locateFile(env, workingDir)` (NPS_LLM_CONFIG, trimmed; else ./llm.properties; else ../../llm.properties;
  else ./llm.properties) is now what `load()` uses; `LlmSettingsPresenter.locateConfigFile` delegates to it (its unused
  `FILE_NAME` constant was removed). **Save callback API:** `LlmSettingsDialog.show(owner)` now returns `boolean`
  (true = saved). `PacketLogViewer.onLlmSettingsSaved()` sets `askLlm`/`askLlmConfigError` to null, calls `rebuildAskService()`
  if a session is open, then `AskPane.onLlmSettingsChanged()` (new, public, a no-op while an Ask is running, so that answer
  keeps its old client). `rebuildAskService` clears the error on success and drops a stale `askService` on failure.
  Tests: `LlmConfigTest` +3 (14 green), `LlmSettingsPresenterTest` +1 (18 green). Root total **188**, ui-fx **163**. `mvn verify`
  met all coverage checks.
  - **Deviation:** `view/AskPane.java` (one small public method) is outside Scope. Without it, the Ask tab would keep showing
    the old "LLM not configured" banner after a successful save until the next log load.
  - **Not yet confirmed (needs a display):** the manual Done-when item (change the model, save, then the next Ask shows the
    new model with no restart). Status stays IN_PROGRESS until it is run.
- 2026-12-15 (T19): the viewer moved to top-level `ui-fx/`, so the repo-root fallback is now `workingDir/../llm.properties`
  (was `../../`). The manual check runs `mvn javafx:run` from `ui-fx/`.
- 2026-12-16 (manual check, screen automation): a default launch shows the repo-root `llm.properties` values (dialog
  cancelled). On a scratch config via `NPS_LLM_CONFIG` with a local stub, saving a new model made the next Ask use it with
  no restart. DONE.
