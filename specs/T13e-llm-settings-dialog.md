# T13e — LLM settings dialog (ui-fx)
Status: DONE | Depends: T04e | RQ: – | Size: M

## Goal
Let a user configure the LLM provider from the viewer by picking from lists instead of hand-editing
`llm.properties`. Every setting with a known set of values is a selection. Only a custom model name and a
custom endpoint URL stay typeable. The dialog explains where the key comes from and which env vars override the
file, and it can test the connection. It never asks for or stores the key itself.

## Scope
- New: `src/ui-fx/presenter/{LlmSettings,LlmSettingsPresenter,PropertiesLines}.java` (all logic, unit-tested,
  under the 90% gate), `src/ui-fx/LlmSettingsDialog.java` (thin JavaFX view).
- Modify: `src/ui-fx/PacketLogViewer.java` (toolbar button only).
- Tests: `src/ui-fx/tests/presenter/{LlmSettingsPresenterTest,PropertiesLinesTest}.java`.
- Out of scope: any change to `core.llm` resolution rules, T13's Ask panel, UserMessages (arrives with T13b).

## Contract
- Selections: provider (all `LlmConfig.Provider` values, friendly labels); model (editable list of suggested
  models per provider); API key variable (provider default, `NPS_LLM_API_KEY`, the provider's standard var,
  and any `*_API_KEY` var present in the environment, names only); reasoning effort (default/low/medium/high/none);
  timeout and max attempts as spinners. URL is free text: required only for `OPENAI_COMPATIBLE`.
- Save updates `llm.properties` line by line: it keeps comments and unrelated lines, replaces active `key=` lines,
  removes keys set back to their default, and appends new keys. It never writes `api_key` or a key value.
- The config file is `NPS_LLM_CONFIG`, else the first existing `./llm.properties` or `../../llm.properties` (the
  viewer runs from `src/ui-fx`), else `./llm.properties`.
- Key status mirrors `LlmConfig.resolve`: `NPS_LLM_API_KEY` wins, then `api_key_env`, then the provider's var.
  Any `NPS_LLM_*` env var that overrides a dialog choice is listed as a warning (key values are never shown).
- Test connection resolves the effective config with `LlmConfig.resolve(env, file)` and sends one tiny request
  through `LlmClientFactory.create`. Failures map to fixed, friendly messages by status code, never raw exception
  text.

## Done when
- [x] Presenter tests green; `mvn -q test` in `src/ui-fx` green; root suite unchanged (171)
- [x] Dialog opens from the toolbar, saves, and re-opens with the saved values

## Context
`src/core/llm/LlmConfig.java`, `src/core/llm/LlmClientFactory.java`, `llm.properties.example`,
`src/ui-fx/PacketLogViewer.java`, `src/ui-fx/presenter/LogPresenter.java`.

## Handoff
- 2026-12-13: Built per Contract. Toolbar button "LLM Settings..." opens `LlmSettingsDialog`. Provider, model (editable), key var, reasoning effort are ComboBoxes; timeout/attempts are Spinners; only URL is a text field (labelled optional unless the provider needs it).
- Also added `modelAfterProviderChange` (switching provider keeps the model only if the new provider offers it)
  and `fromDefaults`. Test connection runs on a daemon `Task` and maps `LlmException` status codes to fixed text.
- Tests: `LlmSettingsPresenterTest` 15 + `PropertiesLinesTest` 2. ui-fx `mvn test`: 46/46 green. Root 171/171.
  `mvn verify`: presenter package passes the 90% gate. The gate still fails only for the default package
  (`PacketLogViewer`/`LlmSettingsDialog`, 0% — `PacketLogViewer` already had no tests, so this predates T13e).
- 2026-12-14 (manual verification, during T13b's verification pass): confirmed by the user — opened from the
  toolbar (now also Tools → LLM Settings… after T13b moved it into a menu), changed a value, saved, closed and
  reopened the dialog, and the change was still there.
- For T13: the viewer runs from `src/ui-fx`, but `LlmConfig.load()` only looks at `./llm.properties`, so the Ask
  panel won't see the repo-root file this dialog edits. Either reuse `LlmSettingsPresenter.locateConfigFile` and pass
  `NPS_LLM_CONFIG`, or teach `LlmConfig.load()` the same lookup.
