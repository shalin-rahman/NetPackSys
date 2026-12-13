# T11 — Grounded answer pipeline (conditions A/B/C)
Status: TODO | Depends: T04, T09, T10 | RQ: 2 | Size: M

## Goal
One service call: question → evidence (via RQ1 pipeline) → explanation under a chosen condition → verified claims.

## Scope
- Create: `src/core/llm/grounding/GroundedAnswerService.java`, `ExplanationOutcome.java`
- Create tests: `src/tests/core/llm/grounding/GroundedAnswerServiceTest.java`
- Out of scope: UI, eval metrics.

## Contract
```java
record ExplanationOutcome(Condition condition, NlQueryOutcome query, EvidenceBundle bundle /* nullable */,
                          String rawLlmOutput, GroundedAnswer answer /* C only */,
                          List<VerifiedClaim> verified /* C only, else empty */,
                          Map<String,Long> timingsMs, int inputTokens, int outputTokens) {}
final class GroundedAnswerService {
  GroundedAnswerService(NlQueryService q, PromptBuilder p, ClaimVerifier v, LlmClient llm);
  ExplanationOutcome explain(String question, Role role, String captureId, Condition c);
}
```
- Query rejected → no explanation LLM call; outcome carries the rejection.
- A/B: raw text kept for claim splitting by annotators (T12). C: parse + verify.
- Timings: query, bundle, llm_explain, verify, total. Token counts summed over both LLM calls.

## Acceptance tests — `GroundedAnswerServiceTest` (ScriptedLlmClient, 2 queued responses: query JSON, then answer)
1. C with a correct answer → all FACT claims SUPPORTED; 2nd recorded request contains `<evidence>`.
2. C with a wrong port → one CONTRADICTED claim surfaced.
3. A → 2nd request contains no evidence rows; `verified` empty.
4. Rejected query → only 1 LLM call recorded; outcome shows the rejection reason.
5. `timingsMs` has all 5 keys; token counts summed.

## Done when
- [ ] `mvn -q test -Dtest=GroundedAnswerServiceTest` green
- [ ] `mvn -q test` green

## Context
Contract sections of T07, T09, T10.

## Handoff
