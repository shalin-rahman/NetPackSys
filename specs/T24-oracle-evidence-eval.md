# T24 — Oracle-evidence mode for the grounded-answer eval
Status: DONE | Depends: T23 | RQ: 2 | Size: M

## Goal
Measure explanation quality separately from query generation. In `oracle` mode, the grounded-answer harness
builds each case's evidence bundle from a hand-written gold query instead of the model's own query. RQ2 then
reports both `end_to_end` and `oracle` numbers.

## Motivation
User request 2026-12-16. In T12's real run, the NL→query step was rejected for 154/156 C rows (150–151 for A/B).
Those cases never reached the explanation step, so the RQ2 numbers rested on about 2 rows. RQ1 already measures
query generation (T08, T22); RQ2 should not depend on it.

## Decisions (settled by the user 2026-12-16)
1. **Hand-written `gold_query` per case.** It is QuerySpec JSON in `eval/grounded-answer/cases.jsonl` and runs
   through the real `QueryCompiler` and `ReadOnlyExecutor`, so oracle evidence looks exactly like production
   evidence.
2. Unanswerable cases (`"answerable":false`, 16 today) get `"gold_query": null`, which gives an empty bundle.
   That tests the "insufficient evidence" behaviour.

## Scope
- Modify:
  - `eval/grounded-answer/cases.jsonl` (add `gold_query` to all 52 lines);
  - `eval/grounded-answer/README.md` (evidence modes, how gold queries were written);
  - `src/core/llm/grounding/GroundedAnswerService.java` (`explainWithEvidence`);
  - `src/core/eval/GroundedAnswerEvaluator.java` (`CaseItem.goldQuery`, `EvidenceMode`, args, CSV columns).
- Tests:
  - `src/tests/core/llm/grounding/GroundedAnswerServiceTest.java` (additions);
  - new `src/tests/core/eval/GroundedCasesGoldQueryTest.java`;
  - `GroundedAnswerEvaluatorTest` if T23 created it (additions).
- Out of scope:
  - changing questions or scenarios;
  - gold *answers* (gold_facts stays as is);
  - RQ1 eval changes;
  - condition D (T25).

## Contract
```java
package core.llm.grounding;
public final class GroundedAnswerService {
    public ExplanationOutcome explain(String question, Role role, String captureId, Condition condition); // unchanged behaviour
    /** Skips the NL->query step: explains the given result. query() of the outcome is a synthetic NlQueryOutcome
     *  (rawLlmOutput "", spec = the gold spec, validation ok, result = evidence, 0 tokens). */
    public ExplanationOutcome explainWithEvidence(String question, Role role, String captureId, Condition condition,
            QuerySpec goldSpec /* null = no evidence */, QueryResult evidence /* null or empty = empty bundle */);
}

package core.eval;
public final class GroundedAnswerEvaluator {
    public enum EvidenceMode { END_TO_END, ORACLE }
    public record CaseItem(String id, String scenario, String question, Role role,
            List<String> goldFacts, boolean answerable, String goldQueryJson /* null when absent */) {}
    public Summary run(List<CaseItem> cases, Map<String, ScenarioDatasets.Scenario> scenarios,
            GroundedAnswerService service, int repeats, EvidenceMode mode,
            QueryCompiler compiler, ReadOnlyExecutor executor, SqliteEvidenceStore store);
    // the old run(cases, scenarios, service, repeats) delegates with END_TO_END
}
```
Rules:
- **`explain` delegates to `explainWithEvidence`** after its own query step. Its observable output (timings
  keys, tokens, outcome fields) is unchanged, and so is the rejected-query path.
- **Oracle mode, per case.**
  - Parse `goldQueryJson` with `QuerySpec.fromJson`.
  - Compile it with `compiler.compile(spec, captureId, anchor, role)`. The anchor is
    `store.latestTimestamp(captureId)`, the same rule as `NlQueryService`.
  - Execute it with `executor.run`, then call `explainWithEvidence`.
  - The gold query is run **once per case** and reused across conditions and repetitions.
- **A missing, invalid or failing gold query** (parse error, validation failure for the role, `SQLException`):
  the case is skipped in oracle mode with a one-line console note naming the case ID. The run continues, and
  the summary gets `skipped_cases`. The test below makes this never happen for the shipped file.
- **Writing the gold queries.**
  - Use the scenario truth in `ScenarioDatasets` and the intents and fields `QueryPrompt` documents.
  - A VIEWER case's gold query must also pass `QueryValidator` for VIEWER (no `info`/`app.*`, T06d).
  - Keep each `limit` ≤ the validator max.
  - Keep each line valid JSON.
- **CLI.** `main` args: `[repoRoot] [repeats=3] [caseLimit=all] [evidence=end_to_end|oracle]`. An unknown value
  prints a one-line usage message and exits non-zero, with no stack trace.
- **CSV.**
  - The run CSV and the summary CSV get an `evidence_mode` column (summary: `condition,evidence_mode,metric,value`).
  - File names: `<ts>-<model>-<evidence_mode>-<condition>.csv` and `summary-<evidence_mode>.csv`.
  - `annotation_sample.csv` gains `evidence_mode`.

## Acceptance tests (write first)
`GroundedCasesGoldQueryTest` (reads `eval/grounded-answer/cases.jsonl`):
1. Every line has a `gold_query` key; it is null exactly when `answerable` is false.
2. Every non-null `gold_query` parses (`QuerySpec.fromJson`) and passes `QueryValidator` for the case's role.
3. Every non-null `gold_query` compiles and executes against the seeded scenarios (seed 42, temp SQLite DB) and
   returns ≥1 row. No answerable case gets an empty oracle bundle.

`GroundedAnswerServiceTest` (`ScriptedLlmClient`):
4. `explainWithEvidence` makes exactly **one** LLM call (the explanation), not two; the outcome's
   `query().rawLlmOutput()` is "" and its result is the given one.
5. `explainWithEvidence` with a null or empty result gives an empty bundle; C's scripted "insufficient evidence"
   answer is parsed.
6. `explain` is unchanged: the existing tests pass untouched.

Evaluator:
7. `run(..., ORACLE, ...)` with a scripted client: the client sees only explanation calls (count =
   cases × conditions × repeats), and every run row has `evidence_mode=ORACLE`.
8. A case with an invalid `goldQueryJson` is skipped, `skipped_cases == 1`, and no exception is thrown.
9. The summary CSV header is `condition,evidence_mode,metric,value`.

## Done when
- [ ] Tests 1–9 green: `bash tools/mvn.sh test -Dtest='GroundedCasesGoldQueryTest,GroundedAnswerServiceTest'` (plus the evaluator test class)
- [ ] Full root `bash tools/mvn.sh test` is green; `ui-fx` `mvn -q test` is still green after install.
- [ ] No new warnings (root `CLAUDE.md`).
- [ ] Handoff gives the two real-run commands (`end_to_end` and `oracle`) for the user; the real run itself is
      T12's, after T25.

## Context
- `src/core/llm/grounding/GroundedAnswerService.java`, `ExplanationOutcome.java`, `EvidenceBundle.java`
- `src/core/llm/query/QuerySpec.java`, `QueryValidator.java`, `QueryCompiler.java`, `ReadOnlyExecutor.java`,
  `NlQueryService.java` (anchor rule only), `QueryPrompt.java` (intents/fields reference)
- `src/core/eval/GroundedAnswerEvaluator.java`, `AnnotationExport.java`, `ScenarioDatasets.java` (truth maps; grep, don't read whole)
- `eval/grounded-answer/cases.jsonl`, `eval/grounded-answer/README.md`
- `specs/T23-uniform-claim-scoring.md` (Contract only)

## Handoff
**2026-12-17 — DONE.** Tests 1–9 green: `GroundedCasesGoldQueryTest` 3, `GroundedAnswerServiceTest` 14 (+5). Full root 380/380;
ui-fx 204/204 after `install -DskipTests`; no new diagnostics.
- `explain` and `explainWithEvidence` share a private `explainResult`, so `explain` keeps its real query outcome and early
  return. `CaseItem` keeps a 6-arg constructor (goldQueryJson null), so existing tests are untouched. Evaluator tests 7–9
  live in `GroundedAnswerServiceTest`, as with T23. An answerable case with no gold query is also skipped.
- CSV: `evidence_mode` sits after `condition` in the run CSV and last in `annotation_sample.csv`, whose file name is unchanged
  and is overwritten each run. The summary is `summary-<mode>.csv`, with an `ALL,<mode>,skipped_cases,N` row.
- Gold queries: window start/end cases use a short time slice at the known edge (no MIN/MAX(ts) in the language). This makes
  them easier in oracle mode; it is noted in the eval README.
- Real-run commands (user, after T25): `java -cp target/classes core.eval.GroundedAnswerEvaluator . 3 all end_to_end` and `... . 3 all oracle`.
