# T13c — UI analysis views: Statistics tab, ports, layer tree, delay breakdown (ui-fx)
Status: TODO | Depends: T06, T13 | RQ: – (enables RQ3 usability) | Size: M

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
- [ ] `mvn -q test -Dtest=StatsPresenterTest+PacketDetailPresenterTest+TableLogProcessorTest` green (in `src/ui-fx`)
- [ ] `mvn -q test` in `src/ui-fx`: the pre-task total + 10, no failures; root `mvn test` unchanged
- [ ] `mvn verify` in `src/ui-fx` passes the 90% gate (`view/**` and `PacketLogViewer` are excluded since T13b)
- [ ] Manual: Statistics shows the protocol pie for a sim log; double-clicking a top talker filters Packets; port columns
      sort numerically; the layer tree and delay strip update when the selection changes

## Context
`specs/_context/log-format.md`, T13 and T13b Handoffs, `src/ui-fx/presenter/EvidenceSession.java`, `src/ui-fx/model/PacketRecord.java`,
`src/ui-fx/processor/TableLogProcessor.java`, `src/ui-fx/PacketLogViewer.java` (grep for the table setup, details pane and tabs);
from core, the signatures of `QuerySpec`, `Filter`, `QueryValidator` (field whitelist and limits), `QueryCompiler`, `ReadOnlyExecutor`,
`QueryResult` (grep, don't read whole).

## Handoff
- 2026-12-13 (motion pass, spec-only): charts and the delay strip animate in, following T13b's "Motion" switch. T13f builds the
  packet-journey and encapsulation views on top of `PacketDetailPresenter.delays/layers`, so keep those signatures as specified.
