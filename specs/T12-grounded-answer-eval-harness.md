# T12 — Grounded answer evaluation harness + scenario set
Status: IN_PROGRESS | Depends: T03, T11 | RQ: 2 | Size: M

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
| traceability_rate | FACT claims with ≥1 valid citation / FACT claims (A/B from annotation) |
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
- **Only condition C produces automatic metrics.** `GroundedAnswerService` (T11) only parses a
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
