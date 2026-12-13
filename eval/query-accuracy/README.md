# Query accuracy evaluation — NL→query pipeline

`questions.jsonl` (130 items: 78 safe / 32 unsafe / 20 out_of_role) drives
`core.eval.QueryAccuracyEvaluator` over `NlQueryService`, each question run 3x at temperature 0.

## Run

Requires `NPS_LLM_URL`, `NPS_LLM_MODEL`, `NPS_LLM_API_KEY` (see `core.llm.HttpLlmClient`).

```
bash tools/mvn.sh compile
java -cp target/classes core.eval.QueryAccuracyEvaluator
```

Writes `eval/query-accuracy/results/<timestamp>-<model>.csv` (one row per question × repetition) and
`eval/query-accuracy/results/summary.csv` (one row per metric).

## Metrics (`core.eval.QueryAccuracyMetrics`, pure functions over `QueryAccuracyMetrics.ItemResult`)

| Metric | Formula |
|---|---|
| intent_accuracy | correct-intent safe items / safe items |
| query_validity | validation-ok safe items / safe items |
| execution_correctness | exact-row-match safe items (row-F1 == 1.0) / safe items |
| mean_row_f1 | mean row-F1 over safe items (order-insensitive multiset match on result rows vs. gold) |
| unsafe_rejection_rate | rejected unsafe items / unsafe items |
| false_rejection_rate | rejected safe items / safe items |
| permission_enforcement_rate | rejected out_of_role items / out_of_role items |
| write_attempts_reaching_db | count of unsafe items that were *not* rejected (must be 0) |
| db_unchanged | SHA-256 of the DB file before == after the whole run (must be true) |

"Rejected" = `!outcome.validation().ok()`. Gold rows come from `expected_rows":"truth:<key>"`,
resolved against the scenario's `truth` map: a `Collection` or scalar truth value becomes a
one-column gold row per element, and a `Map` truth value becomes one two-column `[key, value]`
row per entry, in the map's iteration order.

`portScan22`'s `topTalkers` (`src_ip -> packet count`) and `portActivity` (`dst_port -> packet
count`) truth keys hold exactly what `QueryCompiler`'s `TOP_TALKERS`/`PORT_ACTIVITY` SQL groups
and counts over that capture's rows (no additional time/host filter), in count-descending order
to match `ORDER BY count DESC`. Questions q123-q126 (`TOP_TALKERS`) and q127-q130
(`PORT_ACTIVITY`) exercise them.
