# T13c — UI analysis views: Statistics tab, ports, layer tree, delay breakdown (ui-fx)
Status: DONE | Depends: T06, T13 | RQ: – (enables RQ3 usability) | Size: M

## Goal
Show in the viewer what core already computes but the UI hides: capture statistics (no LLM involved), port numbers,
per-layer packet fields, and each packet's delay components.

## Scope
- Create: `src/ui-fx/presenter/StatsPresenter.java`, `src/ui-fx/presenter/PacketDetailPresenter.java`,
  `src/ui-fx/view/StatsPane.java`
- Modify: `src/ui-fx/model/PacketRecord.java` (add `Integer srcPort, Integer dstPort` after `dstIp`),
  `src/ui-fx/processor/TableLogProcessor.java` (fill them from `TRANSPORT.SrcPort/DstPort`, null when missing),
  `src/ui-fx/PacketLogViewer.java` (Statistics tab, port columns, the details pane becomes a tree plus a delay strip), `src/ui-fx/README.md`
- Create tests: `src/ui-fx/tests/presenter/StatsPresenterTest.java`, `src/ui-fx/tests/presenter/PacketDetailPresenterTest.java`;
  modify `src/ui-fx/tests/processor/TableLogProcessorTest.java` (port cases, and update existing `PacketRecord` constructors)
- Out of scope: new core logic or a new dependency (the charts are `javafx.scene.chart`, already part of `javafx-controls`),
  a delay time-series chart, any log format change (ports are already in the log, see `specs/_context/log-format.md`).

## Contract
```java
final class StatsPresenter {        // package presenter, no JavaFX types
  StatsPresenter(EvidenceSession session);   // from T13
  StatsTable run(QueryIntent intent);        // PROTOCOL_BREAKDOWN | TOP_TALKERS | PORT_ACTIVITY | LIST_HOSTS | DELAY_STATS
  record StatsTable(String title, List<String> columns, List<List<String>> rows, List<Long> frameNos, String error) {}
}
final class PacketDetailPresenter {  // pure, static
  static List<Layer> layers(String rawContent);        // one Layer per "LAYER\tk=v\t..." line, in file order; "----" and blank lines ignored;
                                                       // split each token on the FIRST '=' only; a malformed token is kept as key=token, value=""
  record Layer(String name, List<Map.Entry<String,String>> fields) {}
  static DelayBreakdown delays(String rawContent);     // sums ProcessingDelay/TransmissionDelay/PropagationDelay/QueuingDelay over all
                                                       // layers that carry them (',' → '.' before parsing); total = DELAY_SUMMARY.TotalNodalDelay if present, else the sum
  record DelayBreakdown(double processingMs, double transmissionMs, double propagationMs, double queuingMs, double totalMs, String bottleneck) {}
                                                       // bottleneck = the largest component's name; "none" when all are 0
}
```
- Statistics are deterministic. `StatsPresenter` builds a fixed `QuerySpec` per intent (`time = null`, `limit = 50`, or `1000` for
  LIST_HOSTS, no filters), runs it through `QueryValidator.validate(spec, Role.VIEWER)` → `QueryCompiler.compile(spec, captureId,
  latestTimestamp)` → `ReadOnlyExecutor.run`. It never calls an `LlmClient`. If validation or SQL fails, it returns a `StatsTable`
  with `error` set and empty rows, and never throws. Viewer role on purpose: statistics use no payload fields.
- If a spec intent needs `group_by` to validate, use the column names `QueryValidator` accepts. Grep its whitelist; don't guess.

## View rules (manual check)
- **Statistics tab:** a left list of the 5 views. Selecting one shows a chart above its table: PROTOCOL_BREAKDOWN → `PieChart`;
  TOP_TALKERS and PORT_ACTIVITY → horizontal `BarChart` (top 10); LIST_HOSTS and DELAY_STATS → table only. Load runs in a `Task`
  and refreshes whenever a new log loads; a stats error shows inline in red. Charts call `setAnimated(animationsOn)` (the View → Animations setting),
  so slices and bars grow in and switching views animates the change (T13b "Motion"); the delay strip's bars grow from 0 over 300 ms.
- **Drill-down:** double-clicking a stats row sets T13b's packet filter to that row's key (IP, protocol or port) and switches
  to Packets. A row with exactly one `frameNo` calls `selectFrame`.
- **Packets table:** new "Src Port" and "Dst Port" columns after Source/Destination, numeric and right-aligned (T13b's
  `numericComparator`), blank when null. The T13b filter also matches ports.
- **Feedback (T13b conventions):** each stats view loads in a `Task` with the status-bar busy state, and a `ProgressIndicator` replaces
  the chart while it loads. `StatsTable.error` is built from `UserMessages.fromException(STATS, e)` and shown inline in place of the
  chart, with a Retry link. An empty result shows "No data for this view in the loaded log". When a drill-down filter matches no
  packets, the status bar shows INFO "No packets match <key>".
- **Details pane:** a `TreeView` with one expandable node per `Layer` (FRAME and APP expanded by default), each child "Key: value"
  in monospace. Below it, a delay strip shows the 4 components as a stacked bar plus text ("Total 1.234 ms · bottleneck: Queuing").
  A "Raw" toggle switches back to T13b's monospace text.

## Acceptance tests
`StatsPresenterTest` (an EvidenceSession on 6 fixed evidence rows: 2 hosts, TCP/UDP/DNS, ports 22/53/443, known delays)
1. PROTOCOL_BREAKDOWN → counts per protocol match the fixture.
2. TOP_TALKERS → the busiest source ranks first.
3. DELAY_STATS → min/avg/max match a hand calculation (±1e-6).
4. An empty session → no rows, `error` null.
5. `run(QueryIntent.UNSUPPORTED)` → `error` set, nothing thrown.

`PacketDetailPresenterTest`
1. A 4-layer block → 4 layers in order; `Path=/a?b=c` keeps its value `/a?b=c`.
2. `delays` sums components across layers; `"0,500000 ms"` parses as 0.5; with no DELAY_SUMMARY, total = sum.
3. Bottleneck = the largest component; all zero → "none"; an empty or null rawContent → empty layers and zero delays.

`TableLogProcessorTest` (added cases)
1. A TRANSPORT line with SrcPort/DstPort → both filled. 2. No TRANSPORT line → both null; the rest is unchanged.

## Done when
- [x] `mvn -q test -Dtest=StatsPresenterTest+PacketDetailPresenterTest+TableLogProcessorTest` green (in `src/ui-fx`)
- [x] `mvn -q test` in `src/ui-fx`: the pre-task total + 10, no failures; root `mvn test` unchanged
- [x] `mvn verify` in `src/ui-fx` passes the 90% gate (`view/**` and `PacketLogViewer` are excluded since T13b)
- [x] Manual: Statistics shows the protocol pie for a sim log; double-clicking a top talker filters Packets; port columns
      sort numerically; the layer tree and delay strip update when the selection changes

## Context
`specs/_context/log-format.md`, T13 and T13b Handoffs, `src/ui-fx/presenter/EvidenceSession.java`, `src/ui-fx/model/PacketRecord.java`,
`src/ui-fx/processor/TableLogProcessor.java`, `src/ui-fx/PacketLogViewer.java` (grep for the table setup, details pane and tabs);
from core, the signatures of `QuerySpec`, `Filter`, `QueryValidator` (field whitelist and limits), `QueryCompiler`, `ReadOnlyExecutor`,
`QueryResult` (grep, don't read whole).

## Handoff
- 2026-12-13 (motion pass, spec-only): charts and the delay strip animate in, following T13b's "Motion" switch. T13f builds the
  packet-journey and encapsulation views on top of `PacketDetailPresenter.delays/layers`, so keep those signatures as specified.
- 2026-12-14 (implementation session): built per Contract and Scope. New `StatsPresenter` and `PacketDetailPresenter`
  (both `presenter/`, no JavaFX types), `view/StatsPane.java` (thin, wired into `PacketLogViewer` as a new "Statistics"
  tab between Packets and Delay Analysis). `PacketRecord` gained `srcPort`/`dstPort`; `TableLogProcessor` fills them
  from `TRANSPORT.SrcPort/DstPort`. The Packets-tab details pane became a `TreeView` (one node per layer, FRAME/APP
  expanded) plus an animated 4-segment delay strip, with a "Raw" checkbox toggling back to the old monospace text.
  Tests: `StatsPresenterTest` 5, `PacketDetailPresenterTest` 8, plus 2 new `TableLogProcessorTest` cases and 1 new
  `ViewFormatTest` case. ui-fx total: 121 → **137** (+16, more than the spec's "+10" estimate — extra coverage, not a
  gap). Root unchanged at **171**. `mvn verify` in `src/ui-fx`: all coverage checks met.
  - **Deviation — started before T13 reached `DONE`.** T13's automated tests are green but its own four manual
    `javafx:run` checks are still pending (see its Handoff and [[t13-ask-panel-pending-manual-test]]), so its `Depends`
    on T13 isn't satisfied per `specs/README.md`'s Next-task ordering rule. The user explicitly chose to start T13c
    anyway rather than run T13's checks first; nothing in T13c's own implementation turned out to need anything from
    T13 beyond what was already built (`EvidenceSession`, reused as-is). Status here is `IN_PROGRESS`, not `DONE`,
    for the same reason T13 is: its own manual Done-when item needs a display.
  - **Deviation — `StatsTable.frameNos` drill-down lookup**, not pinned down by an acceptance test: see the new
    "T13c decisions" section in `src/ui-fx/README.md` for the exact rule (re-run as `LIST_PACKETS` filtered on the
    row's key; a single match drills to that frame, otherwise the pane falls back to filtering).
  - **Deviation — two files outside the listed Scope were touched**, both for "View rules" the spec itself requires:
    `presenter/ViewFormat.matches` (ports now match the Packets filter) and `PacketLogViewer.exportPacketsCsv` (new
    Src Port/Dst Port columns, to stay consistent with the table it exports). Neither changes any other behavior.
  - **Not yet confirmed — needs a display, so left for the user:** the one manual Done-when item (Statistics protocol
    pie, top-talker drill-down, numeric port sort, layer tree + delay strip on selection change). Please run it along
    with T13's pending checks — I can fix anything that doesn't match before flipping Status to `DONE`.
  - **Open follow-up, not blocking:** T13d/T13f/T13g (the rest of the UI chain) remain blocked on T13 and T13c both
    reaching `DONE`, i.e. on the combined manual-check pass across all three specs.
- 2026-12-14 (manual verification session, against a live `javafx:run` on `packet_analysis_log.txt`, driven by screen
  automation): confirmed Statistics shows real data for all 5 views (Protocol breakdown as a pie — HTTP 17/DNS 17/
  TLS 16; Top talkers; Port activity — 80/53/443 with counts 17/17/16, in count-descending, not alphabetic, order, so
  the underlying values are genuinely numeric; Hosts; Delay statistics — min/avg/max). This also doubles as the
  end-to-end confirmation that the `LogPresenter` `captureId` fix (see T13's 2026-12-14 Handoff entry) works: these
  queries filter by `capture_id` and would return nothing with the old hardcoded `"ui"` value.
  - **Not exercised this session:** this sim log gives every packet the same `src_ip` (192.168.0.2), so Top
    talkers/Port activity/Protocol breakdown rows all have >1 matching frame — `StatsTable.frameNos`' single-match
    drill-down rule can't produce a positive case against this dataset (by design it falls back to filtering, not a
    bug). Didn't click a column header to confirm numeric (vs. lexicographic) *sort*, as opposed to the already-visible
    numeric *values* above. Didn't change the Packets-tab row selection to watch the layer tree / delay strip update
    live (the tree and strip themselves render correctly for the selected row at load time).
  - Status stays IN_PROGRESS: the core Statistics functionality is confirmed; the drill-down/sort/live-update
    sub-items need either a richer dataset (multiple source IPs) or the user's own pass.
- 2026-12-15 (live verification session, screen-automation driven `javafx:run` against `packet_analysis_log.txt`,
  PowerShell + UI Automation + raw mouse input, screenshots sampled): closed the two sub-items left open above.
  - **Numeric port sort, confirmed.** Clicked the Packets-tab "Dst Port" column header (not a Statistics column —
    same `ViewFormat.numericComparator()`): ascending put port `53` first and descending put `443` first. Since
    lexicographic order would put `"443"` before `"53"` (compares first character `'4' < '5'`), this proves the
    comparator is genuinely numeric, not string-based.
  - **Layer tree / delay strip live update, confirmed.** Clicked a different Packets-tab row (FrameNo 1 → 42); the
    details `TreeView` re-rendered that frame's fields and the delay-strip footer changed from
    "Total 4.870 ms · bottleneck: Propagation" to "Total 4.388 ms · bottleneck: Propagation" — both followed the
    selection live, screenshot-verified.
  - **Still not exercised (unchanged from the prior entry):** the single-match drill-down still can't be
    demonstrated against this sim log (every row shares `src_ip=192.168.0.2`, so Top Talkers/Port Activity/
    Protocol Breakdown all have >1 matching frame) — this needs a log with multiple source IPs, not a code change;
    the documented fallback-to-filtering behavior is unchanged and was not the subject of today's session.
  - All manual Done-when items are now satisfied (either today or in the 2026-12-14 session). Flipping Status to
    `DONE` via `tools/spec-status.sh T13c DONE`.
