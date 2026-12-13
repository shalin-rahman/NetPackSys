# T02 — Tab-row log importer
Status: TODO | Depends: T01 | RQ: 1,2 | Size: M

## Goal
Load existing `packet_analysis_log.txt` files into the evidence store, tolerant of older/partial logs.

## Scope
- Create: `src/core/evidence/TabRowLogImporter.java`
- Create tests: `src/tests/core/evidence/TabRowLogImporterTest.java`
- Out of scope: changing `TabRowPacketFormatter` or ui-fx `TableLogProcessor` (core cannot depend on ui-fx;
  this is a core-side reader of the core-owned format).

## Contract
```java
public final class TabRowLogImporter {
  public record Result(List<PacketEvidence> rows, int skippedBlocks, List<String> warnings) {}
  public Result parse(String captureId, List<String> lines);
  public Result importFile(String captureId, Path log, SqliteEvidenceStore store) throws IOException; // streams lines
}
```
Format: blocks of `LAYER\tKey=Value\t...` rows ending in `----`.
Mapping: `FRAME.FrameNo/Timestamp/Len` → frameNo/ts/length; `NETWORK.SrcIP/DstIP`;
`TRANSPORT.SrcPort/DstPort/Proto` → ports/transport; `APP.AppProto` → appProto, other APP keys → appFields;
`DELAY_SUMMARY.TotalNodalDelay` → totalDelayMs; `info` = HTTP `FirstLine` | DNS `Query` | TLS `SNI` | "".
Tolerance rules:
- Missing layer → nulls; unknown keys ignored; value may contain `=` (split on first `=` only).
- Delay values like `"0.123456 ms"` **and** `"0,123456 ms"` (locale comma — `String.format` is locale-dependent) both parse.
- Block without FRAME.FrameNo → skipped, `skippedBlocks++`, one warning; never throws on bad content.

## Acceptance tests — `TabRowLogImporterTest`
1. **Contract round-trip:** build packets with `SyntheticPacketFactory` (HTTP, DNS, TLS), run the real parsers +
   `TabRowPacketFormatter`, feed lines to `parse` → IPs, ports, transport, appProto, frameNo, ts equal the source.
2. Block missing APP and DELAY_SUMMARY → row with null appProto/totalDelayMs.
3. Comma-decimal delay parses to the same double as dot-decimal.
4. Garbage block between two good ones → 2 rows, `skippedBlocks` = 1.
5. Value containing `=` (HTTP path `?a=b`) preserved.
6. `importFile` into a `@TempDir` store → `store.count` equals rows.

## Done when
- [ ] `mvn -q test -Dtest=TabRowLogImporterTest` green
- [ ] `mvn -q test` green

## Context
`src/core/formatter/TabRowPacketFormatter.java`, `src/core/PacketProcessor.java` (lines ~35–90),
`src/core/util/SyntheticPacketFactory.java` (signatures only), `src/core/evidence/PacketEvidence.java`.

## Handoff
