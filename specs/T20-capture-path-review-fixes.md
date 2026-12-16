# T20 — Capture path fixes from the 2026-12-16 branch review
Status: DONE | Depends: T16, T17, T14b | RQ: 1,2 | Size: M

## Goal
Make the live-capture pipeline and the port-scan detector correct under real, busy traffic before T21 adds
generated traffic on top of it: true capture timestamps, no hard party limit in the batch executor, the CLI
captures on the adapter the user picked, and server replies no longer look like port scans.

## Motivation
Raised 2026-12-16 by a `/code-review high` of the whole `dev_UI_llm` branch vs `master` (56 commits). Each
finding below was checked against the code the same day and holds. They all sit on the path T21 exercises:
T21's DNS lookups alone would trip finding 4 (resolver replies to ≥50 ephemeral ports → "vertical sweep" alert
naming the router).

| # | Where | Finding |
|---|-------|---------|
| 1 | `core/StructuredBatchExecutor` | `Phaser.register()` per packet; Phaser allows ≤65535 unarrived parties → `IllegalStateException` escapes the handler and a healthy busy capture ends as `CaptureFailedException`. |
| 2 | `core/capture/PcapCaptureService:58` | `Instant.now()` at read time replaced master's pcap-header time (`handle.getTimestamp()`): Npcap bursts collapse to near-identical times, distorting relative time, replay, Ask time windows and T14b's sliding window. |
| 3 | `core/PacketAnalyzer:85` | An invalid / inactive / non-numeric interface choice silently falls back to the first active adapter; `catch (NumberFormatException ignored) {}` is an empty catch (CLAUDE.md forbids). |
| 4 | `core/security/PortScanDetector:46` | Every row counts, replies included: a DNS resolver or HTTPS server answering many client ephemeral ports is flagged as a vertical scan. |
| 5 | `core/PacketAnalyzer:29` (pre-existing) | The WAN Miniport / loopback filter checks `getName()` (`\Device\NPF_{GUID}`), but the text is in `getDescription()`; the retry loop then burns the full duration on each WAN Miniport. |

## Scope
- Modify: `src/core/StructuredBatchExecutor.java`, `src/core/capture/PcapCaptureService.java`,
  `src/core/PacketAnalyzer.java`, `src/core/security/PortScanDetector.java`
- Modify/create tests: `src/tests/core/StructuredBatchExecutorTest.java`, `src/tests/core/capture/PcapCaptureServiceTest.java`,
  `src/tests/core/security/PortScanDetectorTest.java`, a `PacketAnalyzer` selection test (extract the selection
  logic into a package-private static method so it is testable without Npcap)
- Out of scope: ui-fx (T20b), the traffic generator (T21), TCP flags in `PacketEvidence` (would change the log
  format contract).

## Contract
1. `StructuredBatchExecutor`: replace the Phaser with an `AtomicLong pending` + lock/condition (or a `Semaphore`
   used as a counter); `shutdownAndAwait()` waits until `pending == 0`. Public signatures unchanged. No limit on
   outstanding tasks other than memory.
2. `PcapCaptureService`: the `PacketSource` seam returns the packet **and** its capture time
   (e.g. `record Captured(Packet packet, Instant ts)`); the live source uses `handle.getTimestamp().toInstant()`
   right after `getNextPacketEx()`. If the header time is null, fall back to `Instant.now()`.
3. `PacketAnalyzer` interface choice: a choice that is not an active adapter's number prints one short line
   ("Interface <x> is not available; using <name>.") and uses the suggested adapter, or `sim` when none is active.
   No empty catch. An explicitly chosen valid, active adapter is always the first one tried.
4. `PortScanDetector`: a row is a **reply** when `srcPort < 1024 && dstPort >= 1024`; replies are excluded from
   both vertical and horizontal grouping. Everything else (constructor, thresholds, T14b window rule) unchanged.
5. Adapter filter checks `getDescription()` (null-safe) as well as `getName()`.

## Acceptance tests
1. Executor: submit 70 000 tasks that block on a latch, release, `shutdownAndAwait()` → no exception, all ran.
2. Executor: a throwing task still counts in `failedTaskCount()` and does not block shutdown (keep existing test).
3. Capture: a fake source returning two packets with header times 1 s apart → stubs carry those exact times.
4. Capture: header time null → stub time is within 1 s of now.
5. Selection: `"abc"`, `"0"`, an out-of-range number and an inactive adapter's number → suggested adapter + one
   message line each; a valid active number → that adapter first.
6. PortScan: 60 rows `8.8.8.8:53 → 10.0.0.5:<60 distinct ports ≥ 49152>` → no alert.
7. PortScan: 60 rows `10.0.0.9:<ephemeral> → 10.0.0.5:<60 distinct ports 1..60>` → one vertical alert (unchanged).
8. Filter: a device with name `\Device\NPF_{x}` and description `WAN Miniport (IP)` is excluded.

## Done when
- [x] Tests 1–8 green; full `bash tools/mvn.sh test` green; no new WARNING/ERROR lines beyond CLAUDE.md's noise.
- [x] `mvn -q install -DskipTests` then ui-fx `mvn verify` still green (ui-fx consumes core).
- [ ] Manual (Npcap + Admin): a 30 s live capture while browsing shows non-identical relative times in bursts.

## Context
- `src/core/StructuredBatchExecutor.java`, `src/core/capture/PcapCaptureService.java`, `src/core/PacketAnalyzer.java`,
  `src/core/security/PortScanDetector.java` and their tests. `specs/T14b-portscan-time-window.md` (Contract only).

## Handoff
(empty)
### 2026-12-16 — session 1 (DONE, one manual check left)
- Root `mvn test` 279/0/0, ui-fx `verify` 180/0/0 with the coverage gate met; no new WARNING/ERROR; Problems panel clean.
- New/changed tests: `StructuredBatchExecutorTest` (+70 000 blocked tasks), `PcapCaptureServiceTest` (+header time, +null→now),
  `PortScanDetectorTest` (+DNS replies no alert, +client probe still vertical), new `core/PacketAnalyzerSelectionTest` (tests 5, 8).
- Executor: `AtomicLong pending` + `ReentrantLock`/`Condition`; a rejected `execute` now undoes its count and rethrows (the Phaser leaked a party).
- Capture: `PacketSource.next()` returns `Captured(packet, ts)`; live source uses `handle.getTimestamp()` (pcap4j 1.8.2 `java.sql.Timestamp`).
- PacketAnalyzer: `isCaptureAdapter(name, description)` + `interfaceOrder(choice, live, nameOf, out)`. Decision: the try-order is the
  valid choice first, then **all** other active adapters (the old loop skipped adapters listed before the choice).
- PortScan: `isReply` = `srcPort < 1024 && dstPort >= 1024`, skipped before grouping.
- Pending (user, Npcap + Admin): 30 s live capture while browsing → bursts show non-identical relative times.
- Follow-up: user asked for the connected adapter to be green + auto-selected → new `T20c` spec (UI dialog + CLI suggestion).
