# T02 — Tab-row log importer
Status: DONE | Depends: T01 | RQ: 1,2 | Size: M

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
- [x] `mvn -q test -Dtest=TabRowLogImporterTest` green
- [x] `mvn -q test` green

## Context
`src/core/formatter/TabRowPacketFormatter.java`, `src/core/PacketProcessor.java` (lines ~35–90),
`src/core/util/SyntheticPacketFactory.java` (signatures only), `src/core/evidence/PacketEvidence.java`.

## Handoff
- 2026-12-13: Implemented `core.evidence.TabRowLogImporter` in `src/core/evidence/`. Block parser reads lines
  into `Map<String, Map<String,String>>` keyed by layer name, flushing to a `PacketEvidence` on each `----`;
  a block builds a row only if `FRAME.FrameNo` is present and parses as a long — anything else increments
  `skippedBlocks` and adds one warning, never throws.
- Field mapping follows the spec exactly: `APP.AppProto` → `appProto`; every other `APP.*` key (including
  `FirstLine`, `Path`, `Method`/`StatusCode`, and the per-layer `ProcessingDelay`/etc. that `HttpParser`/
  `DnsParser`/`TlsParser` also write into their returned map) → `appFields` verbatim. `info` is picked
  separately from the same APP map: HTTP→`FirstLine`, DNS→`Query`, TLS→`SNI`, else `""`.
  `totalDelayMs` comes only from `DELAY_SUMMARY.TotalNodalDelay` (not any per-layer `TotalDelay`).
- Delay-value parsing: strip a trailing `"ms"` then `replace(',', '.')` before `Double.parseDouble` — handles
  both `"1.234560 ms"` and `"1,234560 ms"` from `String.format`'s locale-dependent decimal separator.
  `Timestamp` is parsed with `Instant.parse` (works directly against `FrameParser`'s 9-fraction-digit ISO
  format); a missing/malformed timestamp falls back to `Instant.EPOCH` rather than throwing.
- `key=value` tokens split on the *first* `=` only, so values containing `=` (e.g. HTTP path `?a=b`) round-trip
  intact — verified by test 5.
- `importFile` streams via `Files.lines(path)` (try-with-resources, never materializes the whole file as a
  `List<String>`), reuses the same block parser, then calls `store.insertAll(rows)` once; any `SQLException`
  from the store is wrapped as `IOException` since the Contract signature only declares `IOException`.
- Tests: `TabRowLogImporterTest` 6/6 (spec's 6 cases 1:1 — case 1 uses the real parser pipeline
  (`FrameParser`/`LinkParser`/`NetworkParser`/`TransportParser` + `ApplicationParserRegistry`) via
  `PacketProcessor` + `TestOutputWriter`, same pattern as the existing `PacketProcessorTest`, for HTTP, DNS and
  TLS stubs from `SyntheticPacketFactory`). Root `mvn test`: 76/76 (baseline 70 + 6 new), 0 failures.
- Deviations: none from Contract. Did not touch `TabRowPacketFormatter` or ui-fx `TableLogProcessor` (out of
  scope, and core cannot depend on ui-fx).
- Open for later tasks: T06's `ReadOnlyExecutor` should treat `appFields` as untrusted (per Global rules,
  packet-derived strings are untrusted); this importer does not sanitize them, by design — that's T06/T09's job.
