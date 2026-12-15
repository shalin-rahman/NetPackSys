# T14b — Port-scan detector: honour the time window
Status: DONE | Depends: T14 | RQ: 1,2 | Size: S

## Goal
`PortScanDetector` raises an alert only when the distinct-port or distinct-host threshold is reached **within**
the configured window, so the window it puts in the alert text is true.

## Motivation
Raised 2026-12-14 by a whole-codebase code review (finding 8, confirmed against the code the same day).
`window` is stored but only used in `formatWindow(window)` for the message. Distinct ports and hosts are
counted over the whole capture with no timestamp check. So a 3-hour capture where one host touches 60 ports
evenly gets "60 distinct ports … in 10m", which is false, and the Security tab's "Window (minutes)" field
(`SecurityScanPresenter` → `Duration.ofMinutes(window)`) has no effect.

## Scope
- Modify: `src/core/security/PortScanDetector.java`
- Modify tests: `src/tests/core/security/PortScanDetectorTest.java`
- Out of scope: `SuspiciousTrafficDetector`, `SecurityAlert`'s shape, the UI (the field already passes the window
  through), and alert de-duplication across overlapping windows beyond the rule below.

## Contract
- Per group (vertical: src→dst; horizontal: src+port), sort the rows by `ts` and slide a window of length `window`.
  The group alerts if **any** window contains ≥ threshold distinct ports (vertical) or hosts (horizontal).
- At most one alert per group, for the window with the most distinct items (the earliest such window on a tie).
  The message count and `frameNos` come from that window only, and the message says
  "… in ≤ <window>" or keeps "in <window>": pick one and record it in the Handoff.
- Rows with `ts == Instant.EPOCH` (the importer's fallback for a missing timestamp) are treated as a single
  instant. When **all** of a group's rows are EPOCH, keep today's whole-capture count, so old or synthetic logs
  without timestamps still alert. Note this in the Handoff.
- Constructor and `detect` signatures are unchanged.

## Acceptance tests — `PortScanDetectorTest` (add)
1. 60 distinct ports, src→dst, all within 2 minutes, window 10m → 1 alert, count 60.
2. 60 distinct ports spread evenly over 3 hours, window 10m, threshold 50 → no alert.
3. The case 2 data with window 4h → 1 alert (the window matters).
4. A burst of 55 ports inside 5 minutes plus 30 other ports spread over the next hour → 1 alert, count 55, and
   `frameNos` only from the burst.
5. Horizontal: 25 hosts on port 22 within 1 minute → alert; the same 25 hosts spread over 3 hours → none.
6. Every row with `ts == EPOCH` → behaves as before this task (whole-capture count).
7. The existing T14 tests stay green unchanged. If one relies on whole-capture counting with real timestamps
   spread out, say so in the Handoff rather than editing it silently.

## Done when
- [x] `bash tools/mvn.sh -q test -Dtest=PortScanDetectorTest` green
- [x] `bash tools/mvn.sh -q test` green; ui-fx `mvn -q test` green (`SecurityScanPresenterTest` unchanged)
- [x] Check `ScenarioDatasets`' port-scan scenario still triggers (it uses a 10-minute window; see line 59)

## Context
- `src/core/security/PortScanDetector.java`, `src/core/evidence/PacketEvidence.java` (signature only)
- `src/tests/core/security/PortScanDetectorTest.java`
- `src/core/eval/ScenarioDatasets.java` lines 50-80 (the port-scan scenario's timestamps)

## Handoff
**2026-12-16** — DONE.
- `PortScanDetector` slides the window over each group sorted by `ts`; one alert per group, count and `frameNos` from the busiest window.
- Message keeps "in <window>". EPOCH rows are one instant, so an all-EPOCH group is still counted whole (no special case).
- `PortScanDetectorTest` +6 (11/11; 3 failed first). Existing T14 tests unchanged and green, including the port-scan scenario.
- `clean install` root 247/247; ui-fx `clean verify` 170/170, coverage gate met; no diagnostics on the touched files.
