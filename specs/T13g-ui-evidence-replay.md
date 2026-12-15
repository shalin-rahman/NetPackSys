# T13g — UI evidence replay: animate a security alert or demo scenario (ui-fx)
Status: DONE | Depends: T13d, T13f | RQ: – (enables RQ3 usability; demo) | Size: M

## Goal
Let a user replay the packets behind a security alert (or a whole demo scenario) as a timed animation, so a port scan or a
DNS burst can be seen unfolding: one source fanning out to many ports or hosts.

## Scope
- Create: `ui-fx/presenter/ReplayModel.java` (pure, static, no JavaFX types), `ui-fx/view/ReplayPane.java`
- Modify: `ui-fx/PacketLogViewer.java` (Security tab "Replay ▶" button; View → "Replay demo scenario"),
  `ui-fx/resources/app.css` (replay classes only), `ui-fx/README.md`
- Create tests: `ui-fx/tests/presenter/ReplayModelTest.java`
- Out of scope: new core logic, a general conversation/stream view (excluded on 2026-12-13, needs core work), live capture
  animation (core gives no live packet count), exporting the animation. Follow T13b's "Motion" conventions.

## Contract
```java
final class ReplayModel {   // package presenter, pure, static
  record Event(long frameNo, long offsetMs, String src, String target, int targetIndex) {}
  record Replay(String hub, List<String> targets, List<Event> events, long spanMs, boolean truncated) {}
  static Replay build(Collection<Long> frameNos, List<PacketEvidence> rows, int maxEvents);
      // keeps the rows whose frameNo is in frameNos (null or empty frameNos -> all rows); sorts by ts, then frameNo
      // target = dstIp + (dstPort != null ? ":" + dstPort : ""); targets are listed in order of first appearance; targetIndex indexes it
      // hub = the most frequent src (ties: the first seen); offsetMs = ts - first ts; spanMs = the last offset
      // more than maxEvents rows -> keep the first maxEvents, truncated = true; no matching rows -> hub "", empty lists
  static long playAt(Event e, Replay r, double speed);
      // wall-clock ms when the event fires: round(e.offsetMs * min(1, 20_000 / max(spanMs,1)) / speed);
      // a replay is never longer than 20 s at 1×; speed is one of 0.5, 1, 2, 4 (anything else -> IllegalArgumentException)
  static String progressText(int shown, Replay r, long atMs);
      // "+3.2 s of 12.0 s · 41/120 packets" (capture time, Locale.ROOT, 1 decimal) + (truncated ? " (first 500)" : "")
}
```
- `maxEvents` is 500 in the view.

## View rules (manual check)
- **Entry points:** the Security tab gets "Replay ▶", enabled when an alert is selected (it replays `evidenceFrameNos`). While a
  demo scenario is loaded (T13d), View → "Replay demo scenario" replays all rows. Both open `ReplayPane` in a non-modal window.
- **Layout:** the hub in the center and targets on a circle (by `targetIndex`, clockwise from 12 o'clock); with more than 24 targets,
  they're grouped by host with a port count on each node. Each event draws a line hub → target that flashes in the protocol
  color (T13b `.proto-*`), then settles to a thin persistent line, and the target's hit counter increments.
- **Controls:** Play/Pause (Space), speed 0.5×/1×/2×/4×, a time scrubber (dragging redraws the state at that time), and the
  `progressText` line. Clicking a target or a line calls `selectFrame` with its first frame (T13b), so the evidence stays
  inspectable. The window title names the alert ("Port scan from 10.0.0.5") or "Demo: portScan22 (synthetic data)".
- **Motion rules (T13b):** the replay starts paused, because it is long (the user starts it). With Animations off, Play jumps to
  the final state; the scrubber still works, because scrubbing by hand isn't an animation. Loading another log closes the window.

## Acceptance tests — `ReplayModelTest`
1. 6 rows from one src to ports 21, 22, 23 (two hits each, out of order) → events sorted by ts, hub = that src, 3 targets in
   first-seen order, `targetIndex` consistent, `spanMs` correct.
2. `frameNos` selects a subset; null → all rows; a frameNo not in rows is ignored.
3. 600 rows with maxEvents 500 → 500 events, `truncated`; `progressText` ends with "(first 500)".
4. `playAt`: a 10 s span at 1× → unchanged offsets; a 100 s span → scaled to ≤ 20 000; 2× halves it; speed 3 → `IllegalArgumentException`.
5. A null `dstPort` gives target "10.0.0.9" (no colon); no matching rows → hub "" and empty lists, no exception.
6. `progressText` uses '.' as the decimal separator under a German default locale.
7. On `ScenarioDatasets.portScan22(42)` rows → the hub is the scanner and port 22 appears among the targets.

## Done when
- [ ] `mvn -q test -Dtest=ReplayModelTest` green (in `ui-fx`); full `mvn -q test` = the pre-task total + 7, no failures
- [ ] `mvn verify` in `ui-fx` passes the 90% gate
- [ ] Manual: load demo portScan22, run the scan, select the port-scan alert, Replay ▶ → the fan-out plays in ≤ 20 s, pause and scrub
      work, clicking a target selects its packet; dnsBurst replays from View → Replay demo scenario; Animations off → Play jumps to the end

## Context
T13b "Motion" section, T13d and T13f Handoffs, `ui-fx/presenter/{ViewFormat,ScenarioAdapter}.java` (signatures),
`ui-fx/PacketLogViewer.java` (grep for the Security tab and `selectFrame` only), `ui-fx/resources/app.css`; from core, the
record headers of `PacketEvidence` and `SecurityAlert` (grep).

## Handoff
- 2026-12-13 (spec-only session): created when the user chose "scan / burst replay" among the animated views; split from T13f
  to keep each task within size M.
- 2026-12-15 (implementation session): built per Contract. `presenter/ReplayModel` (build, playAt, progressText,
  plus `durationMs` and `group(replay, maxNodes)`: the >24-target "group by host with port count" rule, kept out of
  the view so it's tested), `view/ReplayPane` (non-modal window: hub + clockwise ring, flash-then-settle lines in
  `.replay-flash.proto-*` colours, hit counters, Play/Pause (Space), 0.5×–4×, scrubber, progress text). Entry points:
  the Security tab's "Replay ▶" (enabled on alert selection) and View → "Replay demo scenario" (enabled only while a T13d demo
  is loaded). Any data change (log load, demo load, failed load) closes an open replay window.
  Tests: `ReplayModelTest` 8 green (the spec's 7 + 1 for `group`). ui-fx total 154 → **162**. `mvn verify` met all coverage checks.
  - **Decisions:** replay starts paused, showing nothing yet. Animations off → Play jumps to the end with no flashes, and
    the scrubber still redraws. An alert with no evidence frames shows an INFO status instead of replaying every row (null = all).
  - **Known effect of the contract:** with "first 500 by time", a portScan22 demo replay is mostly background rows, with the scan rows
    only at its end (the scan is in the last 10 minutes; not counted exactly). The hub is still the scanner (test 7), but the alert's own Replay ▶
    is the better demo of the fan-out. dnsBurst's 30 s burst in a ~35 min span plays in a fraction of a second; use the scrubber.
  - **Not yet confirmed (needs a display):** the manual Done-when item. Status stays IN_PROGRESS until it's run.
- 2026-12-16 (manual check): PS1 alert replay plays (~18 s for the whole span), pause, scrub and click-target-selects-packet work; dnsBurst replays from View; Animations off jumps to the end. PS1 is a vertical scan (one target), and the PS2 fan-out was not checked.
  **Problem:** the dnsBurst replay is unreadable: hundreds of hosts and labels overlap (the >24 group-by-host rule does not reduce them). Needs a fix or a decision before DONE. Stays IN_PROGRESS.
- 2026-12-16 (later): the unreadable replay is fixed by T13j, and the PS2 fan-out plays readably. All manual checks passed. DONE.
