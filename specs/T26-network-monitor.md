# T26 — Network health monitor + ISP evidence report (ui-fx Tools menu)
Status: IN_PROGRESS | Depends: T21 | RQ: – | Size: L

## Goal
Lightweight, continuous gateway/WAN/DNS/HTTPS health monitoring with LAN-vs-ISP fault separation, stored in SQLite,
plus a deterministic Markdown ISP evidence report, opened from ui-fx **Tools → Network Monitor…**.

## Scope
Create: `src/core/monitor/*` (MonitorConfig, MonitorControl, ProbeActions, SocketProbeActions, CommandRunner, GatewayLocator,
TracerouteParser, PathSnapshotter, ProbeRound, RoundProber, AnomalyDetector, EventTracker, MonitorEvent, SpeedTester,
SqliteMonitorStore, MonitorScheduler, IspReportGenerator, NetworkMonitor), `src/tests/core/monitor/*`,
`ui-fx/presenter/NetworkMonitorPresenter.java`, `ui-fx/NetworkMonitorWindow.java`,
`ui-fx/tests/presenter/NetworkMonitorPresenterTest.java`, `monitor.properties.example`.
Modify (additive only): `SocketTrafficActions.buildDnsQuery` → `public` (reused, body unchanged), `ui-fx/PacketLogViewer.java` (Tools menu item + close on stop), `ui-fx/pom.xml` (JaCoCo exclude
for the window), `.gitignore` (`monitor.properties`), `RUNBOOK.md` (setup section).
Out of scope: CLI entry point, scheduled speed tests, PDF output, any LLM use (user decisions 2026-12-17).

## Contract
- **No LLM** anywhere: detection and the report are deterministic code + templates.
- No new dependency (sqlite-jdbc + JDK only). PreparedStatement only. Probes never throw upward; a failed round is
  counted and skipped, the scheduler thread never dies.
- Config: `NPS_MON_<KEY>` env > `monitor.properties` (`NPS_MON_CONFIG`, else `./` then `../`) > default. Bad values
  fall back to the default and add a warning (never an exception).
- Scope rule: gateway lost / loss > `loss_pct` / avg RTT > `lan_rtt_ms` ⇒ every finding that round is **LAN**;
  else external findings are **WAN**, DNS-only failures are **DNS**. All external targets unreachable (ICMP and TCP)
  ⇒ one `OUTAGE` on `*`. ICMP 100% lost but TCP connect OK ⇒ ICMP filtered, no loss finding.
- Events open on the first bad round and close after 2 consecutive good rounds; `ended_at` = first good round.
- Path snapshot (traceroute + 10 ICMP per responding hop) on WAN event open, ≤ 1 per target per
  `trace_cooldown_minutes`, on its own virtual thread.
- Speed test: manual only, capped bytes, loaded latency measured during the download.
- Retention: rows older than `retention_days` purged at start and daily, then `PRAGMA incremental_vacuum`.
- Report sections: header, executive summary, timeline (ISO-8601 with offset), path snapshots, gateway health
  during each WAN event and overall, DNS, speed tests, methodology.

## Acceptance tests
`MonitorConfigTest`, `GatewayLocatorTest`, `TracerouteParserTest`, `AnomalyDetectorTest`, `EventTrackerTest`,
`SqliteMonitorStoreTest`, `MonitorSchedulerTest`, `SpeedTesterTest`, `IspReportGeneratorTest`,
`NetworkMonitorPresenterTest` (ui-fx). No network, no LLM.

## Done when
- [x] `bash tools/mvn.sh test` green (root baseline 393 + new), no new WARNING/ERROR lines
- [x] `bash tools/mvn.sh -q install -DskipTests` then `bash tools/mvn.sh -f ui-fx/pom.xml verify` green (204 + new, 90% gate)
- [ ] Manual (`javafx:run`): Start → 2 rounds; firewall block ⇒ WAN OUTAGE with healthy gateway; Wi-Fi off ⇒ LAN;
      speed test; 24h report readable

## Context
`src/core/capture/SocketTrafficActions.java`, `TrafficGenerator.java`, `src/core/llm/LlmConfig.java`,
`src/core/security/SqliteAlertStore.java`, `ui-fx/UserManualWindow.java`, `ui-fx/presenter/UserMessages.java`.

## Handoff
**2026-12-17.** All automated checks are green. Status stays IN_PROGRESS until the manual `javafx:run` checks pass.
- **Test counts:** root 452 tests (393 baseline + 59 new in `core.monitor`); ui-fx 217 tests (204 + 13); `mvn verify`
  coverage gate met. The only output noise is the expected sqlite native-access warning.
- **Live smoke (Windows, no admin):** a scratch program called the real probes. The gateway was found via
  `route print`; ICMP, TCP, UDP DNS, system DNS, HTTPS timing and the `tracert` parse all worked.
- **Deviations from the plan:**
  1. Added `core.monitor.MonitorControl`, an interface that `NetworkMonitor` implements and the presenter depends on.
     Mockito cannot mock the final facade on JDK 25, and no ui-fx test used Mockito, so the presenter test uses a
     hand-written fake.
  2. `UserMessages` was not touched. Its classifier maps `ConnectException` to "Can't reach the LLM provider", so
     the presenter builds its own monitor messages (details = exception class name only).
  3. Added an `HTTPS_FAILURE` kind.
  4. Path snapshots run on a virtual thread, not the round thread.
  5. `RoundProber` and `MonitorEvent` were split out of the planned classes.
- **Existing files edited:**
  - `SocketTrafficActions.buildDnsQuery` → `public` (reused by the monitor).
  - `PacketLogViewer`: Tools menu item; `stop()` closes the monitor.
  - `ui-fx/pom.xml`: JaCoCo exclude for the window.
  - `.gitignore`: `monitor.properties`.
  - `RUNBOOK.md`: §10.
- **Open: manual checks (Done-when, third box).** Use the UI-automation memory recipe or by hand.
- **Follow-up:** `docs/USER_MANUAL.md` needs a "Network Monitor" section (agents can't edit `docs/`).
- **Known limits:**
  - ICMP RTT comes from `InetAddress.isReachable` (Windows: real echo; Linux without privileges: TCP port 7
    fallback).
  - The `system` resolver goes through the JVM/OS cache.
  - PDF output is out of scope (no new dependency).
