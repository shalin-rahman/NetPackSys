# T04 — `LlmClient` abstraction + scripted fake
Status: DONE | Depends: T00 | RQ: 1,2 | Size: S

## Goal
A provider-neutral LLM interface, a deterministic fake for tests, and one real HTTP client.

## Scope
- Create: `src/core/llm/LlmClient.java`, `LlmRequest.java`, `LlmResponse.java`, `LlmException.java`, `HttpLlmClient.java`
- Create tests: `src/tests/core/llm/ScriptedLlmClient.java` (test helper), `src/tests/core/llm/HttpLlmClientTest.java`
- Out of scope: prompts (T07, T09).

## Contract
```java
public record LlmRequest(String system, String user, double temperature, int maxTokens) {}
public record LlmResponse(String text, int inputTokens, int outputTokens, long latencyMs, String model) {}
public interface LlmClient { LlmResponse complete(LlmRequest req) throws LlmException; }
```
- `HttpLlmClient`: `java.net.http`, endpoint/model/API key from env vars (`NPS_LLM_URL`, `NPS_LLM_MODEL`,
  `NPS_LLM_API_KEY`); timeout 60 s; never logs the key; non-2xx → `LlmException` with status code.
- `ScriptedLlmClient`: returns queued responses in order, records every request; empty queue → throws.
- Token counts + latency are always filled (RQ5 reuses them).

## Acceptance tests — `HttpLlmClientTest` (JDK `com.sun.net.httpserver.HttpServer` on localhost, no internet)
1. 200 response → `text`, token counts, `latencyMs > 0` populated.
2. 500 response → `LlmException` with status 500.
3. Missing API key env → constructor throws `IllegalStateException` with a message that does not contain any key value.
4. Request body contains system, user, temperature, max tokens.

## Done when
- [x] `mvn -q test -Dtest=HttpLlmClientTest` green
- [x] `mvn -q test` green

## Context
This spec only. Provider wire format: decide in-session and note it in Handoff.

## Handoff
- 2026-12-13: Implemented `core.llm.{LlmRequest,LlmResponse,LlmClient,LlmException,HttpLlmClient}` in
  `src/core/llm/`, plus the test helper `core.llm.ScriptedLlmClient` and `HttpLlmClientTest` in
  `src/tests/core/llm/`.
- Wire format (this project's own — no real provider is wired up, per spec's note to decide in-session):
  request JSON is `{"model","system","user","temperature","max_tokens"}`; expected response JSON is
  `{"text","input_tokens","output_tokens"}`. `model` on the returned `LlmResponse` comes from the client's
  own config, not the response body.
- `LlmException` carries an `int statusCode()` (`-1` when there's no HTTP status, e.g. an `IOException` or
  interrupt) so callers/tests can assert on it directly, per acceptance test 2.
- Deviation from the literal Contract: `HttpLlmClient` has two constructors — a 3-arg `(url, model, apiKey)`
  that does the real validation and work, and a no-arg one that reads `NPS_LLM_URL`/`NPS_LLM_MODEL`/
  `NPS_LLM_API_KEY` via `System.getenv` and delegates to the 3-arg one. The spec only describes "endpoint/
  model/API key from env vars" without fixing a constructor signature; the 3-arg constructor exists so tests
  can point at a local `HttpServer` without mutating real process env vars (not possible from plain JUnit).
  Test 3 (missing API key) calls the 3-arg constructor with `apiKey=null` directly, rather than clearing the
  env var — same validation path, since the no-arg constructor only forwards to it.
- Never logs the key: the key is used solely to build the `Authorization: Bearer` header; `complete()`'s
  exception messages never include request/credential data, only the HTTP status or an underlying
  `IOException`'s own message.
- Timeout: `HttpClient` built with `connectTimeout(60s)` and each `HttpRequest` also sets `.timeout(60s)`
  (request/response timeout), matching the spec's single "timeout 60s" requirement on both axes.
- `ScriptedLlmClient`: `enqueue()` returns `this` for chaining; `complete()` records every request (even the
  one that finds an empty queue) before throwing `LlmException("... no more scripted responses queued", -1)`.
- Tests: `HttpLlmClientTest` 4/4 (spec's 4 cases 1:1, using `com.sun.net.httpserver.HttpServer` bound to
  `localhost:0` — no internet, no env var mutation). Root `mvn test`: 86/86 (baseline 82 + 4 new),
  0 failures — no regressions.
- Open for T07/T11: nothing yet constructs `LlmRequest`/calls `LlmClient` from a prompt-building path — that
  is T07 (NL→query pipeline) and T09/T11 (grounded answer pipeline), both still TODO.
