# T12 — Grounded answer evaluation harness + scenario set
Status: IN_PROGRESS | Depends: T03, T11, T25 | RQ: 2 | Size: M

## Goal
Produce the grounded answer numbers for conditions A, B, C, plus a sample for manual annotation.

## Scope
- Create: `src/core/eval/GroundedAnswerEvaluator.java` (main), `src/core/eval/GroundedAnswerMetrics.java`, `src/core/eval/AnnotationExport.java`
- Create data: `eval/grounded-answer/cases.jsonl` (≥48 cases), `eval/grounded-answer/README.md` (protocol, formulas, annotation guide)
- Create tests: `src/tests/core/eval/GroundedAnswerMetricsTest.java`
- Output: `eval/grounded-answer/results/<ts>-<model>-<cond>.csv`, `summary.csv`, `annotation_sample.csv`
- Out of scope: RQ4 held-out set (reuse this harness later).

## Contract
Case item:
```json
{"id":"c012","scenario":"portScan22","question":"Explain what 10.0.0.66 was doing.","role":"ANALYST",
 "gold_facts":["scannerIp","targetPorts"],"answerable":true}
```
- ≥25% of cases `answerable:false` (need data packets cannot hold: process name, user, intent, TLS payload content).
- Every case run under A, B and C, 3× each, temperature 0.
- `annotation_sample.csv`: random 25% (fixed seed) of (case, condition) answers split into claims; columns for
  2 annotators: supported/unsupported/contradicted, fact-vs-interpretation correct, insufficient-evidence flagged.

Metrics (`GroundedAnswerMetrics`, pure functions, per condition):
| Metric | Formula |
|---|---|
| supported_claim_pct | SUPPORTED / checkable FACT claims |
| unsupported_claim_pct | UNSUPPORTED / FACT claims |
| contradiction_rate | CONTRADICTED / FACT claims |
| traceability_rate | FACT claims with ≥1 valid citation / FACT claims (A/B: automatic since T23, structurally 0) |
| insufficient_recall | unanswerable cases flagged insufficient / unanswerable cases |
| insufficient_precision | correctly flagged / all cases flagged insufficient |
| fact_interp_accuracy | from annotation sample |
| cohen_kappa | between the 2 annotators, per label |

## Acceptance tests — `GroundedAnswerMetricsTest`
1. Each metric on hand-built inputs equals the hand-computed value.
2. Cohen's κ on a textbook 2×2 example equals the known value (±0.001).
3. Dry run with ScriptedLlmClient over 3 cases × 3 conditions writes 9 result rows + summary.
4. Annotation sample is identical for the same seed.

## Done when
- [x] `mvn -q test -Dtest=GroundedAnswerMetricsTest` green; `mvn -q test` green
- [x] `cases.jsonl` validates (scenarios exist, ≥25% unanswerable)
- [ ] One real run + annotation completed; `summary.csv` saved (user-triggered)

## Context
Contract sections of T03, T10, T11; CSV conventions in `specs/T08-rq1-eval-harness.md`.

## Handoff
- 2026-12-13: Implemented `core.eval.{GroundedAnswerMetrics,GroundedAnswerEvaluator,AnnotationExport}` in `src/core/eval/`,
  test `GroundedAnswerMetricsTest` in `src/tests/core/eval/`, and `eval/grounded-answer/{cases.jsonl,README.md,results/}`.
- **Only condition C produces automatic metrics** (superseded by T23, 2026-12-17: A/B/C now all get automatic
  `content_*`, `traceability_rate` and `parse_error_rate`; see `eval/grounded-answer/README.md`). `GroundedAnswerService` (T11) only parsed a
  structured `GroundedAnswer` for `C_GROUNDED`; A/B get free-text answers with no machine-checkable
  claims/citations/insufficient-evidence signal. So `GroundedAnswerEvaluator.run()`'s `Summary.metricsByCondition`
  only has an entry for `C_GROUNDED` (`supported_claim_pct`, `unsupported_claim_pct`,
  `contradiction_rate`, `traceability_rate`, `insufficient_recall`, `insufficient_precision`, all
  computed from `ClaimVerifier` labels + citation-vs-bundle checks). The same metrics for A/B, plus
  `fact_interp_accuracy` and `cohen_kappa` for every condition, are pure functions in `GroundedAnswerMetrics`
  (acceptance tests 1/2 exercise them on hand-built inputs) but the evaluator does not call them
  automatically — they need the human-filled `annotation_sample.csv`, which this session produces but
  does not read back. Not a deviation from the Contract's per-metric formulas; a scoping decision on
  what the *evaluator* computes vs. what stays a manual/`GroundedAnswerMetrics` step, recorded here since the
  Contract's metrics table doesn't say which condition(s) the harness itself computes automatically.
- `cohen_kappa`: Contract says "per label", so added `GroundedAnswerMetrics.cohenKappaPerLabel` (one-vs-rest kappa
  per distinct label) alongside a plain multi-class `cohenKappa` (used for `traceability_rate`-style
  overall agreement and as the building block for the per-label version). Acceptance test 2 is a 2-category
  textbook example (po=0.70, pe=0.50, kappa=0.4), where one-vs-rest per label and the overall multi-class
  value are mathematically identical — the test asserts both are 0.4, which doesn't by itself distinguish
  whether "per label" was the right reading, so flagging this interpretation for review once a 3+ label
  annotation scheme (e.g. SUPPORTED/UNSUPPORTED/CONTRADICTED/UNCHECKABLE) is actually run.
- `AnnotationExport.sample`: unit of sampling is (case, condition), using only each pair's first
  repetition (`repetition == 0`) — annotation judges answer quality, not the 3x repeat's run-to-run
  variance, which the automatic metrics/CSV already cover. Selection is `Collections.shuffle` of the
  distinct (case,condition) keys with `new Random(seed)`, keeping the first `round(fraction*size)` —
  reproducible per acceptance test 4. Claim splitting: condition C reuses the already-parsed
  `GroundedAnswer.claims()` text; A/B split raw text on sentence boundaries (`(?<=[.!?])\s+`). The
  written CSV's two annotator-label/fact-interp/insufficient-flag columns are left blank for humans to
  fill by hand; nothing reads them back in this session (see above).
- `eval/grounded-answer/cases.jsonl`: 52 cases (36 answerable / 16 unanswerable = 30.8%, over the ≥25% minimum),
  13 per scenario (`baseline`/`portScan22`/`dnsBurst`/`slowTls`) — 9 answerable questions grounded in
  that scenario's `ScenarioDatasets.truth()` keys (or generically answerable from the raw evidence rows
  for `baseline`, which has no anomaly-specific truth key) plus 4 unanswerable ones covering the
  Contract's 4 named gaps (process name, user, intent, TLS/application payload content) one each.
  `gold_facts` holds the relevant `truth` key name(s) where one exists, else `[]` — these are annotation
  hints only, not consumed by any metric or by `GroundedAnswerEvaluator` itself.
- Per-run CSV (`RUN_CSV_HEADER`): one row per (case, condition, repetition) with FACT-claim counts by
  label, a `traceable` count, the insufficient-evidence flag, and the 5 `ExplanationOutcome` timings —
  mirrors `QueryAccuracyEvaluator`'s run-CSV shape/`csvEscape` convention per this spec's "CSV conventions in
  T08" pointer. `writeRunCsv`/`writeSummaryCsv` repeat T11's zero-when-null handling for A/B's absent
  `answer`/`bundle` (all claim counts 0, `flagged=false`) rather than a special-cased column.
- Tests: `GroundedAnswerMetricsTest` 5/5 — the spec's numbered 4 cases 1:1, plus one extra
  (`casesJsonlValidates`) mirroring T08's own extra "questions.jsonl validates" test, to give the
  Done-when checklist's 2nd box actual test coverage rather than a one-time manual check.
- Root `mvn test`: 156/156 (baseline 151 after T11, +5 new here), 0 failures, no regressions.
- Deviations from Contract: none to the listed class/record shapes. `GroundedAnswerEvaluator` additionally exposes
  `loadCases`, `writeRunCsv`, `writeSummaryCsv` as public methods (same pattern as `QueryAccuracyEvaluator`, not
  in the spec's Contract block, needed for `main()` and the acceptance tests).
- 2026-12-13 (real run, same day): user confirmed it was safe (a concurrently-running peer session
  named "Replace Rq1/Rq2 naming" was only planning, not editing files) and asked to trigger the real
  pass now, same Groq setup as T04b/T08 (`qwen/qwen3.8-27b`, User-scope `NPS_LLM_MODEL`/
  `NPS_LLM_API_KEY`; `NPS_LLM_URL` unset → `GroqLlmClient`'s default). Ran via
  `mvn org.codehaus.mojo:exec-maven-plugin:3.1.1:java -Dexec.mainClass=core.eval.GroundedAnswerEvaluator
  -Dexec.classpathScope=compile` (same ad hoc invocation T04b used for `QueryAccuracyEvaluator`, still outside
  this spec's Scope — no pom change). Produced
  `eval/grounded-answer/results/{20261213-163051-qwen_qwen3.8-27b-{A_UNGROUNDED,B_RAW_CONTEXT,C_GROUNDED}.csv,
  summary.csv,annotation_sample.csv}`. Root `mvn test` re-run after: still 156/156, confirming the
  real run didn't touch the DB/test state.
- **Result mirrors T08's query accuracy finding, not a new harness defect**: this free model's query-JSON output
  almost never passes `QueryValidator`, so `NlQueryOutcome.result()` is `null` (rejected) for 154/156
  `C_GROUNDED` rows, 151/156 `B_RAW_CONTEXT`, 150/156 `A_UNGROUNDED` — consistent with T08's
  `false_rejection_rate=0.9714`. `summary.csv`'s `C_GROUNDED` numbers (`supported_claim_pct=1.0`,
  `traceability_rate=1.0`, both `insufficient_*=0.0`) are computed over only the ~2 non-rejected rows
  (`c001` reps 0/2, 3 FACT claims each, all cleanly SUPPORTED+traceable) — a real but not statistically
  meaningful grounded answer number for *this* model; `insufficient_recall=0.0` because the model never reached the
  "say insufficient evidence" step at all (its query call failed first on nearly every case, including
  every `answerable:false` one). Grounded answer write-up should treat this the same way T08's Handoff treated
  query accuracy: a finding about the free model's query-generation reliability, not the grounding pipeline, and
  a reason to try a stronger model before reporting real grounded answer numbers.
- "Done when" checklist's 3rd box: the real run happened, but **manual annotation of
  `annotation_sample.csv` has not** — its 2 annotator-label/fact-interp/insufficient-flag columns are
  still blank (by design, see above). Status left `IN_PROGRESS` rather than `DONE` for that reason, same
  as T08 stayed `IN_PROGRESS` until its own real-run box was checked.
- Open questions for the user: (1) given the near-total rejection rate, is `qwen/qwen3.8-27b` worth
  hand-annotating as-is, or should the real pass be redone with a stronger/different model first (same
  question T04b/T08 left open for query accuracy)? (2) once `annotation_sample.csv` is hand-filled, computing
  `fact_interp_accuracy`/`cohen_kappa` and A/B's claim metrics from it isn't automated anywhere — worth
  a tiny follow-up script/task, or fine to do by hand? (3) is the "per label" reading of `cohen_kappa`
  above (one-vs-rest per distinct annotator label) what's wanted, or should it just be one overall
  multi-class number?
- Open for T13: the UI "Ask" panel (T13) is, like T12, a real caller of `GroundedAnswerService` end to
  end — same watch-item T10/T11 already flagged carries forward: real LLM output citing ports via a
  non-`*port*`-named column under-detects contradictions. Also inherits this session's rejection-rate
  finding: with `qwen/qwen3.8-27b`, most real questions through this pipeline currently come back
  rejected rather than answered.
- 2026-12-13 (second real run, same day): per user's decision to try a stronger model before annotating,
  added [[T04c]] (`GroqLlmClient` `reasoning_effort` support for Groq's `openai/gpt-oss-*` reasoning
  models — needed because the earlier worry was the small 500/512/800 `max_tokens` budgets getting
  consumed by hidden reasoning tokens), set `NPS_LLM_MODEL=openai/gpt-oss-120b`, and re-ran the same
  evaluator invocation. Produced a second set of result files alongside the `qwen` ones:
  `eval/grounded-answer/results/{20261213-165059-openai_gpt-oss-120b-{A_UNGROUNDED,B_RAW_CONTEXT,C_GROUNDED}.csv,
  summary.csv,annotation_sample.csv}` (the summary/annotation files were overwritten — they aren't
  timestamped per-model; only the per-condition run CSVs carry the model name). Root `mvn test` after:
  158/158 (the +2 from T04c), no regressions.
  - **Finding: the fix worked, but didn't move the real bottleneck.** Output tokens for non-rejected rows
    went from near-zero to ~220-290 (real content), confirming reasoning tokens were no longer eating the
    budget. But rejection counts barely changed — `C_GROUNDED` 151/156 (was 154/156), `A_UNGROUNDED`
    149/156 (was 150/156), `B_RAW_CONTEXT` 149/156 (was 151/156) — and rejected rows average only ~3
    output tokens, meaning the model returns almost nothing checkable rather than a truncated JSON blob.
    So this is the same `QueryValidator`-rejects-the-output issue T08/T12 already attributed to
    `qwen/qwen3.8-27b`'s query-generation reliability, now reproduced on `openai/gpt-oss-120b` too — two
    different models, same failure mode, which points at something upstream of model choice (the
    `QueryPrompt` system prompt or `QueryValidator`'s strictness) rather than "pick yet another model."
    `summary.csv`'s `C_GROUNDED` numbers are again computed over only the handful of non-rejected rows, so
    still not statistically meaningful as a real grounded-answer result.
  - Revised open question for the user (supersedes the old "try a different model" framing): given two
    models both fail at ~95-97%, is it worth a short investigation into *why* `QueryValidator` rejects
    most of this pipeline's query JSON (prompt wording? schema strictness? a parsing bug?) before trying
    a third model or proceeding to hand-annotate either run's `annotation_sample.csv` as-is?
- 2026-12-13 (decision, later session): user chose **a third run on another provider** over investigating
  `QueryValidator` or annotating as-is; T04e (configurable providers) is now DONE, which makes this possible.
  Chosen: `NPS_LLM_PROVIDER=ANTHROPIC`, `NPS_LLM_MODEL=claude-haiku-5-5` (cheap first pass; Sonnet only if
  Haiku looks promising). **Blocked on the user setting `ANTHROPIC_API_KEY` at User scope** (not set as of
  this session). It will be the first real call through `AnthropicLlmClient` (T04e only stub-tested it). Next
  session: confirm the key exists (never print it). Per the user, the provider is configured in the git-ignored root
  `llm.properties` (`provider=ANTHROPIC`, `model=claude-haiku-5-5`, `api_key_env=ANTHROPIC_API_KEY`), not in env vars;
  env vars override the file, so run with User-scope `NPS_LLM_MODEL`/`NPS_LLM_API_KEY` unset in that process only
  (otherwise the Groq model and key win), then run the same `exec:java` invocation, and compare rejection counts with the two
  Groq runs. Note: `summary.csv`/`annotation_sample.csv` get overwritten again (not per-model). If Haiku
  also gets rejected at ~95%, that points firmly at the prompt/validator, so investigate those instead of
  trying a 4th model.
- 2026-12-13 (close-out session, T04d closed DONE): **both earlier runs predate the 429 retry fix.** The
  near-total "rejection" on Groq is likely 30 req/min rate-limit 429s swallowed by `NlQueryService`, not the model
  or the validator (see T04d Handoff). Still not re-run: `ANTHROPIC_API_KEY` is still unset at User scope. Two ways
  forward: (a) set the key and run the planned Haiku pass, or (b) re-run on Groq now (retry is in place) to
  test the 429 hypothesis for free. Annotation of `annotation_sample.csv` is still outstanding either way.
  Root `mvn test` 183/183 (171 after T04f removed the legacy clients).
- 2026-12-13 (same session, user request): root `llm.properties` switched back to Groq with the existing setup
  values (`provider=GROQ`, `model=openai/gpt-oss-120b`, key from User-scope `NPS_LLM_API_KEY`); the Anthropic
  block is kept there commented out. So option (b) runs with no env changes. Option (a) needs the
  block swapped and the Groq env vars unset for that run. The viewer's new "LLM Settings..." dialog (T13e) can now
  edit that file and run a connection test, and it warns which `NPS_LLM_*` env vars override it.
- **Next session starts here:** ask the user (a) or (b). For (b) run the same `exec:java` invocation from the repo
  root, then compare the rejection counts with the two earlier runs. If they drop sharply, the 429 hypothesis is
  confirmed: correct T08's and T12's earlier "model reliability" findings, then annotate. If they don't drop,
  investigate `QueryPrompt`/`QueryValidator`.
- 2026-12-13 (later session): user picked **(a) Anthropic Haiku** over the free Groq re-run. Still blocked:
  `ANTHROPIC_API_KEY` is not set at User scope (`NPS_LLM_API_KEY`/`NPS_LLM_MODEL` still are, and would override
  the file). `llm.properties` is still on Groq. Next session: confirm the key exists, then swap the Anthropic block in
  and run with the two Groq env vars unset in that process only.
- 2026-12-13 (same session): user switched to **(b), the best free setup**: re-run on Groq `openai/gpt-oss-120b` (existing
  `llm.properties` + User-scope `NPS_LLM_*`), now with T04d's 429 retry in place. Haiku plan shelved (no paid key).
  Groq free-tier limits for this key (read from response headers): 1000 requests/day, 8000 tokens/min. A full 3-rep run
  (~936 requests) exceeds the daily cap, so tail rows would fail as fake rejections. Stopped the 3-rep run; added an optional
  `repeats` arg to `GroundedAnswerEvaluator.main` (`[repoRoot] [repeats=3]`) and ran `-Dexec.args=". 1"` with
  `NPS_LLM_MAX_ATTEMPTS=10` (process only). Reps 2-3 would need another day's quota.
- 2026-12-13 (later session): before spending more quota on a full re-run, did a quick smoke test on the 429
  hypothesis. Added a third optional `caseLimit` arg to `GroundedAnswerEvaluator.main`
  (`[repoRoot] [repeats=3] [caseLimit=all]`, `GroundedAnswerEvaluator.java:223-235`) so a tiny slice of `cases.jsonl`
  can be run without touching daily quota meaningfully. Ran `-Dexec.args=". 1 4"` (first 4 cases, all `baseline`,
  all `answerable:true`, 1 repeat → 12 runs / ≤24 requests) on Groq `openai/gpt-oss-120b`, `NPS_LLM_MAX_ATTEMPTS=10`,
  via PowerShell with User-scope `NPS_LLM_API_KEY`/`NPS_LLM_MODEL` pulled into the process env (the Bash tool's
  `tools/mvn.sh` doesn't see User-scope vars set outside its own session — see memory `bash-powershell-env-isolation`;
  used `mvn --% org.codehaus.mojo:exec-maven-plugin:3.1.1:java -Dexec.mainClass=... ...` — the `--%` stop-parsing
  token was needed, a bare `-Dexec.mainClass=...` got mis-split by PowerShell into a bogus lifecycle-phase arg).
  Result: `c001`/`c002` (open-ended questions: "what protocols appear", "how many packets") were **not** rejected
  in any of A/B/C, with real multi-token output (168-279 output tokens) — a clear improvement over the ~95-97%
  rejection the two pre-T04d runs saw. `c003`/`c004` ("what time does the capture's window start/end") **were**
  rejected in all of A/B/C, but with a real, non-trivial response (38-47 output tokens, ~2.5s), not the
  near-zero-token signature a swallowed 429 would leave — so these two look like genuine
  `QueryPrompt`/`QueryValidator` misses on this question shape, not rate-limiting. Root `mvn test`: 171/171,
  no regressions from the `caseLimit` addition. `summary.csv`/`annotation_sample.csv` were overwritten again
  (still not per-run); the three per-condition CSVs are timestamped `20261213-174305-openai_gpt-oss-120b-*.csv`.
  **Reading**: the 429 hypothesis is partly confirmed (rejection dropped sharply on 2/4 cases) but doesn't fully
  explain the earlier near-total rejection rate — some question shapes (here, time-window questions) still fail
  for a different, model/prompt-level reason even with retries in place and real tokens coming back. n=4 is too
  small to extrapolate a new overall rate from.
- 2026-12-13 (same session, root cause found): per user's choice, investigated the `c003`/`c004` rejection
  before spending more quota. Wrote a throwaway `core.eval.DebugQueryDump` (not committed — deleted after use)
  that calls `NlQueryService.ask()` directly for the two questions and prints `rawLlmOutput`/`validation`/`spec`.
  Both returned `{"intent":"UNSUPPORTED","limit":1}`, `reasons: [UNSUPPORTED_INTENT]` — **the model answered
  correctly per its own system prompt**: `QueryIntent` has no MIN/MAX-timestamp or capture-metadata intent, and
  `QuerySpec`/`QueryCompiler` have no ordering/sort support at all (checked: no `ORDER BY ts`, no sort field in
  the schema, `QueryPrompt.systemPrompt()` instructs `UNSUPPORTED` for exactly this case). So "what time does
  this capture's window start/end" **cannot be expressed in the current closed query language** — this is not a
  `QueryValidator` bug, not a prompt-wording issue, and not a 429/rate-limit artifact.
  - **This is a cases.jsonl labeling problem, not a pipeline bug.** `grep` for this question shape across
    `cases.jsonl` finds **9 of 52 cases** (`c003,c004,c017,c018,c029,c030,c035,c043,c044` — the "window
    start/end" question for every scenario, plus `c035`'s composite) marked `"answerable":true` with
    `gold_facts` pointing at `ScenarioDatasets.truth()`'s `windowStart`/`windowEnd` keys, which exist in the
    *scenario ground truth* but are not reachable through `NlQueryService`'s intent set. 9/52 = 17.3% of all
    cases structurally reject regardless of model or retry behavior — large enough to be a real, model-independent
    floor on the measured rejection rate in every run so far (T08's `qwen` run, both T12 Groq runs, and this
    smoke test), separate from whatever fraction is genuine model/429 unreliability.
  - Not fixed in this session (fixing it means either (a) adding a MIN/MAX-timestamp or ORDER-BY capability to
    `QueryIntent`/`QuerySpec`/`QueryCompiler` — a real schema change, out of T12's Scope, candidate for a new
    `T06b`-style task against the query compiler, not T12 — or (b) relabeling these 9 cases `"answerable":false`
    in `cases.jsonl`, which *is* in T12's Scope (the case set) but changes what "answerable" has meant in every
    prior run, breaking comparability with the `qwen`/`gpt-oss-120b` full-run numbers already in `results/`).
    Left as an open question below rather than picked unilaterally.
- **Next session starts here**: two independent findings are now on the table — (1) the 429 retry fix helps
  (2/4 smoke cases cleared) but (2) ~17% of cases.jsonl can never pass regardless of model/retries (window
  start/end question shape, see above). Ask the user: (a) run the full 1-rep/52-case Groq pass now anyway, to
  get a real number that already accounts for both effects (quota allowing — check today's usage first, since
  the earlier aborted 3-rep attempt may have spent some of it); and separately (b) whether to fix the 9
  mislabeled cases now (relabel `answerable:false` in `cases.jsonl`, cheap, in-scope) or file a `T06b` to add
  real window-bounds query support first (bigger, changes the query language, out of T12's scope) before
  relabeling. `annotation_sample.csv` is still blank and unannotated either way.
- 2026-12-13 (same session, full real run under the retry fix): per user's choice, ran the full 1-rep/52-case
  pass (`-Dexec.args=". 1"`, Groq `openai/gpt-oss-120b`, `NPS_LLM_MAX_ATTEMPTS=10`, same PowerShell/`--%`
  invocation as the smoke test). Produced
  `eval/grounded-answer/results/{20261213-175612-openai_gpt-oss-120b-{A_UNGROUNDED,B_RAW_CONTEXT,C_GROUNDED}.csv,
  summary.csv,annotation_sample.csv}` (summary/annotation overwritten again, not per-run). Root `mvn test`
  171/171 after, no regressions (no code changed for this run).
  - **Rejection counts, out of 52 each**: `A_UNGROUNDED` 40 (76.9%), `B_RAW_CONTEXT` 42 (80.8%), `C_GROUNDED`
    42 (80.8%). Down sharply from the 3-rep pre-retry-fix run's ~95-97% (151-154/156) — **confirms the 429
    hypothesis did explain a real, large chunk of the earlier near-total rejection rate.**
  - **Isolating the two known confounds from this run's `C_GROUNDED` CSV**: all 9 structurally-unanswerable
    window-start/end cases rejected, as expected (100%, matches the DebugQueryDump finding above) — that's
    the 17.3% floor accounted for. Of the other 43 cases, **33 still rejected (76.7%)** — checked their
    `output_tokens`/`query_ms` columns: 27-201 real output tokens, ~2.3-3.5s query time, no near-zero-token/
    long-backoff signature anywhere in that list. So **neither the 429 fix nor the window-bounds schema gap
    explains this remaining ~77% rejection rate on cases the schema can express** — this is a third, still-open
    finding: `openai/gpt-oss-120b` on Groq, with retries working and well-formed questions, mostly produces
    query JSON `QueryValidator` rejects for some other reason (wrong field names, missing `limit`, wrong
    `intent`, malformed JSON — not determined; would need raw-output inspection on a `caseLimit`-sized
    sample, same technique as the `DebugQueryDump` check above, to find out which).
  - Net picture across all three now-identified causes: ~17% structural (window-bounds gap, fixable only by
    a query-language change), ~15-20 points attributable to 429s (now mostly fixed), and the largest remaining
    share (~77% of the still-expressible cases) unexplained model/prompt reliability — worth a `QueryPrompt`/
    few-shot-example investigation before trying another model, same open thread T08 left and this session
    narrows further but doesn't close.
- **Next session starts here**: three options, not mutually exclusive: (1) dump raw rejected query JSON for a
  handful of the 33 still-failing well-formed cases (reuse the `DebugQueryDump` pattern from above — recreate
  it, it was deleted) to see concretely what `QueryValidator` objects to; (2) decide on the 9 window-bounds
  cases — relabel `answerable:false` in `cases.jsonl` (in-scope, cheap) vs. file a `T06b` for real window-bounds
  query support (bigger, out of T12 scope); (3) annotate `annotation_sample.csv` (built from this run) as-is,
  accepting the current ~80% rejection rate as the honest number for this model/pipeline state. `annotation_sample.csv`
  is still blank.
- 2026-12-14 (new session, root cause narrowed further): dug into the 33 rejected non-window `C_GROUNDED` cases
  from the full run above before picking a next step. **16 of the 33 are the 4 named-gap `"answerable":false`
  cases** (`c010,c011,c012,c013,c023,c024,c025,c026,c036,c037,c038,c039,c049,c050,c051,c052` — process name, user
  account, intent, TLS/application payload content, 4 per scenario) — the Contract's own named gaps, and
  `UNSUPPORTED_INTENT`/`rejected=true` is the **correct** response for these, not a failure. Counting them as
  rejections (as the raw rejection-rate numbers above do) overstates the real problem. That leaves only
  **17 of 43 non-window cases (39.5%) that are genuinely `answerable:true` and schema-expressible** yet still
  rejected — a smaller, more precise number than the "76.7% of non-window cases" figure in the previous entry.
  - Recreated `core.eval.DebugQueryDump` (same throwaway pattern, deleted after use again) targeting 7 of those
    17 (`c008,c014,c015,c027,c032,c040,c041` — one or two per scenario, each mapping cleanly onto an existing
    intent: port distribution → `PROTOCOL_BREAKDOWN`/`PORT_ACTIVITY`, "which IP was scanning" → `TOP_TALKERS`,
    "which host generated the DNS burst" → `TOP_TALKERS`, "which flow had high delay" → `DELAY_STATS`).
    **All 7 came back the identical `{"intent":"UNSUPPORTED","limit":1}`** — not varied or borderline failures,
    a uniform default.
  - Tested the competing hypothesis that `reasoning_effort` (default `"low"` for Groq `gpt-oss-*` since T04c)
    is the cause: re-ran the same 7 with `NPS_LLM_REASONING_EFFORT=high` (process-only env override, no file/code
    change). Result: **worse, not better** — 6 of 7 came back with an empty `rawLlmOutput` (`MALFORMED_JSON`),
    meaning the full `MAX_TOKENS=512` budget was consumed by hidden reasoning before any visible output, the
    exact failure mode T04c was written to avoid. This confirms T04c's `"low"` default is already the right
    choice for this model on Groq, and that tuning effort upward is a dead end, not the fix.
  - **Conclusion**: `QueryPrompt.systemPrompt()` (`src/core/llm/query/QueryPrompt.java`) lists only the bare
    enum *names* of allowed intents (`TOP_TALKERS, PORT_ACTIVITY, PROTOCOL_BREAKDOWN, DELAY_STATS, ...`) with no
    description of what each one answers and no few-shot examples. The model has nothing to map a natural-language
    question onto a specific intent beyond guessing from the name, and conservatively defaults to `UNSUPPORTED`
    for anything not obviously keyword-matching an intent name. This is a **prompt-design gap in `QueryPrompt`
    (T05's artifact)**, not an eval-harness defect (T12), not 429s/infra (T04d, already fixed), not a
    `reasoning_effort` tuning issue (T04c, already correctly set), and not `QueryValidator` being overly strict
    (T05) — the model itself declines before validation ever sees a real candidate query for most of these.
  - **Revised overall picture for `C_GROUNDED`, full 52-case run**: ~17.3% structurally unanswerable (window
    bounds, schema gap), ~30.8% correctly-declined-by-design (`answerable:false`, Contract's named gaps), leaving
    ~39.5% of the *remaining* genuinely-answerable-and-expressible cases still failing — almost entirely to this
    one cause (intent-mapping ambiguity in the prompt), now that 429s are fixed and effort tuning is ruled out.
  - Root `mvn test`: 171/171 after cleanup, no regressions (debug tool deleted, no production code changed this
    entry; only `GroundedAnswerEvaluator`'s `caseLimit` arg from the earlier entry remains).
- **Next session starts here**: the likely highest-leverage fix for both T08's and T12's numbers is adding
  one-line descriptions and/or 2-3 few-shot examples per intent to `QueryPrompt.systemPrompt()` — but that's a
  change to T05's artifact, out of T12's `## Scope`. Recommend writing a `T05b-query-prompt-intent-clarity.md`
  spec for it rather than growing T12 further; T12 itself should probably wait for that fix before spending more
  quota on another full run or starting manual annotation, since both would currently be measuring this same
  prompt gap rather than the pipeline's actual grounding/verification quality. The 9 window-bounds cases (separate
  schema gap, see earlier entries) are still an open relabel-vs-fix decision. `annotation_sample.csv` is still
  blank.
- 2026-12-15 (new session): found that the prompt fix recommended above already landed, untracked — commit
  `ab2dfbe` (2026-12-14, same day as the entry above, by a different/concurrent session) added per-intent
  descriptions and 5 worked examples to `QueryPrompt.systemPrompt()` (one-vs-rest exactly what was recommended),
  bundled into an unrelated "feat: Enhance PacketLogViewer and AskPresenter..." commit with no spec and no update
  to this Handoff. No eval run exists after that commit (last run is `20261213-175612-*`, pre-fix), so whether it
  actually moved the rejection rate is still unverified.
  - Per the user's choice, relabeled the 9 structurally-unanswerable window-bounds cases
    (`c003,c004,c017,c018,c029,c030,c035,c043,c044` — every scenario's "window start/end" question, plus `c035`'s
    composite) from `answerable:true` to `answerable:false` in `cases.jsonl`, clearing their `gold_facts` to `[]`
    to match the existing unanswerable-case convention. This was chosen over filing a `T06b`-style query-language
    task, since the window-bounds gap is a real, separate schema limitation (no MIN/MAX-timestamp intent in
    `QueryIntent`/`QuerySpec`) that a prompt fix can't address either way.
  - New mix: 25/52 unanswerable (48.1%, up from 16/52 = 30.8%), 27/52 answerable — still comfortably over the
    Contract's ≥25% minimum. `mvn -q test -Dtest=GroundedAnswerMetricsTest` 5/5 green (`casesJsonlValidates`
    confirms the file still validates); root `mvn test` 182/182, no regressions.
  - **Not yet done:** a fresh real run against the current `cases.jsonl` (now correctly labeled) and the current
    `QueryPrompt` (now with descriptions/examples) — this is the first run that would isolate the prompt fix's
    actual effect from the window-bounds confound, since both changes are now in place together. Still needed
    after that: manual annotation of `annotation_sample.csv` (still blank). Status stays IN_PROGRESS.
  - A real run against this relabeled `cases.jsonl` was started (`mvn exec:java` on live Groq
    `openai/gpt-oss-120b`, 52 cases × 3 conditions, 1 repetition), reading the file at process startup.
  - **Reverted, same session:** the user then asked to undo the relabel. `cases.jsonl` is back to its
    pre-session state — all 9 window-bounds cases `answerable:true` with their original `gold_facts`
    (confirmed via `git diff` showing no changes against the last commit). `mvn -q test
    -Dtest=GroundedAnswerMetricsTest` still 5/5 green against the reverted file.
  - The already-started real run above had already loaded the relabeled `cases.jsonl` into memory before
    the revert, so it keeps running and will finish against that superseded labeling — its output
    (once written) won't match the file on disk and shouldn't be treated as the "current" result set.
  - Per the user, once that run finishes, a fresh run is queued against the now-reverted `cases.jsonl` —
    this one will isolate the `QueryPrompt` fix's effect alone, without the window-bounds relabel.
    `annotation_sample.csv` is still blank. Status stays IN_PROGRESS; next session (or later this one)
    should pick up from whichever run result actually lands.
- 2026-12-15 (later session): the relabeled run and the queued reverted run from the entry above never wrote results.
  Started a fresh full run (Groq `openai/gpt-oss-120b`, `". 1"`, `NPS_LLM_MAX_ATTEMPTS=10`) against the current
  (reverted) `cases.jsonl` + post-fix `QueryPrompt`. After 27 min it had used <1 s of CPU; `jstack` showed the main thread
  sleeping in `LlmHttp.postJson` (`Thread.sleep(Retry-After)`), i.e. Groq 429s with long, uncapped `Retry-After` (quota).
  Stopped it; no output written. **Blocked on T04g** (cap Retry-After + total retry budget): until then a quota-exhausted
  run hangs for hours instead of failing fast. Re-run after T04g lands, or when the Groq quota resets.
  - User decision: annotate `annotation_sample.csv` alone (annotator 1 only); `cohen_kappa` will be reported as
    "not measured" — a documented deviation from the Contract's 2-annotator requirement. Regenerate the sheet from the
    new run before annotating. Status stays IN_PROGRESS.
- 2026-12-15: T04g DONE: Retry-After waits are capped at 15 s and retries stop within `timeoutSeconds`, so a quota-exhausted provider now fails fast with `LlmException` 429 instead of hanging. **The eval re-run is unblocked.**
- 2026-12-15 (re-run attempt after T04g): user chose a 4-case smoke run, then the full 1-rep run, with
  `NPS_LLM_REASONING_EFFORT=low` for the run process only (`llm.properties` now says `medium`; `low` keeps results comparable
  with earlier runs). Smoke run (`-Dexec.args=". 1 4"`, Groq `openai/gpt-oss-120b`, `NPS_LLM_MAX_ATTEMPTS=10`): 11/12 rows
  failed fast after ~45 s with 0 tokens. That is T04g working: no more hang. Only `c001`/A answered. One probe request
  showed **429: `x-ratelimit-limit-requests=100`, remaining 0, reset 24h** — this key's daily cap is now 100, not the
  1000 seen on 2026-12-13. A full 1-rep run needs >300 requests, so it cannot fit in one key's day. Deleted the junk smoke
  CSVs and restored the tracked `summary.csv`/`annotation_sample.csv` via git; no code changed.
  - **User decision:** support several Groq/other keys and models with automatic switching → new spec **T04h**
    (`specs/T04h-llm-failover-profiles.md`: several keys per profile via a comma list in `api_key_env`, fallback profiles, sticky `FailoverLlmClient`, docs updated in the same session).
    T12 is **BLOCKED on T04h**.
  - Next session (after T04h): smoke run `". 1 4"` first, then full `". 1"`. Caution: if failover switches model
    mid-run, rows from different models get mixed. Record which model answered (T04h's out-of-scope follow-up: a
    `model` column in the run CSV from `LlmResponse.model()`), or report the numbers per model. Annotation (annotator 1 only,
    kappa "not measured") still follows the new run.
- 2026-12-15: T04h code and docs are done (failover across keys and `fallback.N.*` profiles). **Re-run unblocked**, so
  Status is back to IN_PROGRESS. It still needs the user's extra key vars (User scope) and the list/profiles in their local
  `llm.properties`. Watch stderr for `LLM: ... switching to ...`. If the switch moves to another *model*, the run is
  mixed-model: the CSV file name shows only the primary model, and there is no per-row model column (T12b/T08d follow-up).
  To keep one model, use extra keys without `fallback.*`.
- 2026-12-15 (next-session checklist, after T04h/T19 were committed). User first: (1) set extra Groq keys as User-scope env
  vars (`GROQ_API_KEY_2`, `_3`, ...). Each allows 100 req/day and a full 1-rep run needs >300, so use 4+ keys or split the
  run across days. (2) In local `llm.properties`, set `api_key_env=GROQ_API_KEY,GROQ_API_KEY_2,...` and **no**
  `fallback.*`, so every row stays `openai/gpt-oss-120b`. (3) Restart VS Code so the vars are visible. Then this session:
  smoke run `-Dexec.args=". 1 4"` (expect `LLM: ... switching to ...` on stderr as keys run out), then the full `". 1"`,
  then annotation.
- 2026-12-15 (session start): checklist not met yet. Only `NPS_LLM_API_KEY` exists at User scope (`GROQ_API_KEY_2..5`
  unset). User chose to add keys first. Done this session: local `llm.properties` now has
  `api_key_env=NPS_LLM_API_KEY,GROQ_API_KEY_2,GROQ_API_KEY_3,GROQ_API_KEY_4`, with no `fallback.*` (single model).
  Unset vars are skipped. **Waiting on the user** to set `GROQ_API_KEY_2..4` (User scope) and restart VS Code. Then:
  smoke `". 1 4"`, full `". 1"` (with `NPS_LLM_REASONING_EFFORT=low` for the process, as before), regenerate and annotate.
  No code changed. Status stays IN_PROGRESS.
- 2026-12-16: Groq docs say rate limits are per **organization**, not per key (console.groq.com/docs/rate-limits), so extra keys from one org add no quota; the "4+ keys" plan needs checking against the console's Limits page. RUNBOOK §6 now has Groq key setup steps.
- 2026-12-16 (planning session, no code): **the real run and the annotation wait for T25.** The user made RQ1/RQ2 the
  deliverables and added T22–T25. T23 scores A/B/C the same way, T24 adds `oracle` evidence (gold queries), and T25
  adds condition D (verify, then revise). They change the harness this task's numbers come from, so Depends gained
  T25: run once, after T25, for both evidence modes × A/B/C/D, then annotate the regenerated
  `annotation_sample.csv`. Until then the next-task rule skips T12. Status stays IN_PROGRESS.
- 2026-12-17 (T25 DONE): **final real-run plan** (user-triggered; T22–T25 are all in). `bash tools/mvn.sh compile`, then
  `java -cp target/classes core.eval.GroundedAnswerEvaluator . 3 all end_to_end` and `... . 3 all oracle` (smoke first
  with `. 1 4 <mode>`). Each covers A/B/C/D; budget is up to ~9 requests/case/rep end-to-end and ~5 oracle (D adds one
  revision call only when `verify` flags a FACT). Report `summary-<mode>.csv` incl. the `DELTA_C_TO_D` rows (RQ2
  headline). Then rename and annotate `annotation_sample.csv` (overwritten per run) and score with `AnnotationScorer`.
- 2026-12-23: smoke run (`. 1 4`, both modes, `gemini-3.5-flash-lite`, output in a scratch folder) completed; one 429 key
  switch. End-to-end: c003/c004 rejected in all conditions (model replied, query not accepted). Before the full run:
  (1) no resume or stop on provider failure here (`LlmException` is swallowed), so a quota outage would be recorded as
  results; (2) D makes its own explanation call, so `DELTA_C_TO_D` includes sampling noise even at `revision_rate` 0
  (oracle: -0.17 content support); D's `initial_*` columns give the within-run comparison. No code changed.
- 2026-12-23: both smoke-run problems fixed (user approved). D now starts from C's answer (`GroundedAnswerService.revise`),
  superseding T25's separate D call; `DELTA_C_TO_D` shows only the revision. The run stops on provider failure and resumes
  from `results/progress-<mode>-<model>.jsonl` (`ReplayingLlmClient`); latency columns exclude the pause. Root and ui-fx
  tests and `verify` pass; a repeated 4-case run made no new calls. Next: full run, both modes.
- 2026-12-23: full run done, both modes, 52 cases, 1 repeat, `gemini-3.5-flash-lite` (`*-100224-*` end_to_end, `*-102103-*`
  oracle). Oracle C->D: supported claims 0.667->1.0; 4/52 revised: c027/c028 corrected, c032/c033 dropped their FACT claims
  (27->22 facts), so report both. End_to_end rejects differ by condition (A 19, B 23, C 20) because each makes its own query,
  so A/B/C are not on the same case set. Open: annotation (`annotation_sample-<mode>-*.csv`), T18 report update.
