# T13 — UI "Ask" panel with citations (ui-fx)
Status: TODO | Depends: T07, T11 | RQ: 1,2 (enables RQ3) | Size: M

## Goal
Let a user ask a question in the viewer, see the result or rejection, and click `[E#]` citations to jump to table rows.

## Scope
- Create: `src/ui-fx/presenter/AskPresenter.java` (all logic, no JavaFX types), `src/ui-fx/view/AskPane.java` (thin view)
- Modify: `src/ui-fx/PacketLogViewer.java` (add tab/pane, select table row by frameNo)
- Create tests: `src/ui-fx/tests/presenter/AskPresenterTest.java` (Mockito for services)
- Out of scope: new core logic. Run `mvn -q install -DskipTests` at root first.

## Contract
```java
final class AskPresenter {
  AskPresenter(GroundedAnswerService svc, Role role, String captureId);
  AskViewModel ask(String question);   // the view calls this off the FX thread
  Optional<Long> frameForCitation(String evidenceId);
}
record AskViewModel(String status /* OK|REJECTED|ERROR */, String rejectionText,
                    List<ClaimLine> facts, List<ClaimLine> interpretations, List<String> insufficient, String timingText) {}
record ClaimLine(String text, String label, List<String> evidenceIds) {}
```
- Each `RejectReason` maps to a plain-language message.
- CONTRADICTED / UNSUPPORTED claims are visibly marked, never hidden.
- On log load, import into a temp evidence store (T02); `captureId` = file name.

## Acceptance tests — `AskPresenterTest`
1. OK outcome → facts and interpretations split correctly; labels carried.
2. Rejected outcome → status REJECTED, readable reason, no claims.
3. `frameForCitation("E2")` → frameNo of item 2; unknown ID → empty.
4. Service throws → status ERROR, message has no stack trace.

## Done when
- [ ] `mvn -q test -Dtest=AskPresenterTest` green (in `src/ui-fx`)
- [ ] `mvn verify` in `src/ui-fx` passes the 90% JaCoCo gate
      (local JDK is 25 and ui-fx pins JaCoCo 0.8.11; if the gate errors rather than reporting low coverage,
      see the T00 Handoff and ask the user before bumping JaCoCo)
- [ ] Manual: `mvn javafx:run`, load a sim log, ask the port-22 question, click a citation → row selected

## Context
`src/ui-fx/PacketLogViewer.java` (grep for table setup + tab creation only), `src/ui-fx/presenter/LogPresenter.java`,
contract section of T11.

## Handoff
