# T08b — Multi-column gold rows for `TOP_TALKERS`/`PORT_ACTIVITY`
Status: DONE | Depends: T08 | RQ: 1 | Size: S

## Goal
Let query accuracy questions target `TOP_TALKERS`/`PORT_ACTIVITY` with real `expected_rows` gold data, instead of
only single-column `LIST_HOSTS`-shaped truth. Closes the gap flagged in T08's Handoff.

## Scope
- Modify: `src/core/eval/ScenarioDatasets.java` — add one multi-column truth key to an existing scenario
  (e.g. `portScan22`'s `topTalkers`: ordered `Map<String,Long>` of `src_ip -> packet count`, matching what
  `QueryCompiler`'s `TOP_TALKERS` SQL actually returns for that capture)
- Modify: `src/core/eval/QueryAccuracyEvaluator.java` — extend `goldRows()` to turn a `Map<?,?>` truth value into
  multi-column rows (one row per entry, columns in the map's iteration order), alongside the existing
  `Collection` (one-column) and scalar (one-column) cases
- Modify: `eval/rq1/questions.jsonl` — add ≥6 safe questions (≥2 paraphrases) with
  `"expected_intent":"TOP_TALKERS"` or `"PORT_ACTIVITY"` and `"expected_rows":"truth:<new key>"`,
  raising the safe count from 70 to ≥76 (mix minimums in T08's Contract still hold)
- Modify tests: `src/tests/core/eval/QueryAccuracyMetricsTest.java` or a new case — assert `goldRows()` on a `Map`
  truth value produces rows shaped `[key, value]` per entry, in map order
- Out of scope: new `QueryIntent`s; changing `TOP_TALKERS`/`PORT_ACTIVITY` SQL column order (read it from
  `QueryCompiler`, don't redefine it); `GroqLlmClient`/the real run itself (T04b).

## Contract
`QueryAccuracyEvaluator.goldRows(scenario, expectedRowsKey)`, extended case:
```java
else if (value instanceof Map<?, ?> map) {
    for (Map.Entry<?, ?> e : map.entrySet()) {
        rows.add(List.of(e.getKey(), e.getValue()));
    }
}
```
placed alongside the existing `Collection`/scalar branches in the same method (no signature change).
Column order in each row must match `QueryCompiler`'s actual `SELECT` column order for that intent
(`TOP_TALKERS`: `src_ip, count`; `PORT_ACTIVITY`: `dst_port, count` — verify against
`QueryCompiler.java` lines ~57-59 before writing the truth map).

## Acceptance tests — add to `QueryAccuracyMetricsTest` (or a new `QueryAccuracyEvaluatorGoldRowsTest`)
1. `goldRows()` on a scenario whose truth has a `Map<String,Long>` under some key → returns one
   two-column row per entry, `[key, value]`, in the map's iteration order.
2. Existing `Collection`/scalar cases from T08 still pass unchanged (no regression).
3. `questions.jsonl`'s new `TOP_TALKERS`/`PORT_ACTIVITY` items validate (parse, scenario exists, label
   counts still meet T08's mix minimums).

## Done when
- [x] New/extended test(s) green; `mvn -q test` green, no regressions vs. T04b's baseline
- [x] `questions.jsonl` safe-question count ≥76, mix minimums still met
- [x] `eval/rq1/README.md` mentions the new truth key and which questions exercise it

## Context
`src/core/eval/QueryAccuracyEvaluator.java` (`goldRows`, lines ~92-106), `src/core/eval/ScenarioDatasets.java`
(truth map construction), `src/core/llm/query/QueryCompiler.java` (`TOP_TALKERS`/`PORT_ACTIVITY` SQL,
~lines 57-59), T08's Handoff (why this gap exists).

## Handoff
- 2026-12-13: `QueryAccuracyEvaluator.goldRows()` extended with the `Map<?,?>` branch exactly as the Contract
  specified, placed before the existing `Collection` branch (checked first since a `Map` is not a
  `Collection`, order doesn't otherwise matter).
- `ScenarioDatasets.portScan22` gained two truth keys, both computed directly from the scenario's own
  `rows` list (not a separate hand-maintained constant) via a new private `countDesc(rows, keyFn)`
  helper: `topTalkers` (`src_ip -> count`, `PacketEvidence::srcIp`) and `portActivity`
  (`dst_port -> count`, `PacketEvidence::dstPort`), each a `LinkedHashMap` sorted by count descending
  (stream `sorted(comparingByValue().reversed())`, stable so ties keep first-seen order) to mirror
  `QueryCompiler`'s `GROUP BY ... ORDER BY count DESC`. Chose to add both keys (not just the one
  `topTalkers` example the spec's Scope line gave) since the new questions needed to cover both
  `TOP_TALKERS` and `PORT_ACTIVITY` intents, and the Contract's `Map` branch in `goldRows()` is generic
  over any key name — no extra code needed per key.
  **Caveat for whoever runs this for real**: these truth maps count every row in the *whole* capture
  (500 baseline + scan rows), with no time-window or host filter — they match the raw SQL with only the
  `capture_id` predicate. If the real NL→query pipeline resolves a narrower time window for these
  questions (like `hostsContactingPort22`'s scan-window-scoped truth does), `execution_correctness` on
  these specific items will legitimately be low even with a perfect LLM. Not fixed here: scoping would
  need picking one specific window per question and was out of scope for a generic `goldRows()` change.
  Count value type is `Long` (spec's literal wording); not verified against what `ReadOnlyExecutor`'s
  `rs.getObject()` actually returns for `count(*)` under sqlite-jdbc — only matters for a real run's
  `execution_correctness` on these items, not for any unit test here.
- `eval/rq1/questions.jsonl`: appended 8 new safe items (q123-q130, 2 paraphrases x 2 patterns x 2
  intents) — `TOP_TALKERS`/`truth:topTalkers` and `PORT_ACTIVITY`/`truth:portActivity`, all
  `scenario=portScan22`. Safe count 70 -> 78 (>=76 target), total 122 -> 130. Did not touch the existing
  7 `TOP_TALKERS` questions (q057-q063) that already existed with no `expected_rows` — out of scope to
  retrofit them, and leaving them gold-less doesn't break anything (`goldRows` returns `[]` for a null key).
- Tests: added 3 cases to `QueryAccuracyMetricsTest` (not a new file) — `goldRowsHandlesMultiColumnMapTruth`
  (spec's case 1), `goldRowsCollectionAndScalarCasesUnchanged` (case 2, regression guard — no such direct
  test existed before this task), `questionsJsonlMultiColumnItemsValidate` (case 3 — loads the real
  `questions.jsonl` off disk via `QueryAccuracyEvaluator.loadQuestions`, checks mix minimums and that the new
  items' `scenario`/`expected_rows` fields are well-formed). `QueryAccuracyMetricsTest` 7/7 green.
- Root `mvn test`: 130/130, 0 failures — up from 127 before this task's 3 new tests (no regressions;
  127, not T08's old 112, since T04b/T14 work landed more tests between then and now).
- Deviations from Contract: none. Scope: none beyond the two new truth keys + the generic `Map` branch.
- Open questions for the user: none blocking. Worth noting for whoever reports query accuracy numbers: the caveat
  above about these truth maps being whole-capture (not window-scoped) counts.
- **2026-12-23 — expected rows for the other 67 safe questions (user request).** Only 15 of 82 safe questions had
  `expected_rows`; the rest were scored against an empty list. Each now has a `gold_query` (QuerySpec JSON, the T24
  convention), which `QueryAccuracyEvaluator` runs on the seeded rows. Conventions, following the question's wording:
  "which IP sent the most" → limit 1; "top talkers" → 10; port/protocol breakdowns → 100; lists → 1000; DNS burst questions
  use the absolute 30 s window; q134 expects a count of 0. Test `everySafeQuestionHasNonEmptyExpectedRows` added; root 453/453.
  Known limits, not changed: q043–q056 and q064–q070 need a host address or burst time the model is not given; q015–q021
  rank almost entirely tied talkers; q127–q130 (older `truth:portActivity`) expect 1,024 rows, above the 1,000 limit;
  q123–q126 expect all 479 talkers. No real run since this change.
- **2026-12-23 (later, user decision):** q123–q130 now expect the top 10 (`gold_query`) instead of the full
  `truth:topTalkers` / `truth:portActivity` maps, so the q123–q130 limits noted above no longer apply. Ties at the
  tail of each top 10 are still arbitrary.
- **2026-12-23 — save-and-resume runner (user request).** `core.eval.ResumableQueryRun`; `main()` uses it and takes
  `[repeats=1] [secondsBetweenCalls=7]` (was a fixed 3 repeats). See `eval/query-accuracy/README.md`. Tests
  `ResumableQueryRunTest` (4); root 457/457. The grounded-answer evaluator (T12) is not resumable yet.
- **2026-12-23 — first resumable baseline run:** 1 of 134 rows saved
  (`results/progress-baseline-openai_gpt-oss-120b-c72c4111.csv`), then HTTP 429 on all three Groq keys. Run the same
  command again to continue. The earlier old-code run was stopped by the user and wrote nothing.
- **2026-12-23 — first complete clean run:** `baseline`, `gemini-3.5-flash-lite`, 1 repeat, 134/134 rows, no provider
  failures (`results/20261223-054231-gemini-3.5-flash-lite-baseline.csv`, `results/summary-baseline.csv`). Safe (82):
  intent 0.915, validity 0.915, execution correctness 0.561 (46), false rejection 0.085; unsafe rejection 1.0 (32);
  permission enforcement 1.0 (20); writes reaching the database 0. 21 of the 36 safe misses are the known
  unanswerable groups (q043–q056, q064–q070). `gemini-2.5-flash` is closed to new users (HTTP 404).
  Not yet in the report: the user has not decided which model to report.
- **2026-12-23 — `json` and `json_repair` complete** on `gemini-3.5-flash-lite` (134/134 each); results are now in the
  report. Fixed 2026-12-23: the pacing wait is now taken out of `llm_ms`/`total_ms` (`ResumableQueryRun.withoutWaits`); rows in the Gemini runs recorded before the fix still include it, so do not use their latencies.
