# T16 — Propagate capture failures from core to the CLI and UI
Status: TODO | Depends: T13b | RQ: – | Size: M

## Goal
A live capture that fails stops being reported as a success: core throws a `CaptureFailedException` that
carries the packet count reached before the failure, and the UI shows it as a failed or partial capture.

## Motivation
Raised 2026-12-14 by a code review (verified against the code the same day). It is the "proper core fix"
that the README's T13b note says has no spec yet. Two layers swallow the failure:
- `PcapCaptureService.startCapture` catches every non-interrupt `Exception`, prints it to stderr and returns
  normally.
- `PacketAnalyzerApp.run()` also catches around `startCapture` and returns `null` from the capture future.

`run()` therefore always returns `count.get()`. With 0 packets the UI already shows a WARNING
(`UserMessages.captureResult`), but it can't say why. With N > 0 packets before the failure (adapter
unplugged, driver error mid-run), `PacketLogViewer`'s `setOnSucceeded` shows "Capture complete — Captured N
packets" and loads a log that is incomplete, without telling the user. The CLI (`PacketAnalyzer`) has the
same problem: it counts a partial capture as `successfulCapture` and stops trying other interfaces.

## Open decision (ask at session start)
After a failure with N > 0 packets, should the UI load the partial log?
- **Load it and warn (recommended):** the packets are real and already flushed to the file, and the warning
  says the capture stopped early.
- **Don't load it:** only show the error. The user can still open the file with Open Log.

The Contract below assumes "load it and warn". If the user chooses otherwise, drop UI step 3 and test 12.

## Scope
- Create: `src/core/capture/CaptureFailedException.java`
- Modify (core): `src/core/capture/PcapCaptureService.java`, `src/core/PacketAnalyzerApp.java`
  (plus a package-private test constructor), `src/core/PacketAnalyzer.java` (CLI message only, see Contract)
- Modify (ui-fx): `src/ui-fx/presenter/UserMessages.java`, `src/ui-fx/PacketLogViewer.java` (`setOnFailed` only)
- Tests: `src/tests/core/capture/CaptureFailurePropagationTest.java` (create),
  `src/ui-fx/tests/presenter/UserMessagesTest.java` (add cases)
- Out of scope: capture cancellation and a live packet count (excluded by the 2026-12-13 user decision in the
  README), `SimulatedCaptureService` (it doesn't fail), the `NlQueryService`/`GroundedAnswerService` swallows
  (a separate problem; T13 already works around it with `RecordingLlmClient`).

## Contract
```java
package core.capture;
public final class CaptureFailedException extends Exception {
  public CaptureFailedException(long packetsBeforeFailure, Throwable cause); // message: "Capture failed after N packets"
  public long packetsBeforeFailure();
}
```
Core:
1. `PcapCaptureService.startCapture`: an `InterruptedException` still restores the interrupt flag and
   returns normally (a deliberate stop, not a failure). Any other exception propagates: remove the catch-all
   that prints to stderr.
2. `PacketAnalyzerApp.run()`: the capture lambda no longer catches. An `ExecutionException` from
   `captureFuture.get(...)` is rethrown as `new CaptureFailedException(count.get(), e.getCause())` **after**
   the existing `finally` has run, so the executor drains, `fileWriter` closes (the partial log is flushed)
   and the final report prints, as they do today. The `TimeoutException` path is unchanged.
3. Test seam: add a package-private `PacketAnalyzerApp(Config cfg, CaptureService capture)` constructor. The
   public constructor delegates to it. No other new public API.
4. CLI `PacketAnalyzer`: its existing `catch (Throwable t)` already moves on to the next interface. Only make
   the printed line say "Capture failed after N packets on <iface>: <cause>" when `t` is a
   `CaptureFailedException`.

UI:
1. `UserMessages.classify`: a `CaptureFailedException` with `packetsBeforeFailure() > 0` returns
   `WARNING` "Capture stopped early", what = "Captured N packets before the capture failed; the log is
   incomplete.", hint = the cause's hint when the cause classifies (for example the Npcap/Administrator hint
   for `PcapNativeException`), otherwise "Check the network adapter and try again." With 0 packets it returns
   `null`, so `fromException` moves down the cause chain and the cause's own message is used (for example
   "Capture driver unavailable").
2. `UserMessages.packetsBeforeFailure(Throwable t)`: a static method that walks the cause chain the same way
   `fromException` does and returns the first `CaptureFailedException`'s count, or 0.
3. `PacketLogViewer` `captureTask.setOnFailed`: when `UserMessages.packetsBeforeFailure(ex) > 0`, call
   `loadLogFileAsync(configuration.outFile(), false)` and then `showWarningDialog(msg)`; otherwise
   `showErrorDialog(msg)` as today. Keep the branch logic in `UserMessages` (presenter rule from CLAUDE.md);
   the view only calls it.

## Acceptance tests
`CaptureFailurePropagationTest` (root; a fake `CaptureService` through the package-private constructor):
1. The fake hands 3 packets to the handler and then throws `IOException("adapter gone")` → `run()` throws
   `CaptureFailedException` with `packetsBeforeFailure()` == 3 and the `IOException` as its cause.
2. The fake throws at once → `CaptureFailedException` with 0 packets and the cause preserved.
3. After case 1, the output file (`@TempDir`) is closed and holds 3 packet blocks (the partial log was flushed).
4. A fake that returns normally after 2 packets → `run()` returns 2 and throws nothing (no regression on the
   success path; `simulationProducesPackets` in `PacketAnalyzerAppTest` covers the simulated path).

`UserMessagesTest` (ui-fx, add):

5. `CaptureFailedException(5, new IOException())` → `WARNING`, title "Capture stopped early", `what` contains "5".
6. `CaptureFailedException(0, new PcapNativeException("x"))` → `ERROR` "Capture driver unavailable".
7. `CaptureFailedException(0, new RuntimeException("x"))` → not `SUCCESS` and not `WARNING`; it is the
   existing unexpected-error message.
8. `CaptureFailedException(7, new PcapNativeException("x"))` → `WARNING` whose hint is the Npcap hint.
9. `packetsBeforeFailure` finds the count through a wrapper (`new RuntimeException(new CaptureFailedException(4, …))`)
   → 4. It returns 0 for an unrelated exception and for `null`.

## Done when
- [ ] `bash tools/mvn.sh -q test -Dtest=CaptureFailurePropagationTest` green, then root `bash tools/mvn.sh -q test`
      green (no drop from the previous Handoff's root total)
- [ ] `bash tools/mvn.sh -q install -DskipTests` (root), then in `src/ui-fx`: `-Dtest=UserMessagesTest` green, full
      `mvn -q test` green, `mvn verify` keeps the 90% JaCoCo gate on `presenter`
- [ ] Manual (needs a display and Npcap; leave to the user): start a live capture and unplug or disable the adapter
      mid-run → a warning dialog "Capture stopped early" and the partial log is loaded; Simulation Mode still
      reports "Capture complete"

## Context
- `src/core/capture/PcapCaptureService.java`, `src/core/capture/CaptureService.java`, `src/core/PacketAnalyzerApp.java`,
  `src/core/PacketAnalyzer.java` lines 85-135, `src/tests/core/PacketAnalyzerAppTest.java`
- `src/ui-fx/presenter/UserMessages.java`, `src/ui-fx/tests/presenter/UserMessagesTest.java`
- `src/ui-fx/PacketLogViewer.java` lines 1368-1412 (the capture `Task` handlers only)
- `specs/T13b-ui-polish.md` → "Feedback, errors and progress" section only

## Handoff
(filled at close)
