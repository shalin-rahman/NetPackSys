# T23 — Score conditions A, B and C the same way
Status: DONE | Depends: T11 (and T12's harness code, already in the repo; see Decisions) | RQ: 2 | Size: M

## Goal
Every grounded-answer condition (A_UNGROUNDED, B_RAW_CONTEXT, C_GROUNDED) returns the same structured
`GroundedAnswer`, and every claim is checked against the same evidence. That makes RQ2 ("does verified evidence
improve accuracy and traceability?") a direct, automatic A vs. B vs. C comparison.

## Motivation
User request 2026-12-16. T12's Handoff: "Only condition C produces automatic metrics." A and B return free text,
so `GroundedAnswerEvaluator.automaticMetrics` only has a C row, and RQ2 has nothing to compare against except
manual annotation. Also, `ClaimVerifier.verify` labels any FACT without a citation as
`UNSUPPORTED/MISSING_CITATION`. That is right for C, but it would make A and B look 100% unsupported by
construction, so a citation-free content check is needed as well.

## Decisions (settled by the user 2026-12-16)
1. **A and B are checked against the hidden bundle.** The verifier compares each claim's atoms (IP, port,
   protocol, number) with **all** items of the evidence bundle the question produced, even though A never saw
   it. Traceability counts claims with no citation as 0.
2. **Ordering.** T23–T25 build on T12's *code* (already implemented, see T12 Handoff); they don't wait for T12
   to be DONE. T12's real run and manual annotation happen once, after T25, so they include all conditions.
   T12's Depends therefore gains T25, and T23 doesn't list T12, which would make the two depend on each other.

## Scope
- Modify:
  - `src/core/llm/grounding/PromptBuilder.java` (A/B output format);
  - `src/core/llm/grounding/ClaimVerifier.java` (`verifyContent`);
  - `src/core/llm/grounding/GroundedAnswerService.java` (parse and verify all conditions);
  - `src/core/llm/grounding/ExplanationOutcome.java` (`contentVerified`);
  - `src/core/eval/GroundedAnswerEvaluator.java` (metrics per condition, CSV columns);
  - `src/core/eval/AnnotationExport.java` (claims for A/B);
  - `eval/grounded-answer/README.md` (metric definitions).
- Tests:
  - `src/tests/core/llm/grounding/PromptBuilderTest.java`, `ClaimVerifierTest.java`,
    `GroundedAnswerServiceTest.java` (additions);
  - `src/tests/core/eval/GroundedAnswerMetricsTest.java` (additions if a new metric function is added there).
- Out of scope:
  - oracle evidence (T24);
  - revision / condition D (T25);
  - UI changes (`AskPresenter` stays on C and only reads `verified`);
  - new verifier atom types.

## Contract
```java
package core.llm.grounding;

public final class ClaimVerifier {
    public List<VerifiedClaim> verify(GroundedAnswer answer, EvidenceBundle bundle);        // unchanged (citation-based)
    /** Citation-free: each FACT claim's atoms are checked against every bundle item; INTERPRETATION -> UNCHECKABLE. */
    public List<VerifiedClaim> verifyContent(GroundedAnswer answer, EvidenceBundle bundle);
}

public record ExplanationOutcome(Condition condition, NlQueryOutcome query, EvidenceBundle bundle,
        String rawLlmOutput, GroundedAnswer answer,
        List<VerifiedClaim> verified          /* citation-based; every condition (2026-12-17) */,
        List<VerifiedClaim> contentVerified   /* citation-free; every condition */,
        Map<String, Long> timingsMs, int inputTokens, int outputTokens) {}
```
Rules:
- **Prompts.** `PromptBuilder` A and B add the same "Required output (JSON only)" line as C:
  - A: the instruction says no evidence is provided, so `evidence` must be `[]`;
  - B: rows are shown without IDs, so `evidence` must be `[]`.
  - All three conditions get the same 800-token output budget (A/B were 500; user decision 2026-12-17), so
    JSON answers are not cut off more often for A/B.
  - Neither A nor B gains information it didn't have before. The conditions still differ only in the evidence
    given.
  - The C prompt is byte-for-byte unchanged.
- **`verifyContent` labels.** It reuses the existing atom matchers (IP, port, protocol, number) and evaluators
  with `cited = bundle.items()`.
  - FACT with ≥1 atom: SUPPORTED if every atom matches, CONTRADICTED if any atom contradicts, otherwise
    UNSUPPORTED.
  - FACT with 0 atoms: UNCHECKABLE.
  - Empty bundle: every FACT is UNSUPPORTED (`NO_EVIDENCE`).
  - Citations in the claim are ignored here.
  - Note for the write-up: the existing evaluators label an atom CONTRADICTED when it is absent but the item has
    another value of the same kind (e.g. a different IP). Checked against a whole bundle, a wrong IP or port
    therefore usually counts as CONTRADICTED rather than UNSUPPORTED. Keep that rule (same semantics as C) and
    state it in `eval/grounded-answer/README.md`.
- **`GroundedAnswerService`** parses `GroundedAnswer.fromJson` for **every** condition and calls
  `verifyContent` for every condition.
  - `verify` (citation-based) is called for every condition too (user decision 2026-12-17), so the run CSV's
    citation columns hold real counts; A/B's uncited FACTs are UNSUPPORTED/MISSING_CITATION by construction.
    The summary's citation-based metrics stay C-only.
  - A parse error (`parseError=true`) gives empty claim lists and never throws.
  - The query-rejected path (result null) is unchanged: there is no explain call, and both lists are empty.
- **`GroundedAnswerEvaluator.automaticMetrics`** returns one map per condition (`metricsByCondition` has A, B
  and C), computed from `contentVerified`:
  - `content_supported_pct`, `content_unsupported_pct`, `content_contradiction_rate` (over FACT claims; 0.0
    when there are none; UNCHECKABLE FACTs stay in the denominator, via `GroundedAnswerMetrics.supportedFactPct`);
  - `traceability_rate` = share of FACT claims with ≥1 citation that resolves in the bundle (structurally 0 for
    A/B);
  - `insufficient_recall`, `insufficient_precision` (unchanged definitions, now per condition);
  - `parse_error_rate` = share of non-rejected runs whose answer failed to parse.
  - C additionally keeps the existing citation-based `supported_claim_pct`, `unsupported_claim_pct` and
    `contradiction_rate`, unchanged, so older results stay comparable.
- **Run CSV.** Append `content_supported`, `content_unsupported`, `content_contradicted`, `parse_error` (counts
  per run row). Existing columns keep their order.
- **`AnnotationExport`.** For A and B it now writes the parsed claim texts, the same as C. If the parse failed,
  it falls back to the raw text.

## Acceptance tests (write first)
`ClaimVerifierTest`:
1. `verifyContent`: a FACT naming an IP that is in the bundle and with no citation is SUPPORTED.
2. `verifyContent`: a FACT naming port 8080 when the bundle's items only have port fields with other values is
   CONTRADICTED (`PORT_MISMATCH`), the same rule as `verify`.
3. `verifyContent`: a FACT with an atom absent from the bundle is UNSUPPORTED; INTERPRETATION is UNCHECKABLE;
   with an empty bundle a FACT is UNSUPPORTED with `NO_EVIDENCE`.
4. `verify` is unchanged: the existing tests still pass untouched.

`PromptBuilderTest`:
5. The A and B system prompts contain the "JSON only" output contract and the "evidence":[] rule.
6. The C prompt equals its pre-T23 text (string compare against a constant in the test).

`GroundedAnswerServiceTest` (`ScriptedLlmClient`):
7. For each of A, B and C with valid JSON output: `answer` is non-null and `contentVerified.size()` equals the
   claim count; `verified` has one label per claim for every condition (amended 2026-12-17).
8. A with non-JSON output: `answer.parseError()`, empty lists, no exception.

Evaluator (in `GroundedAnswerServiceTest`, or a new `GroundedAnswerEvaluatorTest` if needed; count it against
Scope):
9. `run(...)` with scripted outputs gives `metricsByCondition` keys {A, B, C}, each with
   `content_supported_pct`, `traceability_rate` and `parse_error_rate`. A's traceability is 0.0.
10. The run CSV header ends with the 4 new columns, and one row per run.

## Done when
- [x] Tests 1–10 green: `bash tools/mvn.sh test -Dtest='ClaimVerifierTest,PromptBuilderTest,GroundedAnswerServiceTest,GroundedAnswerMetricsTest'`
- [x] Full root `bash tools/mvn.sh test` is green. After `install -DskipTests`, `ui-fx` `mvn -q test` is green
      (the Ask panel still uses C and `verified`).
- [x] No new warnings (root `CLAUDE.md`).
- [x] `eval/grounded-answer/README.md` defines the new metrics and says A/B are scored against the hidden bundle.

## Context
- `src/core/llm/grounding/PromptBuilder.java`, `ClaimVerifier.java`, `GroundedAnswerService.java`,
  `ExplanationOutcome.java`, `GroundedAnswer.java`, `EvidenceBundle.java`, `Condition.java`
- `src/core/eval/GroundedAnswerEvaluator.java`, `GroundedAnswerMetrics.java`, `AnnotationExport.java`
- `src/tests/core/llm/ScriptedLlmClient.java`, the test classes listed in Scope
- `specs/T12-grounded-answer-eval-harness.md` (Handoff only: the "Only condition C" note)

## Limitations (as delivered)
The full list is in `eval/grounded-answer/README.md` → *Current scope and limitations*. The ones this task owns:
- `verifyContent` matches atoms one at a time across the whole bundle, with no check that they share a row. It is
  looser than C's citation check.
- Only four atom types (IP, port, protocol, count); anything else is UNCHECKABLE.
- A FACT/INTERPRETATION label the model gets wrong lets a fact skip the check.
- One malformed claim makes the whole answer a parse error.
- A/B citation metrics are structural: traceability 0, uncited FACTs MISSING_CITATION.
- No real run since T23; the CSVs in `results/` are pre-T23 and C-only in `summary.csv`.

## Handoff
**2026-12-17 — DONE.** Tests 1–10 green (`ClaimVerifierTest` 16, `PromptBuilderTest` 6, `GroundedAnswerServiceTest` 9,
`GroundedAnswerMetricsTest` 5 = 36). Full root 372/372; ui-fx 204/204 after `install -DskipTests`. No new warnings.
- `ClaimVerifier.verifyContent` shares a new private `checkAtoms` with `verify` (verify's behaviour unchanged).
- Evaluator tests 9–10 live in `GroundedAnswerServiceTest` (no new test class).
- User decisions (same day, now in Rules): A/B `maxTokens` 500 → 800 (= C); `verify` runs for every condition, so
  the run CSV's citation columns are real counts (A/B uncited FACTs = MISSING_CITATION; summary citation metrics
  stay C-only); `content_supported_pct` is over all FACT claims via new `GroundedAnswerMetrics.supportedFactPct`
  (C's old `supported_claim_pct` still excludes UNCHECKABLE). Test 7 amended accordingly.
- Docs: added scope/limitations to the eval README, root README, specs/README; added T23 notes to T11, T12 and T18. `docs/` not touched.
- Follow-up: T24 next (Depends T23). T12's real run still waits for T25.
