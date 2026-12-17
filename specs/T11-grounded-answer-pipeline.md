# T11 — Grounded answer pipeline (conditions A/B/C)
Status: DONE | Depends: T04, T09, T10 | RQ: 2 | Size: M
> **Superseded in part by T23 (2026-12-17):** A/B no longer return free text. `answer` is parsed and `verified` is
> filled for every condition, and `ExplanationOutcome` gained `contentVerified`. The "C only" comments below
> describe T11 as built.

## Goal
One service call: question → evidence (via the query-accuracy pipeline) → explanation under a chosen condition → verified claims.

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
- [x] `mvn -q test -Dtest=GroundedAnswerServiceTest` green
- [x] `mvn -q test` green

## Context
Contract sections of T07, T09, T10.

## Handoff
- 2026-12-13: Implemented `core.llm.grounding.{ExplanationOutcome,GroundedAnswerService}` in
  `src/core/llm/grounding/`, plus `GroundedAnswerServiceTest` in `src/tests/core/llm/grounding/`.
- `EvidenceBundle.from(question, captureId, q, r)` is called with `q = null` for the `CompiledQuery
  provenance` argument: `NlQueryOutcome` (T07's contract) does not expose the `CompiledQuery` it compiled
  internally, and this task's constructor (`NlQueryService, PromptBuilder, ClaimVerifier, LlmClient`) has
  no `QueryCompiler` of its own to recompile one. `EvidenceBundle` only stores `provenance`, never
  dereferences it, so `null` is safe; not specified by the Contract, recorded here in case T12/T13 want
  real provenance on the bundle later (would need a T07b exposing `CompiledQuery` on `NlQueryOutcome`).
- Timings map keys are the literal names in the spec's prose (`query`, `bundle`, `llm_explain`, `verify`,
  `total`), not spelled out as an enum/contract — always filled (0 when a step is skipped on rejection),
  same "no missing-key case" approach T07 used for its own 4-key timings map.
- Rejection path (`outcome.query().result() == null`): `bundle`, `rawLlmOutput`, `answer` are `null`/`""`,
  `verified` is `List.of()`, and **no second LLM call happens** — confirmed by test 4
  (`rejectedQueryMakesOnlyOneLlmCall`) asserting `llm.requests().size() == 1`.
- Token counts (`inputTokens`/`outputTokens`) are `NlQueryOutcome`'s own counts plus the explain call's
  counts; on rejection they are just the query call's counts (no explain call to add).
- A/B conditions: `answer = null`, `verified = List.of()` even though the query succeeded and a second LLM
  call did happen — "C only" per the Contract's inline comments. Only `C_GROUNDED` runs
  `GroundedAnswer.fromJson` + `ClaimVerifier.verify`.
- `LlmException` from the explain call (`llm.complete(request)`) is caught the same way T07 handles it for
  the query call: `rawLlmOutput` stays `""`, which (for condition C) flows into `GroundedAnswer.fromJson("")`
  → empty claims, `parseError = true`. Not exercised by an acceptance test (no test makes the second
  `ScriptedLlmClient` response throw), mirroring T07's same unexercised branch.
- Acceptance tests use `LIST_PACKETS` (not `LIST_HOSTS`/aggregates) so the evidence rows carry a `dst_port`
  column directly — needed so `ClaimVerifier`'s port heuristic (`key.toLowerCase().contains("port")`, per
  T10's Handoff) can catch the wrong-port case in test 2.
- One test assertion needed a fix after the first run: `conditionAHasNoEvidenceRowsAndEmptyVerified`
  initially asserted the explain request's text excludes `"22"`, but the question text itself
  (`"...port 22?"`) is passed through verbatim in condition A's prompt (per T09's `buildA`), so that
  assertion was always going to fail regardless of evidence leakage. Replaced with a check that
  `"dst_port"` (a field name, never part of the question) is absent — still proves no row data reached
  the prompt, without depending on the question's own wording. Not a deviation from the Contract itself,
  just a test-authoring mistake caught before this was called done.
- Tests: `GroundedAnswerServiceTest` 5/5 (spec's 5 cases 1:1) after that one fix; no other fix cycle needed.
- Root `mvn test`: 151/151 (baseline 146 after T10, +5 new here), 0 failures, no regressions.
- Deviations from Contract: none to the listed record/class shapes or constructor/method signatures.
- Open for T12/T13: `GroundedAnswerEvaluator` (T12) and the UI "Ask" panel (T13) are the first real callers of
  `GroundedAnswerService.explain()` end-to-end against a real `LlmClient` (this task's tests all use
  `ScriptedLlmClient`). T12 should decide how it wants to batch conditions A/B/C per scenario question
  (one `explain()` call per condition, same question/captureId) and how it persists `ExplanationOutcome`
  to CSV per RQ5's "every metric has its formula in the header comment" rule. Also carrying forward T10's
  watch-item: if real Groq output for condition C cites ports via non-`*port*`-named columns, `ClaimVerifier`
  will under-detect contradictions — worth checking once T12 runs a real-provider pass.
