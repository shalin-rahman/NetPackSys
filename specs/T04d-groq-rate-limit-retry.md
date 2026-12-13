# T04d — GroqLlmClient 429 retry/backoff
Status: DONE | Depends: T04c | RQ: 1,2 | Size: S

## Goal
Make `GroqLlmClient` survive Groq's free-tier 30 requests/minute org-wide rate limit (confirmed via direct
API probing against both `openai/gpt-oss-120b` and `qwen/qwen3.8-27b`) by retrying on HTTP 429 instead of
throwing immediately, so eval-harness runs of more than 30 calls/minute don't silently fail almost every
call past the first 30.

## Scope
- Modify: `src/core/llm/GroqLlmClient.java`
- Modify tests: `src/tests/core/llm/GroqLlmClientTest.java`
- Out of scope: `HttpLlmClient`, throttling/pacing inside the evaluators themselves (retry in the client
  is the simpler single fix), changing `NlQueryService`'s silent-swallow of `LlmException` (that behavior
  is correct for a genuinely down/erroring endpoint; it just needs 429 not to reach it as an error anymore).

## Contract
On HTTP 429, `GroqLlmClient.complete()` reads the response's `Retry-After` header (seconds; default 2 if
absent or unparsable), sleeps that long, and retries, up to 5 attempts total. If still 429 after 5
attempts, throws `LlmException` with status 429 as before (no infinite retry). Any other non-2xx status
still throws immediately on the first attempt, unchanged.

## Acceptance tests — `GroqLlmClientTest`
1. `retriesOn429ThenSucceeds`: server returns 429 (with `Retry-After: 0`) once, then 200 — `complete()`
   returns the successful response (no exception).
2. `givesUpAfter5Attempts429`: server always returns 429 (`Retry-After: 0`) — `complete()` throws
   `LlmException` with `statusCode() == 429` after exactly 5 attempts (assert request count via a counter).
3. Existing `serverErrorThrowsLlmExceptionWithStatus` (500) still passes unchanged — confirms non-429
   errors are not retried.

## Done when
- [x] `mvn -q test -Dtest=GroqLlmClientTest` green; `mvn -q test` green, no regressions vs. T04c baseline (158)
- [ ] T12's real run redone once more with the retry fix in place (user-triggered) — moved to T12, see Handoff

## Context
`src/core/llm/GroqLlmClient.java`, `src/tests/core/llm/GroqLlmClientTest.java`, `specs/T04c-groq-reasoning-effort.md`,
`specs/T12-grounded-answer-eval-harness.md` (the wrong "model query-generation reliability" hypothesis
this corrects), `specs/T08-rq1-eval-harness.md` (same wrong hypothesis, same correction needed there).

## Handoff
- 2026-12-13 (close-out session): implementation was already in the tree — `GroqLlmClient` retries 429 up to
  `MAX_ATTEMPTS=5`, sleeping `Retry-After` seconds (default 2 if absent/unparsable); other non-2xx still throw
  on the first attempt. `GroqLlmClientTest` has `retriesOn429ThenSucceeds` and `givesUpAfter5Attempts429`;
  the existing 500 test is unchanged. The same retry policy is generalized in T04e's `LlmHttp` (429/503/529,
  `maxAttempts` from config), which is what the factory-built clients use.
- Root `mvn test`: 183/183 green (baseline grew past 158 through T04e's tests), 0 failures.
- The 2nd "Done when" box had been ticked, but `eval/grounded-answer/results/` holds no run newer than the
  `20261213-165059-openai_gpt-oss-120b` one (taken *before* this fix), so it was unticked. It is not
  T04d's code deliverable: the re-run is tracked in T12 (blocked on `ANTHROPIC_API_KEY`, or re-run on Groq).
  Status set DONE on the code/test criterion; this unblocks T04f.
- Hypothesis correction for T08/T12 (unverified until that re-run): the ~95–97% "rejection" rate on two
  different Groq models, with rejected rows averaging ~3 output tokens, fits 429s past the free tier's
  30 req/min being thrown as `LlmException` and swallowed by `NlQueryService` as a rejected query — not
  model query-generation reliability or `QueryValidator` strictness. The next real run will confirm or refute it.
