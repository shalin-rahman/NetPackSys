# T04c — GroqLlmClient reasoning_effort for reasoning models
Status: DONE | Depends: T04b | RQ: 1,2 | Size: S

## Goal
Let `GroqLlmClient` use Groq's reasoning models (`openai/gpt-oss-120b`/`-20b`) without the pipeline's
small `max_tokens` budgets (500/512/800) being entirely consumed by hidden reasoning tokens.

## Scope
- Modify: `src/core/llm/GroqLlmClient.java`
- Modify tests: `src/tests/core/llm/GroqLlmClientTest.java`
- Out of scope: `HttpLlmClient` (unimplemented wire format, not in real-run use), any prompt/token-budget
  change in `NlQueryService`/`PromptBuilder`.

## Contract
`GroqLlmClient` sends `"reasoning_effort":"low"` in the request body, but only when `model` is a known
Groq reasoning model — `model.startsWith("openai/gpt-oss")` — so non-reasoning models (`qwen/qwen3.8-27b`,
`allam-2-7b`) get the same request shape as before (no behavior change for the model T12's last run used).

## Acceptance tests — `GroqLlmClientTest`
1. `reasoningEffortSentForGptOssModel`: client built with model `"openai/gpt-oss-120b"`, request body
   captured, contains `"reasoning_effort":"low"`.
2. `reasoningEffortOmittedForNonReasoningModel`: client built with model `"test-model"` (existing
   `requestBodyHasOpenAiChatCompletionsShape` case), request body does NOT contain `"reasoning_effort"`.

## Done when
- [x] `mvn -q test -Dtest=GroqLlmClientTest` green; `mvn -q test` green, no regressions vs. T12 baseline (156)
- [x] T12's real run redone with `NPS_LLM_MODEL=openai/gpt-oss-120b` (user-triggered)

## Context
`src/core/llm/GroqLlmClient.java`, `src/tests/core/llm/GroqLlmClientTest.java`, `specs/T04b-groq-llm-client.md`
Contract section (if T04b's file uses a different name, the committed `GroqLlmClient.java` itself is authoritative).

## Handoff
- 2026-12-13: Added `GroqLlmClient.complete()` sending `"reasoning_effort":"low"` when
  `model.startsWith("openai/gpt-oss")`, gated on model name since `qwen/qwen3.8-27b`/`allam-2-7b` don't
  accept or need it. Two new `GroqLlmClientTest` cases (reasoning_effort present for `openai/gpt-oss-120b`,
  absent for a plain model id). Root `mvn test`: 158/158 (156 baseline after T12 +2 new), 0 failures.
- Re-ran T12's real pass with `NPS_LLM_MODEL=openai/gpt-oss-120b` (same ad hoc exec-maven-plugin
  invocation). The fix worked as intended: non-rejected rows now show ~220-290 output tokens (real answer
  content, not reasoning overflow) instead of 0. But the overall rejection rate barely moved — 151/156
  `C_GROUNDED`, 149/156 `A_UNGROUNDED`/`B_RAW_CONTEXT` still rejected (vs. qwen's 154/151/150). Rejected
  rows average ~3 output tokens, i.e. the model returns almost nothing checkable, not a token-starved
  partial JSON — so this isn't the token-budget issue this task targeted; it's the same
  `QueryValidator`-rejects-the-JSON finding T08/T12 already recorded for `qwen/qwen3.8-27b`, now confirmed
  to reproduce on a second, larger model too. See T12's Handoff (same date) for the updated run artifacts
  and what this implies for the grounded-answer numbers.
- Open follow-up (not investigated here, out of this task's Scope): since two different models both fail
  `QueryValidator` on most cases, the likely cause is upstream of model choice — e.g. the `QueryPrompt`
  system prompt or `QueryValidator`'s strictness — worth a dedicated look before trying a third model.
