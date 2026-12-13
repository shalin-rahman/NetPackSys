# T04f — Remove legacy GroqLlmClient and HttpLlmClient
Status: DONE | Depends: T04d,T04e | RQ: 1,2 | Size: S

## Goal
Delete the two LLM clients that T04e made redundant, so `LlmClientFactory` is the only way the code builds a
real `LlmClient` and there is one OpenAI-compatible implementation to maintain.

## Scope
- Delete: `src/core/llm/GroqLlmClient.java`, `src/core/llm/HttpLlmClient.java`,
  `src/tests/core/llm/GroqLlmClientTest.java`, `src/tests/core/llm/HttpLlmClientTest.java`.
- Modify: `specs/README.md` package layout line for `src/core/llm/` (drop `HttpLlmClient`). The eval READMEs
  were already switched to `LlmConfig` on 2026-12-13 (docs update after T04e), so no README edits remain.
- Out of scope: closed specs (T04, T04b–T04e, T08, T08b, T12) that mention the old classes — they are history,
  leave them as written. Any behavior change in `OpenAiCompatibleLlmClient`.

## Contract
- No class under `src/` refers to `GroqLlmClient` or `HttpLlmClient` after the change
  (`grep -rn "GroqLlmClient\|HttpLlmClient" src` is empty).
- Behavior that only the deleted tests covered must already be covered elsewhere; check before deleting:

  | Deleted `GroqLlmClientTest` case | Now covered by |
  |---|---|
  | successful response / request shape | `OpenAiCompatibleLlmClientTest.sendsChatCompletionsShapeWithBearerAndParsesResponse` |
  | 500 → `LlmException(500)`, not retried | `OpenAiCompatibleLlmClientTest.serverErrorNotRetried` |
  | missing key doesn't leak it | `LlmConfigTest.missingKeyThrowsNamingEnvVarOnly`, `toStringHidesKey` |
  | `reasoning_effort=low` for gpt-oss, omitted otherwise | `LlmConfigTest.gptOssOnGroqDefaultsToLowEffortAndNoneDisables` + `OpenAiCompatibleLlmClientTest.reasoningEffortSentWhenConfigured` |
  | 429 retried; gives up after 5 attempts | `OpenAiCompatibleLlmClientTest.retries429ThenSucceeds`, `givesUpAfterMaxAttempts` |

  `HttpLlmClient`'s own wire format (`{"model","system","user",...}` → `{"text",...}`) was never served by a
  real provider; it is dropped, not migrated.
- If a gap shows up while checking the table, add the missing case to the new test class first, then delete.

## Acceptance tests
No new tests. The full suite must stay green with exactly the 12 deleted cases removed.

## Done when
- [x] T04d is `DONE` and its `GroqLlmClient` edits are committed (otherwise this deletes uncommitted work)
- [x] `grep -rn "GroqLlmClient\|HttpLlmClient" src eval` returns nothing
- [x] `bash tools/mvn.sh test` green: 171 tests (183 after T04e − 8 GroqLlmClientTest − 4 HttpLlmClientTest), 0 failures

## Context
`specs/T04e-configurable-llm-provider.md` (Contract + Handoff), `src/tests/core/llm/GroqLlmClientTest.java`,
`src/tests/core/llm/OpenAiCompatibleLlmClientTest.java`, `src/tests/core/llm/LlmConfigTest.java`,
`specs/README.md` (package layout).

## Handoff
- 2026-12-13: Checked the Contract coverage table first: all 8 replacement tests exist in `OpenAiCompatibleLlmClientTest` / `LlmConfigTest`, so no gap tests were needed. T04d was DONE and its `GroqLlmClient` edits were committed (clean tree at HEAD 0298119).
- Deleted (`git rm`): `GroqLlmClient`, `HttpLlmClient` and their two test classes (8 + 4 cases). Updated the
  `src/core/llm/` line in `specs/README.md` package layout. Closed specs left as written (per Scope).
- `grep -rn "GroqLlmClient\|HttpLlmClient" src eval` → empty. `mvn clean test` → 171/171, 0 failures.
- Not committed yet: waits on the user's go-ahead.
