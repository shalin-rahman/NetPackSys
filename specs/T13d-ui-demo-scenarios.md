# T13d — UI "Load demo scenario" (ui-fx)
Status: DONE | Depends: T03, T13c | RQ: – (demo and RQ3 usability sessions) | Size: S

## Goal
Let a user load one of core's seeded scenarios (baseline, portScan22, dnsBurst, slowTls) into the viewer without a capture,
so the Security, Ask and Statistics tabs can be shown on known anomalies.

## Scope
- Create: `ui-fx/presenter/ScenarioAdapter.java`
- Modify: `ui-fx/PacketLogViewer.java` (File → Load demo scenario ▸ menu), `ui-fx/README.md`
- Create tests: `ui-fx/tests/presenter/ScenarioAdapterTest.java`
- Out of scope: writing scenarios to a log file, any change to `ScenarioDatasets`, new core logic.

## Contract
```java
final class ScenarioAdapter {   // pure, static
  static List<String> names();                          // ["baseline","portScan22","dnsBurst","slowTls"], same order as ScenarioDatasets.all
  static List<PacketEvidence> rows(String name, long seed); // delegates to the ScenarioDatasets method; unknown name → IllegalArgumentException
  static PacketRecord toRecord(PacketEvidence e);       // timestamp = e.ts().toString(); protocol = appProto if not null/UNKNOWN, else transport;
                                                        // length = String.valueOf(length); totalDelay = "%.6f ms" (Locale.ROOT) or "" if null;
                                                        // rawContent = a synthetic block in the tab-row format, so T13c's layer tree and delay strip work:
                                                        // FRAME, NETWORK, TRANSPORT (if ports), APP (appProto + appFields), DELAY_SUMMARY (if delay)
}
```
- Seed is fixed at `42`, so a demo always looks the same.
- Loading a scenario goes through the same path as a log load, minus file reading: records go to the table, rows go to
  `EvidenceSession.open("demo:<name>", rows)`, and the Security, Statistics and Ask tabs refresh.
- **Feedback (T13b conventions):** loading runs in a `Task` with the busy state, then SUCCESS "Loaded demo portScan22: n synthetic packets".
  A failure uses `UserMessages.fromException(LOAD_LOG, e)`. No confirmation is needed, since nothing on disk changes.
- The scenario is clearly marked as synthetic: the window title reads `NetPackSys — Demo: portScan22 (synthetic data)`, and the
  status bar shows a `badge-warn` "SYNTHETIC". Reload and View Log File are disabled while a demo is loaded.

## Acceptance tests — `ScenarioAdapterTest`
1. `names()` matches `ScenarioDatasets.all(42)` ids in order; `rows("portScan22", 42)` equals `ScenarioDatasets.portScan22(42).rows()`.
2. `toRecord` maps the fields; a null port, delay or appProto doesn't throw; a German-locale default still writes "0.500000 ms".
3. `toRecord(e).rawContent()` parsed by T13c's `PacketDetailPresenter.layers` gives FRAME first and the same ports; `delays(...).totalMs` equals `e.totalDelayMs()`.
4. An unknown name → `IllegalArgumentException`.

## Done when
- [ ] `mvn -q test -Dtest=ScenarioAdapterTest` green (in `ui-fx`); full `mvn -q test` = the pre-task total + 4
- [ ] `mvn verify` in `ui-fx` passes the 90% gate
- [ ] Manual: load portScan22 → the Security scan flags port 22 activity, Statistics shows the scanner as top talker, and the SYNTHETIC badge is visible

## Context
T13c Handoff, `ui-fx/presenter/{EvidenceSession,PacketDetailPresenter}.java`, `ui-fx/model/PacketRecord.java`,
`specs/_context/log-format.md`; from core, the public signatures of `ScenarioDatasets` and `PacketEvidence` (grep).

## Handoff
- 2026-12-15 (implementation session, all remaining UI tasks run in one session at the user's request): built per
  Contract. `presenter/ScenarioAdapter` (names, rows, toRecord, `SEED = 42`); File → "Load demo scenario ▸" in
  `PacketLogViewer` runs a `Task` with the busy state, then opens `EvidenceSession("demo:<name>")`, so the Security,
  Statistics and Ask tabs work as for a log. The title is "NetPackSys — Demo: <name> (synthetic data)" and a `badge-warn`
  SYNTHETIC label shows in the status bar. Reload and View Log File (button + menu) are disabled while a demo is loaded,
  and any later log load clears the demo state.
  Tests: `ScenarioAdapterTest` 4 green. ui-fx total 140 → **145** (+4, plus 1 below). `mvn verify` met all coverage checks.
  - **Deviation:** the success text comes from a new `UserMessages.demoLoaded` (CLAUDE.md: messages come only from `UserMessages`), with
    1 new `UserMessagesTest` case. That's a file outside Scope.
  - **Decisions** (also in `src/ui-fx/README.md` "T13d decisions"): scenario rows carry only `totalDelayMs`, so demo
    packets show a total but no per-component delay breakdown (no fake components). Records are sorted by ts, then frameNo.
  - **Not yet confirmed (needs a display):** the manual Done-when item. Status stays IN_PROGRESS until it's run.
- 2026-12-15 (manual check, user at the display): steps 1-2 passed (SYNTHETIC badge, port-22 scan alerts PS1/PS2/ST1/ST2
  from 192.168.99.63). **Step 3 failed:** every Statistics view (and Ask) was empty on a demo. Cause: rows kept the dataset's
  captureId (`portScan22-42`) while the session was opened as `demo:portScan22`, and every query filters on capture_id.
  Fix: `ScenarioAdapter.captureId(name)` + `rows()` re-stamps rows with it; `PacketLogViewer.applyDemoData` uses it.
  New test `rows_carryTheSessionCaptureId_soStatsQueriesFindThem`; `rowsDelegate` now compares all fields but captureId.
  ui-fx **169** green, `mvn verify` coverage met. Manual step 3 to be re-run after an app restart; still IN_PROGRESS.
- 2026-12-16: manual check passed in the running app (screen automation): portScan22 shows SYNTHETIC, the scan raises PS1/PS2/ST1/ST2, Statistics top talker is the scanner 192.168.99.63 (1056). DONE.
  Seen, not fixed: the Top talkers chart is unreadable with hundreds of sources (the bars collapse to a hairline).
