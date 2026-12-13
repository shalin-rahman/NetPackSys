# T03 — Seeded scenario datasets
Status: DONE | Depends: T01 | RQ: 1,2 | Size: M

## Goal
Deterministic captures with known ground truth, used as the answer key for query accuracy and grounded answer evaluation.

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
- [x] `mvn -q test -Dtest=ScenarioDatasetsTest` green
- [x] `mvn -q test` green

## Context
`src/core/evidence/PacketEvidence.java`, `src/core/evidence/SqliteEvidenceStore.java` (public API only).

## Handoff
- 2026-12-13: Implemented `core.eval.ScenarioDatasets` in `src/core/eval/`. Each scenario method builds its
  own `new Random(seed)` and generates a fresh ~500-row HTTP/DNS/TLS background (`randomBackgroundRow`) over a
  fixed 1-hour span `[BASE_TIME, BASE_TIME+1h)`, `BASE_TIME = 2026-01-01T00:00:00Z`, then appends its
  scenario-specific rows continuing the *same* `Random` sequence (not a fresh one) — this is why same-seed
  calls are reproducible (test 1) without needing scenarios to share state with each other.
- IPs: `randomPrivateIp` picks uniformly among 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16, and TEST-NET-1
  (192.0.2.0/24) — only one TEST-NET block is used (spec says "RFC1918 / TEST-NET", not "all three").
  Background traffic never uses port 22/53(DNS)/443 outside its own HTTP/DNS/TLS rows, so the scan/burst
  scenarios don't get contaminated by coincidental background hits on the same ports.
- `portScan22`: background + a host-sweep (30–49 distinct victim IPs, each one SYN to port 22) + a full
  1–1024 port sweep against one other victim, all from a single `scannerIp`, all timestamped inside the
  scan window (`windowEnd` = end of the hour, `windowStart` = `windowEnd` − 10 min). Since nothing else in
  the dataset ever targets port 22, `truth.hostsContactingPort22` is the singleton `{scannerIp}` — matches
  the acceptance test's literal definition ("set of src IPs with dst_port=22 in the window"), even though the
  key name reads like it means victims; flagging this because the name is misleading on its own.
- `dnsBurst`: 200 DNS rows from one `burstHost` into random destinations, all inside a 30 s window starting
  at the midpoint of the hour; `truth.burstHost`/`windowStart`/`windowEnd`. Background DNS traffic for any
  other single IP inside that 30 s slice is ~0–1 rows (IPs are drawn fresh per background row from a huge
  address space), so 200 always wins — no near-miss risk across seeds.
- `slowTls`: computes the median `totalDelayMs` over the 500 background rows *before* adding the slow row,
  then sets the injected row's delay to `15×median + 1`. `truth.slowFlow` is the injected row's `frameNo`
  (a `Long`), not the row itself — chosen so the test can look the row up without a custom equals. The 15×
  margin (vs. the required 10×) covers the small/zero shift in median from adding one outlier to 501 values.
- `all(seed)` calls all four methods with the same seed, as the Contract signature takes one seed (not one
  per scenario).
- Tests: `ScenarioDatasetsTest` 6/6 (spec's 6 cases 1:1). Root `mvn test`: 82/82 (baseline 76 + 6 new),
  0 failures — no regressions.
- Deviations: none from Contract. Did not expose `BASE_TIME`/`SPAN` in the Contract's public API shown in the
  spec, but made them `public static final` on `ScenarioDatasets` (not in the spec's Contract block) so the
  test can assert against the fixed window without duplicating the constant — flag this if T08/T12 expect a
  narrower public surface.
- Open for T08/T12: `truth` values are a mix of `String`, `Long`, `List<Integer>`, `Set<String>`, and
  `Instant` — callers must cast per key; no typed accessor exists (kept minimal per Contract, which only
  specifies `Map<String,Object>`).
