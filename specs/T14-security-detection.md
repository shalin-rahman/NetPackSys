# T14 — Security detection: port-scan & suspicious-traffic alerts
Status: DONE | Depends: T01, T03 | RQ: 1,2 | Size: M

## Goal
Detect port scans and suspicious-port traffic from stored packet evidence, and persist each
finding as an evidence-linked alert that separates the observed fact from its interpretation.

## Scope
- Create in `src/core/security/`: `AlertType`, `SecurityAlert`, `SecurityDetector`, `PortScanDetector`,
  `SuspiciousTrafficDetector`, `SqliteAlertStore`
- Create tests: `src/tests/core/security/PortScanDetectorTest.java`, `SuspiciousTrafficDetectorTest.java`,
  `SqliteAlertStoreTest.java`
- Out of scope: event correlation across multiple alerts into one incident (T14b), NL querying of
  alerts (needs a `QuerySpec`/`QueryCompiler` extension — T14c), surfacing alerts in grounded
  explanations or the UI (T09/T13 extensions), wiring detectors into live capture.

## Contract
```java
package core.security;

public enum AlertType { PORT_SCAN, SUSPICIOUS_TRAFFIC }

public record SecurityAlert(String alertId, AlertType type, Instant detectedAt,
    String sourceIp, String targetIp /* null when the alert spans many targets */,
    String observedFact, String explanation, double confidence,
    List<Long> evidenceFrameNos) {}

public interface SecurityDetector { List<SecurityAlert> detect(List<PacketEvidence> rows); }

public final class PortScanDetector implements SecurityDetector {
  public PortScanDetector();                                             // defaults below
  public PortScanDetector(int minDistinctPorts, int minDistinctHosts, Duration window);
  public List<SecurityAlert> detect(List<PacketEvidence> rows);
}

public final class SuspiciousTrafficDetector implements SecurityDetector {
  public static final Set<Integer> DEFAULT_WATCHLIST; // {23, 445, 3389, 4444, 6667}
  public SuspiciousTrafficDetector();
  public SuspiciousTrafficDetector(Set<Integer> watchlistPorts);
  public List<SecurityAlert> detect(List<PacketEvidence> rows);
}

public final class SqliteAlertStore implements AutoCloseable {
  public SqliteAlertStore(Path dbFile);                          // same file T01 uses; creates tables if absent
  public void insertAll(String captureId, List<SecurityAlert> alerts); // one transaction
  public long count(String captureId);
  public Connection openReadOnly() throws SQLException;          // mode=ro + PRAGMA query_only=ON
}
```
Schema (new tables in the same db file T01 writes to):
- `alerts(capture_id TEXT, alert_id TEXT, type TEXT, detected_at_ms INTEGER, source_ip TEXT,
  target_ip TEXT, observed_fact TEXT, explanation TEXT, confidence REAL, PRIMARY KEY(capture_id, alert_id))`
- `alert_evidence(capture_id TEXT, alert_id TEXT, frame_no INTEGER)`
- Indexes: `alerts(detected_at_ms)`, `alerts(type)`.

Detection rules:
- `PortScanDetector` defaults: `minDistinctPorts=50` (vertical: one src+dst pair touching ≥N distinct
  dst ports), `minDistinctHosts=20` (horizontal: one src+port touching ≥N distinct dst hosts),
  `window=10m`, evaluated per source IP over its own timestamps (no sliding window inside the capture
  span is required — one check over the whole supplied row list). IDs: `PS1..PSn` in detection order.
  Vertical hits set `targetIp`; horizontal hits leave `targetIp` null.
- `SuspiciousTrafficDetector`: one alert per distinct `(srcIp, dstIp, dstPort)` where `dstPort` is in
  the watchlist, grouping all matching rows. IDs: `ST1..STn` in detection order.
- `observedFact` is a plain factual count/description (e.g. `"203 distinct ports from 10.0.0.5 to
  10.0.0.9 in 10m"`) and must never contain the words `scan`, `attack`, `malicious`, or `suspicious`
  (case-insensitive). `explanation` is a short interpretive label (e.g. `"Possible port scan"`,
  `"Traffic to a port commonly associated with malware/remote access"`) and always contains one of
  those words. This is the fact/interpretation separation the proposal requires.
- `evidenceFrameNos` lists exactly the contributing `PacketEvidence.frameNo` values, non-empty.

## Acceptance tests
`PortScanDetectorTest` (uses `ScenarioDatasets.portScan22`):
1. `portScan22(seed).rows()` → ≥1 vertical alert (`targetIp` non-null) and ≥1 horizontal alert
   (`targetIp` null); both alerts' `sourceIp` equals the single element of
   `truth.get("hostsContactingPort22")`.
2. `ScenarioDatasets.baseline(seed).rows()` alone → zero `PORT_SCAN` alerts.
3. Hand-built rows: one src/dst pair touching 5 distinct ports (below default threshold) → no alert.
4. A detected alert's `evidenceFrameNos` size equals the exact distinct-port/host count that
   triggered it (not more, not all rows from that source).
5. `observedFact` contains no interpretive word; `explanation` contains one (per the rule above).

`SuspiciousTrafficDetectorTest`:
6. Hand-built rows: src→dst on port 4444 (in watchlist) → one alert grouping those rows;
   `evidenceFrameNos` matches their frame numbers exactly.
7. Same pair on port 443 (not in watchlist) → no alert.
8. `ScenarioDatasets.baseline(seed).rows()` → zero `SUSPICIOUS_TRAFFIC` alerts.

`SqliteAlertStoreTest` (`@TempDir`):
9. Insert 2 alerts (one with 3 evidence frame numbers) → `count` = 2; read-back fields and the
   `alert_evidence` frame-number set match exactly.
10. `openReadOnly()`: `INSERT`, `UPDATE`, `DELETE`, `DROP TABLE`, `CREATE TABLE` each throw
    `SQLException`; `SELECT` works.
11. Reopening the same file keeps the alerts.

## Done when
- [x] `bash tools/mvn.sh test -Dtest='PortScanDetectorTest,SuspiciousTrafficDetectorTest,SqliteAlertStoreTest'` green
- [x] `bash tools/mvn.sh test` green

## Context
`src/core/evidence/PacketEvidence.java`, `src/core/evidence/SqliteEvidenceStore.java` (public API +
schema, for the read-only connection pattern to mirror), `specs/T03-scenario-datasets.md` (Contract
section, for `portScan22`'s shape and truth keys).

## Handoff
- 2026-12-13: Implemented `core.security.{AlertType,SecurityAlert,SecurityDetector,PortScanDetector,
  SuspiciousTrafficDetector,SqliteAlertStore}` in `src/core/security/`, tests `PortScanDetectorTest`
  (5 cases), `SuspiciousTrafficDetectorTest` (3 cases), `SqliteAlertStoreTest` (3 cases) in
  `src/tests/core/security/` — 11/11, matching the spec's 11 acceptance tests 1:1.
- `PortScanDetector.detect()`: two independent `LinkedHashMap` groupings over one pass of `rows` —
  `srcIp→dstIp→dstPort→firstFrameNo` (vertical) and `srcIp→dstPort→dstIp→firstFrameNo` (horizontal).
  A group alerts when its inner map's key count reaches the threshold; `evidenceFrameNos` is that map's
  values (one representative frame per distinct port/host, per the spec's "not all rows from that
  source" rule), so duplicate packets on an already-counted port/host don't inflate the evidence list.
  IDs are `PS<n>` assigned in iteration order (all vertical alerts first, then all horizontal) — the
  spec says "detection order" without pinning which sub-type goes first, so this was the simplest
  choice. The `window` constructor parameter is stored only for display text (`formatWindow`, e.g.
  "10m") — per the spec's explicit note, no sliding-window partitioning is implemented, one check over
  the whole supplied list.
- `confidenceFor(count, threshold) = min(1.0, count / (2*threshold))`: not specified by the Contract
  (no test asserts a confidence value) — chosen so confidence is 0.5 exactly at threshold and saturates
  at 1.0 for count ≥ 2×threshold, rather than always reporting 1.0 for any qualifying alert.
- `SuspiciousTrafficDetector.detect()`: single `LinkedHashMap<Key(srcIp,dstIp,dstPort), List<frameNo>>`
  pass, one alert per key with ALL matching frames (unlike port-scan, the spec's test 6 wants every
  matching row's frame number, not one representative). `explanation` text includes the word
  "Suspicious" to satisfy the general fact/interpretation contract rule even though no acceptance test
  checks it for this detector (only `PortScanDetectorTest` test 5 does).
- `SqliteAlertStore` mirrors `SqliteEvidenceStore`'s pattern exactly (own write `Connection` to the
  same db file path, `CREATE TABLE IF NOT EXISTS`, manual transaction with rollback in `insertAll`,
  `openReadOnly()` via `mode=ro` + `PRAGMA query_only=ON`). Opening it against the same file T01's
  `SqliteEvidenceStore` already has open was not exercised by any test (out of this spec's acceptance
  tests) but SQLite's default journal mode allows multiple connections to one file, same as the existing
  `openReadOnly()` pattern already relies on.
- `detectedAt` on every alert is `Instant.now()` — the Contract doesn't pin a value and no test checks
  it; using the detection-time wall clock rather than deriving it from the evidence rows' timestamps
  was the simplest reading.
- Root `mvn test`: 129/129, 0 failures. T14 itself added exactly 11 tests (5+3+3) on top of the 116
  baseline confirmed right after T04b; the extra 2 come from `QueryAccuracyMetricsTest`/`QueryAccuracyEvaluator.java`
  (`git status` shows both modified outside this session's own edits — a concurrent session is working
  on `T08b` in parallel, see T04b's Handoff note about the same thing happening during that task). Not
  this spec's scope; flagging only so the arithmetic isn't confusing to the next reader.
- Deviations from Contract: none to the listed class/package shapes.
- Out of scope, per the spec: no event correlation (T14b), no NL querying of alerts (T14c), no wiring
  into live capture. UI surfacing is also out of this spec's scope on paper, but the same session is
  adding a ui-fx panel that calls these detectors directly over an already-captured log's evidence —
  see that work's own notes (not part of this spec file).
- Open question for the user: the commit that introduced `specs/T14-security-detection.md` was titled
  "Add security detection for port scans and suspicious traffic" but its diff only added the spec file
  and T08's eval harness — no detector code. Worth a note for whoever reviews commit history later so
  the mismatch isn't confusing; no action needed now.
