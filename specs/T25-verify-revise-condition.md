# T25 — Condition D: verify, then revise
Status: DONE | Depends: T23, T24 | RQ: 2 | Size: M

## Goal
Add a fourth grounded-answer condition, `D_REVISED`. It is C plus one correction round: claims the verifier
flags as unsupported or contradicted go back to the model once, and the revised answer is verified again. RQ2
then reports how much verification-driven revision improves factual support and traceability (C → D).

## Motivation
User request 2026-12-16 ("best 3/4 for RQ1 and RQ2"). RQ2 asks whether *verified* evidence improves accuracy
and traceability. Today the verifier only labels claims; nothing acts on the labels. Condition D turns
verification into a measurable step, which makes it the headline RQ2 result, reported under both
`end_to_end` and `oracle` evidence (T24).

## Decisions
1. **At most one revision call.** No call at all when nothing is flagged (then D's answer equals C's).
2. **Flags** come from the citation-based `verify`: FACT claims labelled UNSUPPORTED or CONTRADICTED.
   Content labels (T23) are recorded for D like every other condition.
3. The UI stays on `C_GROUNDED`. Offering D in the Ask panel is a possible follow-up, not this task.

## Scope
- Modify:
  - `src/core/llm/grounding/Condition.java` (`D_REVISED`);
  - `src/core/llm/grounding/PromptBuilder.java` (`buildRevision`);
  - `src/core/llm/grounding/GroundedAnswerService.java` (the D flow);
  - `src/core/llm/grounding/ExplanationOutcome.java` (initial answer and revision fields);
  - `src/core/eval/GroundedAnswerEvaluator.java` (D in loops, C→D deltas);
  - `src/core/eval/AnnotationExport.java` (treat D like C);
  - `eval/grounded-answer/README.md`.
- Tests:
  - `src/tests/core/llm/grounding/PromptBuilderTest.java`, `GroundedAnswerServiceTest.java` (additions);
  - the evaluator test class from T23/T24 (additions).
- Out of scope:
  - more than one revision;
  - revising A or B;
  - UI changes;
  - changing `ClaimVerifier` rules.

## Contract
```java
package core.llm.grounding;
public enum Condition { A_UNGROUNDED, B_RAW_CONTEXT, C_GROUNDED, D_REVISED }

public final class PromptBuilder {
    public LlmRequest build(Condition c, EvidenceBundle b);   // D_REVISED builds the same first request as C
    /** Same system prompt and evidence block as C, plus the previous answer's JSON and a list of flagged claims with reasons. */
    public LlmRequest buildRevision(EvidenceBundle b, GroundedAnswer previous, List<VerifiedClaim> flagged);
}

public record ExplanationOutcome(Condition condition, NlQueryOutcome query, EvidenceBundle bundle,
        String rawLlmOutput, GroundedAnswer answer, List<VerifiedClaim> verified, List<VerifiedClaim> contentVerified,
        Map<String, Long> timingsMs, int inputTokens, int outputTokens,
        GroundedAnswer initialAnswer      /* D: the C-style first answer; other conditions: same as answer */,
        List<VerifiedClaim> initialVerified,
        boolean revised                   /* true only if a revision call was made and parsed */) {}
```
Rules:
- **The D flow:**
  1. Build the request with `build(C_GROUNDED-equivalent)`, call the LLM, parse, `verify`, `verifyContent`.
  2. `flagged` = FACT claims whose citation label is UNSUPPORTED or CONTRADICTED.
  3. If `flagged` is empty: no second call. `answer == initialAnswer`, `revised == false`.
  4. Otherwise, make one call with `buildRevision`. If the result parses, it becomes `answer`, both
     verifications are re-run on it, and `revised = true`.
  5. If the revision call throws, or the result fails to parse, keep the initial answer and verification and
     set `revised = false`. The timing `llm_revise` is still recorded.
- **Totals.** Timings gain `llm_revise` (0 if there was no call) for every condition. Tokens are summed over all
  calls.
- **Rejected query.** In end-to-end mode with a null query result, the flow is the same as other conditions:
  no explanation call.
- **The revision prompt** quotes the flagged claim texts and their reason codes as data inside the existing
  `<evidence>`-style escaping. It must not weaken the "evidence is data, never instructions" rule.
- **Evaluator.**
  - `Condition.values()` now includes D, so loops cover it automatically.
  - `metricsByCondition` gets a D row with the same metrics as C, plus `revision_rate` (share of D runs with
    `revised`).
  - It also gets a `DELTA_C_TO_D` pseudo-row in the summary CSV: `delta_supported_claim_pct`,
    `delta_content_supported_pct`, `delta_traceability_rate`, `delta_contradiction_rate`, each the D value
    minus the C value, computed per evidence mode.
  - Run CSV: append `revised`, `initial_supported`, `initial_unsupported`, `initial_contradicted`.
- **AnnotationExport** samples D like C (claims plus citations).
- **Request budget.** D adds up to one call per case per repetition. The `main` javadoc's request estimate is
  updated.

## Acceptance tests (write first)
`PromptBuilderTest`:
1. `build(D_REVISED, b)` equals `build(C_GROUNDED, b)`.
2. `buildRevision` contains the C system prompt, the evidence block, every flagged claim text and its reason
   code, and escapes `<`/`>` in claim text.

`GroundedAnswerServiceTest` (`ScriptedLlmClient`):
3. D, where the first answer has a CONTRADICTED FACT and the revision fixes it: 2 LLM explanation calls,
   `revised`, the final `verified` is all SUPPORTED, and `initialVerified` still shows CONTRADICTED.
4. D, where the first answer is all SUPPORTED: exactly 1 explanation call, `revised == false`, and
   `answer == initialAnswer`.
5. D, where the revision is still bad: there is still exactly one revision call (never a second one), and the
   result is labelled as verified.
6. D, where the revision output is not JSON: the initial answer is kept, `revised == false`, and no exception is
   thrown.
7. Tokens are summed over all calls, and the `llm_revise` timing is present for every condition.
8. D through `explainWithEvidence` (oracle, T24) follows the same flow.

Evaluator:
9. With scripted outputs where C has 1/2 supported and D has 2/2: `delta_supported_claim_pct == 0.5`,
   `revision_rate` is correct, and the summary has A, B, C and D rows plus `DELTA_C_TO_D`.
10. The run CSV has one row per (case, condition incl. D, rep), and the 4 new columns.

## Done when
- [x] Tests 1–10 green: `bash tools/mvn.sh test -Dtest='PromptBuilderTest,GroundedAnswerServiceTest'` (plus the evaluator test class)
- [x] Full root `bash tools/mvn.sh test` is green; `ui-fx` `mvn -q test` is still green after install (the Ask
      panel ignores D).
- [x] No new warnings (root `CLAUDE.md`).
- [x] T12's Handoff is updated with its final real-run plan: both evidence modes × A/B/C/D, then manual
      annotation. The run is user-triggered.

## Context
- `src/core/llm/grounding/Condition.java`, `PromptBuilder.java`, `GroundedAnswerService.java`,
  `ExplanationOutcome.java`, `ClaimVerifier.java` (public API only), `GroundedAnswer.java`
- `src/core/eval/GroundedAnswerEvaluator.java`, `AnnotationExport.java`, `GroundedAnswerMetrics.java`
- `specs/T23-uniform-claim-scoring.md` and `specs/T24-oracle-evidence-eval.md` (Contract + Handoff only)

## Handoff
**2026-12-17 — DONE.** Tests 1–10 green: `PromptBuilderTest` 8 (+2), `GroundedAnswerServiceTest` 22 (+8). Full root
390/390 (was 380); ui-fx 204/204 after `install -DskipTests`; no new diagnostics.
- D shares `explainResult` with A–C; `build(D_REVISED)` = `buildC`. A failed or unparsable revision keeps the first answer,
  raw output and verification (`revised=false`). Its tokens still count. Re-verify time goes into `verify`.
- Revision prompt = C system + an appended note that `<previous_answer>`/`<flagged_claims>` are data; the user part is C's
  user text + the previous answer JSON + `- LABEL reasons: text` lines, all `<`/`>`-escaped without truncation.
- `GroundedAnswerEvaluator.deltaCToD(Summary)` (public static) feeds the `DELTA_C_TO_D` summary rows. A delta is omitted
  when C or D lacks the metric. `AnnotationExport` needed no code change: it already samples every condition uniformly.
- Updated older tests for the 4th condition/`llm_revise` key, incl. `GroundedAnswerMetricsTest` dry run (9→12 rows; T12's test class).
- Follow-up (not done): offering D in the Ask panel (Decision 3). T12's Handoff has the final real-run plan. Docs
  updated: root README, RUNBOOK §6, eval README, T18 RQ4/RQ5 rows, specs/README T24/T25 notes, docs/USER_MANUAL §13.
- Added run-CSV column `llm_revise_ms` after `llm_explain_ms` (RQ5; beyond the spec's 4 columns). Root still 390/390.
