# T13j — UI defect fixes from the 2026-12-16 manual pass
Status: DONE | Depends: T13c, T13e, T13g | RQ: – | Size: M

## Goal
Fix the four viewer defects seen while running the manual checks of T13d/T13f/T13g/T19.

## Scope
- Modify: `ui-fx/LlmSettingsDialog.java`, `ui-fx/presenter/LlmSettingsPresenter.java`,
  `ui-fx/presenter/ReplayModel.java`, `ui-fx/view/ReplayPane.java`, `ui-fx/view/StatsPane.java`
- Tests: `ui-fx/tests/presenter/LlmSettingsPresenterTest.java`, `ReplayModelTest.java`
- Out of scope: core, what the statistics or replay count, any new control.

## Contract
1. LLM Settings: every field label is shown in full, whatever the length of the key-variable list.
2. `keyStatus`: when `NPS_LLM_API_KEY` is set and `api_key_env` is a list that **contains** it, the status is ok:
   `Key found in NPS_LLM_API_KEY, which is tried first.` A list or name without it keeps the existing warning.
3. `ReplayModel.group(r, maxNodes)`: still one node per target up to `maxNodes`, else one per host. **New:** with more
   than `maxNodes` hosts, keep the `maxNodes - 1` hosts with the most packets (ties: first seen), in first-seen order,
   and merge the rest into a last node `N other hosts`. The labels never exceed `maxNodes`.
   `ReplayPane` draws at most 16 nodes and is wide enough for their labels.
4. Statistics bar charts (top talkers, port activity): bars are visibly thick and all (≤ 10) categories are labelled.

## Acceptance tests
- `LlmSettingsPresenterTest`: a list containing `NPS_LLM_API_KEY` (first or later) is ok with the message above.
- `ReplayModelTest`: (a) 5 hosts, `maxNodes` 3 → the 2 busiest in first-seen order + `3 other hosts`, and every
  target maps into those 3 nodes; (b) the existing host-grouping case now passes `maxNodes` 3 (it has 3 hosts).

## Done when
- [x] ui-fx `mvn -q test` green and `mvn verify` keeps the 90% gate
- [x] Manual: LLM Settings labels and key status; dnsBurst replay readable; top talkers bars visible

## Context
The Scope files; `LlmConfig.primary`/`profile` for the key order.

## Handoff
- 2026-12-16: DONE. ui-fx 172 tests (+2; both failed first), `clean verify` met the 90% gate. Checked on screen: full labels and ok key
  status; PS2 and `dnsBurst` replays readable (busiest hosts + "N other hosts"); top talker bars solid, all 10 labelled.
  Port activity uses the same chart method and was not looked at separately.
  Decisions: `ReplayPane` now draws 16 nodes (was 24) in a 760 px wide pane. One T13g test now passes `maxNodes` 3 instead of 2 (3 hosts).
  Correction: the Top talkers chart was never drawing "hundreds of sources" (it caps at 10); the hairline was JavaFX's default bar gaps.
