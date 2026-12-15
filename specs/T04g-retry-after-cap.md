# T04g — Cap `Retry-After` sleeps and bound the total retry time
Status: DONE | Depends: T04e | RQ: 1,2 | Size: S

## Goal
A provider's `Retry-After` header can't stall an Ask or an eval run for minutes. Each wait is capped, and
retrying stops once a total deadline passes.

## Motivation
Raised 2026-12-14 by a whole-codebase code review (finding 10, a nit, confirmed against the code the same day).
`LlmHttp.postJson` sleeps `retryAfterSeconds(response) * 1000` between attempts, with no upper bound, up to
`maxAttempts` (default 5) times. `timeout` applies only to each HTTP request, not to the sleeps. With Groq's
`429 Retry-After: 120`, one Ask blocks for about 8 minutes before failing, and the UI stays busy the whole time.

## Scope
- Modify: `src/core/llm/LlmHttp.java`
- Modify tests: the existing retry tests (grep `Retry-After` under `src/tests/core/llm/`), using `StubHttpServer`
- Out of scope: new config keys or env vars. Use constants. If a configurable cap seems needed, record it as a
  follow-up in the Handoff.

## Contract
- Each sleep = `min(retryAfterSeconds, MAX_RETRY_SLEEP_SECONDS)`, with `MAX_RETRY_SLEEP_SECONDS = 15`.
- Total budget: stop retrying (return or throw the last response as today) when the elapsed time since the
  first attempt plus the next sleep would exceed `timeout` (the configured `timeoutSeconds`). The last non-2xx
  response still becomes `LlmException` with its status code, as today.
- Keep the sleep injectable for tests (for example a package-private `LongConsumer sleeper` or a constructor
  overload) so the tests run instantly. Pick the smallest seam and record it in the Handoff.

## Acceptance tests
1. A stub returns 429 with `Retry-After: 120` twice, then 200 → succeeds, and the recorded sleeps are `[15, 15]`.
2. `Retry-After: 2` → a sleep of 2 (under the cap, unchanged).
3. timeout 20 s; the stub always returns 429 with `Retry-After: 15` → at most 2 attempts, then `LlmException`
   with status 429 (the second sleep would pass the budget).
4. A non-numeric `Retry-After` still uses `DEFAULT_RETRY_AFTER_SECONDS`, capped too.

## Done when
- [x] `bash tools/mvn.sh -q test -Dtest=LlmHttpTest` green
- [x] `bash tools/mvn.sh -q test` green; no test sleeps for real (the suite's wall time doesn't grow)

## Context
- `src/core/llm/LlmHttp.java`, the retry test class under `src/tests/core/llm/` (find it with grep), `StubHttpServer`
- `specs/T04d-groq-rate-limit-retry.md` Contract/Handoff (the original retry design)

## Handoff
- 2026-12-15: `LlmHttp` caps each wait at `MAX_RETRY_SLEEP_SECONDS = 15` and stops retrying when elapsed time + next sleep > `timeoutSeconds` (then the last non-2xx response becomes `LlmException` with its status, as before). `DEFAULT_RETRY_AFTER_SECONDS` is now package-private.
- Seam: package-private overload `LlmHttp(LlmConfig, LongConsumer sleeperMillis, LongSupplier nanoClock)`. The clock is needed because the budget check reads elapsed time, which a fake sleeper alone would not advance. The default sleeper restores the interrupt flag, and the loop then raises `InterruptedException`, mapped to `LlmException` as before.
- Deviation: the 4 acceptance tests live in a new `src/tests/core/llm/LlmHttpTest.java` (they drive `LlmHttp` directly), not in `OpenAiCompatibleLlmClientTest`, whose retry tests are unchanged.
- Root 202/202 green (baseline 192 + 4 here + untracked `ConsoleUITest` from another session), ~20 s wall time, no real sleeps. ui-fx `verify` 169/169, coverage gate met.
- Follow-up (not done): the timeout doubles as the per-request timeout and the retry budget; a separate configurable budget/cap (`NPS_LLM_*`) may be worth a T04h if 60 s turns out to be too short for eval runs.
