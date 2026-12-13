# T13d — UI "Load demo scenario" (ui-fx)
Status: TODO | Depends: T03, T13c | RQ: – (demo and RQ3 usability sessions) | Size: S

## Goal
Let a user load one of core's seeded scenarios (baseline, portScan22, dnsBurst, slowTls) into the viewer without a capture,
so the Security, Ask and Statistics tabs can be shown on known anomalies.

## Scope
- Create: `src/ui-fx/presenter/ScenarioAdapter.java`
- Modify: `src/ui-fx/PacketLogViewer.java` (File → Load demo scenario ▸ menu), `src/ui-fx/README.md`
- Create tests: `src/ui-fx/tests/presenter/ScenarioAdapterTest.java`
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
- [ ] `mvn -q test -Dtest=ScenarioAdapterTest` green (in `src/ui-fx`); full `mvn -q test` = the pre-task total + 4
- [ ] `mvn verify` in `src/ui-fx` passes the 90% gate
- [ ] Manual: load portScan22 → the Security scan flags port 22 activity, Statistics shows the scanner as top talker, and the SYNTHETIC badge is visible

## Context
T13c Handoff, `src/ui-fx/presenter/{EvidenceSession,PacketDetailPresenter}.java`, `src/ui-fx/model/PacketRecord.java`,
`specs/_context/log-format.md`; from core, the public signatures of `ScenarioDatasets` and `PacketEvidence` (grep).

## Handoff
