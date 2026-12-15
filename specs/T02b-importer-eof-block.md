# T02b — Importer parity with `TableLogProcessor`: final block at EOF, older-layout delay summary
Status: DONE | Depends: T02 | RQ: 1,2 | Size: S

## Goal
`TabRowLogImporter` turns the last block of a log into evidence even when no `----` follows it, the same
way ui-fx `TableLogProcessor` already shows it as a table row.

## Motivation
Raised 2026-12-14 by a code review (verified against the code the same day). `TabRowLogImporter.parseLines`
only calls `buildRow` when it reads a `----` line; when the input ends, a pending block is dropped without a
warning. `TableLogProcessor.process` calls `endBlock` once more after its loop ("A log cut off mid-capture may
lack the final separator"). So for a truncated or externally produced log, the last packet appears in the
Packets table but is missing from the evidence that the Ask panel, Statistics and Security scan read
(`LogPresenter` builds that evidence with `TabRowLogImporter.parse`). The two readers of the same format
disagree; this task makes the core reader match the UI reader.

Extended 2026-12-14 by a second, whole-codebase review (finding 7). It repeated the EOF bug and found a second
mismatch. In the **older layout** (`DELAY_SUMMARY`, `----`, `FRAME …`, `----`, which `TableLogProcessor`
accepts), the importer treats the summary-only block as a skipped block (a warning, `skippedBlocks++`) and
loses the delay. So every row of an older log has a null `total_delay_ms`, and `DELAY_STATS` is empty.
`TableLogProcessor` carries that summary forward to the next packet.

## Scope
- Modify: `src/core/evidence/TabRowLogImporter.java` (after the `while` loop in `parseLines`, flush the pending
  block; carry a summary-only block forward).
- Modify tests: `src/tests/core/evidence/TabRowLogImporterTest.java` (add the cases below).
- Out of scope: `TableLogProcessor` (already correct), `TabRowPacketFormatter` (the writer is unchanged),
  `LogPresenter` (it gets the fix through `parse` with no change).

## Contract
- No public API change. `parse` and `importFile` both go through `parseLines`, so both get the fix.
- At end of input, a pending block that holds at least one layer line is handled exactly like a block ended
  by `----`: a row if `FRAME.FrameNo` parses, otherwise `skippedBlocks++` plus the usual
  "Skipped block without FRAME.FrameNo" warning.
- When that final unterminated block becomes a row, also add one warning:
  `"Last block not terminated by ---- (log may be truncated)"`, so a caller can tell the log was cut off.
- A log that ends with `----` (optionally followed by blank lines) behaves exactly as today: no extra row,
  no extra skipped block, no extra warning.
- Older layout: a block with no FRAME but with a `DELAY_SUMMARY` line is **not** a skipped block and adds no
  warning. Its `DELAY_SUMMARY` is carried to the next block that has a FRAME but no `DELAY_SUMMARY` of its own,
  the same rule as `TableLogProcessor.endBlock`. A carried summary that never finds a packet is dropped silently.

## Acceptance tests — `TabRowLogImporterTest` (add)
7. Two good blocks where the second has no trailing `----` → 2 rows; the second row's frameNo/IPs/ports
   match its source; `warnings` contains the "not terminated" warning; `skippedBlocks` == 0.
8. A good block followed by a trailing partial block with no FRAME line and no `----` → 1 row,
   `skippedBlocks` == 1.
9. A log that ends `----\n\n` (blank lines after the final separator) → the same rows as without the blank
   lines, and no "not terminated" warning.
10. `importFile` on a `@TempDir` file whose last block has no `----` → `store.count` equals 2.
11. Parity with the UI: for the input of case 7, the frame numbers equal what ui-fx `TableLogProcessor`
    yields for the same lines. Core cannot depend on ui-fx, so don't call it: hard-code the expected frame
    numbers in the test and note the parity in a one-line comment.
12. Older layout: `DELAY_SUMMARY\tTotalNodalDelay=1.5 ms` / `----` / a FRAME…APP block / `----` → 1 row with
    `totalDelayMs` 1.5, `skippedBlocks` 0, no warnings.
13. A current-layout block that has its own `DELAY_SUMMARY`, preceded by a stray summary-only block → it keeps
    its own delay (its own summary wins).

## Done when
- [x] `bash tools/mvn.sh -q test -Dtest=TabRowLogImporterTest` green
- [x] `bash tools/mvn.sh -q test` green (no drop from the previous Handoff's root total)

## Context
- `src/core/evidence/TabRowLogImporter.java`, `src/tests/core/evidence/TabRowLogImporterTest.java`
- `ui-fx/processor/TableLogProcessor.java` lines 19-41 (read only: the EOF behaviour to match)
- `specs/_context/log-format.md`

## Handoff
- 2026-12-15 DONE. `TabRowLogImporterTest` 13/13 (+7, cases 7–13); root **220/220** (213 + 7). No new warnings.
- Block handling moved into a private inner `Blocks` state holder (rows, warnings, skipped count, carried summary);
  `parseLines` flushes a non-empty pending block after the loop and adds the "not terminated" warning only if it
  became a row. Case 13 passed before the change (a block's own summary already won); kept as a regression guard.
- Matches `TableLogProcessor.endBlock`: a carried summary survives a skipped FRAME-less block and is consumed by the
  next FRAME block, even one whose FrameNo doesn't parse. An empty block (`----` twice) is still a skipped block
  with a warning, as before. Unlike the UI, the importer does not trim lines (unchanged; out of scope).
- IDE shows "not on the classpath" on `TabRowLogImporterTest.java` (IDE state; Maven compiles it). User: "Java: Reload Projects".
