# T04 — `LlmClient` abstraction + scripted fake
Status: TODO | Depends: T00 | RQ: 1,2 | Size: S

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
- [ ] `mvn -q test -Dtest=HttpLlmClientTest` green
- [ ] `mvn -q test` green

## Context
This spec only. Provider wire format: decide in-session and note it in Handoff.

## Handoff
