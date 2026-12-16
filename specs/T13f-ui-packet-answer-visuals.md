# T13f — UI animated visuals: packet journey, encapsulation, answer pipeline (ui-fx)
Status: DONE | Depends: T13c | RQ: – (enables RQ3 usability) | Size: M

## Goal
Help users see three things that are hard to read from text: where a packet's delay goes, how its layers wrap each other,
and which pipeline step produced (or stopped) an LLM answer. Short animations show real data and never fake progress.

## Scope
- Create: `ui-fx/presenter/VisualModels.java` (pure, static, no JavaFX types), `ui-fx/view/PacketVisuals.java`
  (journey lane + encapsulation boxes), `ui-fx/view/PipelineStrip.java`
- Modify: `ui-fx/PacketLogViewer.java` (place `PacketVisuals` in the details pane), `ui-fx/view/AskPane.java` (place the
  strip under the result badge), `ui-fx/resources/app.css` (visual classes only), `ui-fx/README.md`
- Create tests: `ui-fx/tests/presenter/VisualModelsTest.java`
- Out of scope: evidence replay (T13g), new core logic or dependencies, live pipeline progress (core's `explain(...)` is one
  blocking call with no step events, so the strip is built from the finished `AskViewModel`), any change to T13c's
  `PacketDetailPresenter` signatures. Follow T13b's "Motion" conventions (toggle, budgets, `ViewFormat.motionMillis`).

## Contract
```java
final class VisualModels {   // package presenter, pure, static
  // Packet journey: the 4 delay components in the order a packet meets them at a node.
  record Segment(String name, double ms, double widthFraction, long durationMs, boolean bottleneck) {}
  static List<Segment> journey(PacketDetailPresenter.DelayBreakdown d, long totalAnimMs);
      // order: Processing, Queuing, Transmission, Propagation
      // widthFraction = ms / sum; any non-zero segment below 0.03 is raised to 0.03 and the others scaled so the sum is 1.0
      // durationMs = round(widthFraction * totalAnimMs); a 0 ms segment has width 0 and duration 0
      // bottleneck = (name equals d.bottleneck()); all components 0 or d == null -> empty list

  // Encapsulation: outermost first.
  record Box(String layer, String summary, int depth) {}
  static List<Box> encapsulation(List<PacketDetailPresenter.Layer> layers);
      // keeps FRAME, LINK, VLAN, NETWORK, TRANSPORT, APP in that order (others, e.g. DELAY_SUMMARY, are dropped); depth = 0..n-1
      // summary: FRAME "Frame #<FrameNo> · <Len> B"; NETWORK "<SrcIP> → <DstIP>"; TRANSPORT "<Proto> <SrcPort> → <DstPort>";
      //          APP "<AppProto>" + (" · " + Path|Query|SNI, the first present); any other layer: its first 2 fields "k=v, k=v";
      //          a missing key is left out, never printed as "null"

  // Answer pipeline, derived from the finished outcome.
  enum StepState { DONE, FAILED, SKIPPED }
  record Step(String name, StepState state, String detail) {}
  static List<Step> pipeline(AskViewModel vm);
      // names, in order: "Question", "Query", "Validated", "Rows", "Evidence", "Claims checked"
      // Question: always DONE. Query: DONE if queryJson non-blank. Validated: DONE if validationIssues empty.
      // Rows: DONE if resultColumns non-empty (detail "<n> rows"). Evidence: DONE if Rows is DONE (detail "first N only" when
      // evidenceTruncated). Claims checked: DONE if status OK (detail "<facts> facts · <c> contradicted").
      // The first step that isn't DONE is FAILED (detail: the short reason, e.g. "2 issues", "LLM error", "Evidence database
      // error"); every step after it is SKIPPED. Detail text never contains an enum constant name.
}
```

## View rules (manual check)
- **Packet journey** (details pane, replaces T13c's stacked delay bar, keeps its text line "Total 1.234 ms · bottleneck: Queuing"):
  a horizontal lane `[src] ─ Processing ─ Queuing ─ Transmission ─ Propagation ─ [dst]`, segment widths from `widthFraction`,
  each labelled with its ms. On selection change a dot travels the lane (each segment takes its `durationMs`, total 1.5 s), and the
  bottleneck segment pulses once in the warning color. A small ↻ button replays it. A muted caption says "Widths are to scale;
  the motion is not real time". No delay data → "No delay data for this packet" and no lane.
- **Encapsulation** (details pane, above T13c's layer tree): nested rounded boxes, FRAME outermost and APP innermost, each
  showing `layer` and `summary`. On selection change the boxes appear outer to inner, 60 ms apart (≤ 300 ms in all).
  Clicking a box selects and expands the matching node in the layer tree.
- **Answer pipeline strip** (Ask tab, under the result badge): 6 chips, lit left to right 120 ms apart; DONE uses `badge-ok`,
  FAILED `badge-error`, SKIPPED `badge-muted`, each with its detail as a tooltip. Clicking Query, Validated or Rows opens
  "How this answer was produced" and scrolls to that part. A REJECTED or ERROR answer therefore shows at a glance where it stopped.
- **Motion rules (T13b):** with View → Animations off, all three render in their final state at once. Moving the selection
  quickly (arrow keys) stops the running animation and starts the new one; nothing queues up. No animation disables a control.

## Acceptance tests — `VisualModelsTest`
1. `journey` with 0.2/0.6/0.1/0.1 ms → 4 segments in order, widths sum to 1.0 (±1e-9), Queuing is the bottleneck, durations sum to totalAnimMs (±4).
2. `journey` with one tiny component (0.001 of the total) → its width is 0.03 and the widths still sum to 1.0; a 0 ms component → width 0, duration 0.
3. `journey` with all zeros, or null → empty list.
4. `encapsulation` of FRAME, LINK, NETWORK, TRANSPORT, APP, DELAY_SUMMARY → 5 boxes in order with depths 0..4; DELAY_SUMMARY dropped.
5. `encapsulation` summaries: FRAME "Frame #42 · 60 B"; TRANSPORT "TCP 51000 → 22"; an APP without Path/Query/SNI → "UNKNOWN"; a missing key never prints "null".
6. `pipeline` for an OK model → 6 DONE steps; Claims detail counts the contradicted claims.
7. `pipeline` for a REJECTED model with 2 validation issues → Question/Query DONE, Validated FAILED ("2 issues"), the rest SKIPPED.
8. `pipeline` for an ERROR with blank `queryJson` → Query FAILED; for ERROR "Evidence database error" with a valid query → Rows FAILED.
9. No `Step.detail` in tests 6–8 contains an enum constant name (`RejectReason`/`ClaimLabel` values).

## Done when
- [ ] `mvn -q test -Dtest=VisualModelsTest` green (in `ui-fx`); full `mvn -q test` = the pre-task total + 9, no failures
- [ ] `mvn verify` in `ui-fx` passes the 90% gate (`view/**` and `PacketLogViewer` are excluded since T13b)
- [ ] Manual: on a sim log, selecting packets plays the journey and the encapsulation; holding ↓ through 50 rows stays smooth with no
      backlog; a rejected question shows the strip stopped at the right chip; with Animations off everything appears at once

## Context
T13b "Motion" section and Handoff, T13 and T13c Handoffs, `ui-fx/presenter/{PacketDetailPresenter,AskPresenter,ViewFormat}.java`
(signatures and `AskViewModel` record only), `ui-fx/view/AskPane.java`, `ui-fx/PacketLogViewer.java` (grep for the details
pane only), `ui-fx/resources/app.css`, `specs/_context/log-format.md`.

## Handoff
- 2026-12-13 (spec-only session): created when the user asked for small animated views that help users visualize (options chosen:
  packet journey, encapsulation unwrap, answer pipeline reveal; placement "hybrid": polish into T13b/T13/T13c, larger visuals
  here and in T13g). Split from T13g to keep each task within size M.
- 2026-12-15 (implementation session): built per Contract. `presenter/VisualModels` (journey, encapsulation, pipeline),
  `view/PacketVisuals` (encapsulation boxes above the layer tree, journey lane below it, replacing T13c's stacked bar
  and keeping its "Total … · bottleneck" line), and `view/PipelineStrip` (under the Ask badge; a click on Query/Validated/Rows
  expands "How this answer was produced", with its slide animation turned off, and scrolls to that part). The CSS classes
  are in `app.css` (`journey-*`, `encap-*`, `pipeline-strip`).
  Tests: `VisualModelsTest` 9 green. ui-fx total 145 → **154** (+9). `mvn verify` met all coverage checks.
  - **Deviations/decisions:** the Evidence chip says "first rows only" because the cap (50) isn't in `AskViewModel`.
    The failure-detail mapping is recorded in the README ("T13f decisions"). The bottleneck segment is also underlined in the
    warning color, so with Animations off the information is still shown. The old `updateDelayStrip`/`growSegment` were removed.
  - **Not yet confirmed (needs a display):** the manual Done-when item. Status stays IN_PROGRESS until it's run.
- 2026-12-16 (partial manual check): journey + encapsulation show for the selected packet; 49 quick Down presses ended on row 50 with no visible backlog. Not checked: the strip on a rejected question, and Animations off on packet selection. Stays IN_PROGRESS.
- 2026-12-16 (manual check done, screen automation, stub model): a rejected question stops the strip at Validated; with
  Animations off, selection shows the final state at once. With the earlier partial check, the manual item is complete. DONE.
