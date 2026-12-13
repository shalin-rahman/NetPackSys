# T12 — RQ2 evaluation harness + scenario set
Status: TODO | Depends: T03, T11 | RQ: 2 | Size: M

## Goal
Produce the RQ2 numbers for conditions A, B, C, plus a sample for manual annotation.

## Scope
- Create: `src/core/eval/Rq2Evaluator.java` (main), `src/core/eval/Rq2Metrics.java`, `src/core/eval/AnnotationExport.java`
- Create data: `eval/rq2/cases.jsonl` (≥48 cases), `eval/rq2/README.md` (protocol, formulas, annotation guide)
- Create tests: `src/tests/core/eval/Rq2MetricsTest.java`
- Output: `eval/rq2/results/<ts>-<model>-<cond>.csv`, `summary.csv`, `annotation_sample.csv`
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

Metrics (`Rq2Metrics`, pure functions, per condition):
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

## Acceptance tests — `Rq2MetricsTest`
1. Each metric on hand-built inputs equals the hand-computed value.
2. Cohen's κ on a textbook 2×2 example equals the known value (±0.001).
3. Dry run with ScriptedLlmClient over 3 cases × 3 conditions writes 9 result rows + summary.
4. Annotation sample is identical for the same seed.

## Done when
- [ ] `mvn -q test -Dtest=Rq2MetricsTest` green; `mvn -q test` green
- [ ] `cases.jsonl` validates (scenarios exist, ≥25% unanswerable)
- [ ] One real run + annotation completed; `summary.csv` saved (user-triggered)

## Context
Contract sections of T03, T10, T11; CSV conventions in `specs/T08-rq1-eval-harness.md`.

## Handoff
