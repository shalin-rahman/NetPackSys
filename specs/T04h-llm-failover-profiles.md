# T04h — Multiple LLM keys/models with automatic failover
Status: TODO | Depends: T04g | RQ: 1,2 | Size: S

## Goal
Let `llm.properties` list several provider/model/key profiles. When the active one is rate-limited or out of
quota, the next call switches to the next profile on its own, so a long eval run (T08/T12) is not limited to one key's daily quota.

## Scope
- Create: `src/core/llm/FailoverLlmClient.java`
- Modify: `src/core/llm/LlmConfig.java` (parse fallback profiles), `src/core/llm/LlmClientFactory.java`,
  `llm.properties.example` (document the new keys)
- Create tests: `src/tests/core/llm/FailoverLlmClientTest.java`; extend `src/tests/core/llm/LlmConfigTest.java`
- Out of scope: UI for editing profiles (T13e/T13i dialog — a later task if wanted); per-row "which model answered"
  column in eval CSVs (T08/T12 evaluators; `LlmResponse.model()` already carries it, so it is a small follow-up).

## Contract
- The primary profile stays exactly as today (`provider`/`model`/`api_key_env`/`url`/`reasoning_effort` + `NPS_LLM_*`
  env overrides). Fallbacks are numbered file entries, tried in order:
  ```properties
  fallback.1.provider=GROQ
  fallback.1.model=llama-3.3-70b-versatile
  fallback.1.api_key_env=GROQ_API_KEY_2
  fallback.2.provider=GEMINI
  fallback.2.model=gemini-2.5-flash
  fallback.2.api_key_env=GEMINI_API_KEY
  ```
  Each fallback may also set `url`, `reasoning_effort`, `timeout_seconds`, `max_attempts`; anything missing falls back to
  that provider's defaults (not the primary's values). Keys still only come from env vars named by `api_key_env`; no key
  in the file. `NPS_LLM_*` env vars override only the primary profile.
- A fallback whose key env var is unset or blank is skipped at load time (the user may not have every key); a malformed
  fallback (unknown provider, missing model) is a config error, with the same `IllegalStateException` style as today.
- `LlmConfig` gains `List<LlmConfig> fallbacks()` (empty when none), or an equivalent `LlmConfig.loadProfiles()`; existing
  `LlmConfig.load()`/`resolve()` callers and their tests keep working unchanged.
- `LlmClientFactory.create(config)` returns the plain client when there are no fallbacks, else a `FailoverLlmClient`
  over primary + fallbacks.
- `FailoverLlmClient.complete(req)`: try the current profile; on `LlmException` with status 429, 503, 529, or 401/403
  (bad/revoked key), move to the next profile and retry the same request; other failures (400, parse errors) are rethrown
  without switching. Once switched, later calls start at the new profile ("sticky"), so an exhausted daily quota is not
  re-tried on every call. When every profile has failed for one request, throw the last `LlmException`.
- `toString()` never includes keys (same as `LlmConfig.toString()`).

## Acceptance tests
`FailoverLlmClientTest` (scripted fake `LlmClient`s, no network):
1. Primary succeeds → fallback never called; response's `model()` is the primary's.
2. Primary throws 429 → fallback answers; next call goes straight to the fallback (sticky).
3. Primary throws 400 → rethrown, fallback not called.
4. All profiles throw 429 → last `LlmException` (status 429) is thrown.

`LlmConfigTest` additions:
5. `fallback.1.*`/`fallback.2.*` parsed in order with their own provider defaults; env `NPS_LLM_MODEL` changes only the primary.
6. A fallback whose key env var is unset is skipped; one with an unknown provider throws `IllegalStateException`.

## Done when
- [ ] `bash tools/mvn.sh test -Dtest='FailoverLlmClientTest,LlmConfigTest'` green; `bash tools/mvn.sh test` green, no new warnings
- [ ] `llm.properties.example` documents fallbacks; the user has added their extra keys/profiles to the local `llm.properties`
- [ ] T12 Handoff told that its re-run can use failover (then T12 un-BLOCKs)

## Context
`src/core/llm/{LlmConfig,LlmClientFactory,LlmClient,LlmException,LlmResponse}.java`, `src/tests/core/llm/LlmConfigTest.java`,
`src/tests/core/llm/ScriptedLlmClient.java`, `llm.properties.example`, T04g Handoff.

## Handoff
(filled at close)
