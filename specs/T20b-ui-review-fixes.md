# T20b — ui-fx fixes from the 2026-12-16 branch review
Status: DONE | Depends: T13j | RQ: – | Size: M

## Goal
Remove the UI races and misleading messages the 2026-12-16 branch review found, so a second load can't overwrite
a newer one, Statistics never shows the previous log, and the admin launcher starts on this machine.

## Motivation
Same `/code-review high` of `dev_UI_llm` vs `master` as T20; each finding checked against the code 2026-12-16.

| # | Where | Finding | Severity |
|---|-------|---------|----------|
| 1 | `PacketLogViewer:1652` `setBusy` | Only New Capture / Open / Reload are disabled; Recent and Demo menus stay live, so two loads race (last to finish wins, closes the expected evidence session). `setDemoScenario` re-enables Reload during a capture. | important |
| 2 | `view/StatsPane:157` `load()` | No generation check (AskPane has one): an older stats task can render the previous capture's table after a new log loads. | important |
| 3 | `run_admin.ps1:9-16` | Hard-coded `JAVA_HOME=C:\Users\HabiburRahmanShalin\.jdks\openjdk-25.0.1` and `C:\apache-maven-3.9.11-bin`; neither exists here (Temurin 25 + Maven 3.9.16 on PATH) → elevated launch fails. | important |
| 4 | `PacketLogViewer:1105` `rebuildAskService` | Any `RuntimeException` from `LlmClientFactory.fromEnvironment()` becomes "set NPS_LLM_API_KEY and NPS_LLM_MODEL", hiding a bad timeout/provider/fallback/config path. | nit |
| 5 | `presenter/StatsPresenter:120` | Drill-down runs one query + new SQLite connection per result row (up to 1000) → long busy state on Hosts. | nit |

## Scope
- Modify: `ui-fx/PacketLogViewer.java`, `ui-fx/view/StatsPane.java`, `ui-fx/run_admin.ps1`,
  `ui-fx/presenter/StatsPresenter.java`, `ui-fx/presenter/UserMessages.java`
- Modify tests: `ui-fx/tests/presenter/StatsPresenterTest.java`, `ui-fx/tests/presenter/UserMessagesTest.java`
- Out of scope: core changes (T20), the generator checkbox (T21), any new UI feature.

## Contract
1. `setBusy` also disables `recentMenu` and `demoMenu`; `setDemoScenario` only enables Reload when `busyJobs == 0`.
   Each log load gets a generation number; a load whose generation is stale on completion is dropped (its store closed).
2. `StatsPane.load()` copies AskPane's `AtomicLong generation` pattern; stale results are discarded.
3. `run_admin.ps1` sets nothing when `java`/`mvn` resolve on PATH (after the CLAUDE.md PATH refresh); otherwise
   prints one line naming what is missing and exits non-zero. No user-specific paths.
4. The Ask config error comes from `UserMessages.fromException(Operation.ASK, e)` (it already classifies `NPS_LLM_*`
   `IllegalStateException`s), falling back to "LLM not configured — check Tools → LLM Settings".
5. `StatsPresenter` computes drill-down frames in one grouped query (`count(*)=1` → `min(frame_no)`), one connection.

## Acceptance tests
1. `UserMessagesTest`: an `IllegalStateException("NPS_LLM_TIMEOUT_SECONDS ...")` maps to a timeout-specific message, not the key/model one.
2. `StatsPresenterTest`: Hosts on a 300-host fixture returns the same drill-down frames as before, via one query (count executor calls through the existing seam).
3. Existing 180 ui-fx tests stay green; `mvn verify` keeps the 90% gate.

## Done when
- [x] Tests green; `mvn verify` in ui-fx passes; no new console WARNING/ERROR.
- [x] Manual (`javafx:run`): open a large recent log, pick a demo while it loads → menus disabled, no overwrite;
      switch logs while Statistics → Top talkers runs → only the new log's talkers show.
- [x] Manual: `run_admin.ps1` from a fresh elevated PowerShell starts the viewer.

## Context
- The five files above (grep `setBusy`, `setDemoScenario`, `generation`, `rebuildAskService`, `singleFrameFor`
  instead of reading `PacketLogViewer` whole). `specs/T13b-ui-polish.md` → "Feedback, errors and progress".

## Handoff
**2026-12-16 — DONE (code + manual checks).** Root 286 green; ui-fx `verify` 187 green (180 + 7 new), 90% gate met; no new WARNING/ERROR (Mockito agent + javafx POM warnings pre-exist).
- #1 `setBusy` disables `recentMenu`/`demoMenu` (now a field); `setDemoScenario` keeps Reload off while `busyJobs > 0`. `loadGeneration` (FX-thread long) on log + demo loads; a stale success closes its store (`closeStale`), a stale failure is ignored.
- #2 `StatsPane`: `AtomicLong generation`, bumped by `load()` and `onLogChanged()`; stale results/errors dropped.
- #3 `run_admin.ps1`: refreshes PATH from Machine+User, checks `java`/`mvn`, else one line + key press + `exit 1`. Parses; both resolve here.
- #4 Deviation: new `UserMessages.askConfigError(e)` (classified title + " — check Tools → LLM Settings") instead of the full `fromException` card, since `llmConfigError()` is one line. Timeout rule matches `IllegalStateException` and `IllegalArgumentException` (LlmConfig throws the latter for bad ints).
- #5 Deviation: no executor seam existed; added package-private `StatsPresenter.QueryRunner` + constructor. Drill-down is one `GROUP BY … HAVING count(*)=1` query (UNION ALL of transport/app_proto for Protocol breakdown).
- To flip DONE, user checks: (a) open a large Recent log, Recent/Demo menus greyed while loading; (b) switch logs while Statistics → Top talkers runs → only new log shows; (c) `ui-fx\run_admin.ps1` from a fresh elevated PowerShell starts the viewer.
- Manual checks passed 2026-12-16 (agent-driven via UIA, synthetic logs only): (a) during a 250k-packet load, Recent + Load demo scenario + Open/Reload greyed, load not overwritten; (b) Top talkers showed only the newly loaded log's hosts (172.16.*, none of the old 10.9.*); (c) `run_admin.ps1` after UAC → viewer running elevated.
- Note: a stats load now also greys the load entry points, so the (b) race is unreachable from the menus; the generation guard covers capture-completion loads.
- Follow-up (out of scope, not filed): a 250k-packet log makes the FX thread unresponsive for minutes while it lays out the Delay Analysis TextArea (one line per packet, ~3.9 GB heap); it recovers afterwards (user saw it come back). Pre-existing.
