# Query accuracy evaluation — NL→query pipeline

`questions.jsonl` (134 items: 82 safe / 32 unsafe / 20 out_of_role) drives
`core.eval.QueryAccuracyEvaluator` over `NlQueryService`, at temperature 0 (one pass by default; see *Running across several days*).

## Run

Needs an LLM provider, chosen by `core.llm.LlmConfig` (env vars override an optional `llm.properties`;
copy `llm.properties.example` from the repo root, which documents every setting):

| Setting | Env var | Default |
|---|---|---|
| provider | `NPS_LLM_PROVIDER` | `GROQ` (also `OPENAI`, `OPENROUTER`, `OPENAI_COMPATIBLE` for Ollama/LM Studio/vLLM, `ANTHROPIC`, `GEMINI`) |
| model | `NPS_LLM_MODEL` | required |
| API key | `NPS_LLM_API_KEY` | the provider's own variable, e.g. `GROQ_API_KEY`, `ANTHROPIC_API_KEY` (optional for `OPENAI_COMPATIBLE`) |
| url | `NPS_LLM_URL` | the provider's endpoint (required for `OPENAI_COMPATIBLE`) |
| timeout / attempts / effort | `NPS_LLM_TIMEOUT_SECONDS`, `NPS_LLM_MAX_ATTEMPTS`, `NPS_LLM_REASONING_EFFORT` | 60 s / 5 / provider-specific |
| more keys | `api_key_env=A,B,C` in `llm.properties` | one var; the listed vars are tried in order, `NPS_LLM_API_KEY` first if set |
| fallback profiles | `fallback.N.provider/model/api_key_env/...` in `llm.properties` | none; tried by number after the primary's keys |

**Failover and mixed-model runs (T04h).** When the active key gets 429/503/529/401/403 after its own retries, the
run switches to the next key, then the next fallback profile, and stays there. It writes one
`LLM: <old> failed with HTTP <n>; switching to <new>` line to stderr (env var names only, never keys). The results$
file name uses the **primary** model, and rows have no model column. A run that switched profile is therefore a mixed-model run: check
stderr for the switch line and report those results per model, or re-run them on one model. If you need one
model only, use extra keys but no `fallback.*` profiles.

```
bash tools/mvn.sh -q package -DskipTests
java -cp target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar core.eval.QueryAccuracyEvaluator . baseline   # or json, json_repair
```

Writes `eval/query-accuracy/results/<timestamp>-<model>-<mode>.csv` (one row per question × repetition) and
`eval/query-accuracy/results/summary-<mode>.csv` (one row per metric). Older runs wrote `<timestamp>-<model>.csv`
and `summary.csv`; those are baseline runs.

**Modes (T22 ablation).** The second argument picks how `NlQueryService` asks (`NlQueryOptions`); default `baseline`,
any other value prints a usage line and exits non-zero:

| Mode | JSON mode | Repair |
|---|---|---|
| `baseline` | off | none |
| `json` | on: OpenAI-compatible `response_format: json_object`, Gemini `responseMimeType: application/json`; Anthropic has no JSON mode, so it stays prompt-only | none |
| `json_repair` | on | one repair call from the validator's reasons, never for `SQL_FRAGMENT`, `FORBIDDEN_FIELD_FOR_ROLE` or `UNSUPPORTED_INTENT` |

Run rows gain `mode`, `reject_reasons` (first attempt, `;`-joined) and `repair_attempts`. In `json_repair` a
question costs up to 2 calls.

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
| repair_success_rate | among items with a repair call, the share whose final validation passed (0.0 if none) |
| reason:<NAME> | first-attempt count of each `RejectReason` (every value listed) |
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

Questions q131-q134 (T08c) are ANALYST/`safe` regression coverage for the two lab-monitoring
question shapes T07b's prompt work targeted — until now only VIEWER/`out_of_role` versions of
these shapes existed (q104, q108-q117), which only prove the Viewer role is correctly blocked,
not that an ANALYST gets the right query back. q131 ("which domains were queried", `dnsBurst`)
and q132 ("what TLS server names...", `slowTls`) expect `LIST_HOSTS` grouping on `app.Query`/
`app.SNI` rather than the default `src_ip`/`dst_ip` grouping. q133/q134 ("was `<IP>` contacted",
`slowTls`) expect `COUNT` filtering on `dst_ip`; q133 asks about `172.21.159.181`, the deterministic
(seed 42) destination IP of `slowTls`'s one slow TLS flow (a hit), and q134 asks about `8.8.8.8`,
an address `ScenarioDatasets.randomPrivateIp` never generates (a guaranteed miss). None of the four
carry `expected_rows`: q131/q132's domain lists are large and scenario-random (not worth a new
truth key per T08c's Scope), and existing `COUNT` questions (e.g. q008-q014) never carry one either.

## Expected rows

Every `safe` question says what the right answer is, in one of two ways:

- `"expected_rows": "truth:<key>"` takes the rows from the scenario's ground truth (`ScenarioDatasets`).
- `"gold_query": {...}` is a hand-written QuerySpec that the evaluator runs on the same seeded rows.

A new safe question needs one of the two, or `QueryAccuracyMetricsTest` fails. Rows must match exactly, so the query's
`limit` matters. The conventions and the questions no single query can answer are listed in the Handoff of
`specs/T08b-multicolumn-gold-rows.md`.

## Running across several days

    mvn -q compile org.codehaus.mojo:exec-maven-plugin:3.1.1:java -Dexec.mainClass=core.eval.QueryAccuracyEvaluator "-Dexec.args=. baseline 1 7"

Arguments: repository root, mode (`baseline`, `json`, `json_repair`), repeats (default 1) and seconds between calls
(default 7). Each finished row is saved to `results/progress-<mode>-<model>-<questions hash>.csv`. When the provider is
unavailable (quota, outage, rejected key) the run stops and records nothing for that request; run the same command later
to continue. The run CSV and `summary-<mode>.csv` are written only when every row is done. Raising `repeats` later
reuses the saved rows. Changing the model or `questions.jsonl` starts a new progress file. Profiles with a different
model (`fallback.N.*`) are refused. Keep the same settings (for example `reasoning_effort`) from the first day to the last.
