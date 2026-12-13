# T03 — Seeded scenario datasets
Status: TODO | Depends: T01 | RQ: 1,2 | Size: M

## Goal
Deterministic captures with known ground truth, used as the answer key for RQ1 and RQ2.

## Scope
- Create: `src/core/eval/ScenarioDatasets.java`
- Create tests: `src/tests/core/eval/ScenarioDatasetsTest.java`
- Out of scope: question sets (T08, T12).

## Contract
```java
public final class ScenarioDatasets {
  public record Scenario(String id, List<PacketEvidence> rows, Map<String,Object> truth) {}
  public static Scenario baseline(long seed);      // mixed HTTP/DNS/TLS background, ~500 rows
  public static Scenario portScan22(long seed);    // baseline + 1 scanner IP → many hosts on :22, + SYN sweep 1–1024 on one host
  public static Scenario dnsBurst(long seed);      // baseline + 1 host with 200 DNS queries in 30 s
  public static Scenario slowTls(long seed);       // baseline + 1 TLS flow with total_delay_ms ≥ 10× median
  public static List<Scenario> all(long seed);
}
```
- Fixed start time `2026-01-01T00:00:00Z`; all randomness from `new Random(seed)`; RFC1918 / TEST-NET addresses only.
- `truth` holds the gold facts by key, e.g. `scannerIp`, `targetPorts`, `hostsContactingPort22`,
  `burstHost`, `slowFlow`, `windowStart`, `windowEnd`.

## Acceptance tests — `ScenarioDatasetsTest`
1. Same seed → identical rows (equals); different seed → different rows.
2. `portScan22`: the set of src IPs with `dst_port=22` in the last 10 min equals `truth.hostsContactingPort22`.
3. `dnsBurst`: `burstHost` has the highest DNS count in the burst window.
4. `slowTls`: `slowFlow` delay ≥ 10 × median delay.
5. All timestamps within the scenario window; all IPs private/test ranges.
6. Every scenario loads into a `SqliteEvidenceStore` without error.

## Done when
- [ ] `mvn -q test -Dtest=ScenarioDatasetsTest` green
- [ ] `mvn -q test` green

## Context
`src/core/evidence/PacketEvidence.java`, `src/core/evidence/SqliteEvidenceStore.java` (public API only).

## Handoff
