# T04e — Configurable LLM provider (OpenAI-compatible, Anthropic, Gemini)
Status: DONE | Depends: T04b | RQ: 1,2 | Size: M (larger than usual: 6 source + 4 test files, user-approved)

## Goal
Stop hard-wiring the real-run LLM to Groq: pick the provider and every request option from configuration
(env vars over an optional `llm.properties` file over provider defaults), so the eval harnesses (and later
the T13 Ask panel) can run against Groq, OpenAI, OpenRouter, any OpenAI-compatible server (Ollama, LM Studio,
vLLM), Anthropic Claude or Google Gemini without code changes.

## Scope
- Create (`src/core/llm/`): `LlmConfig`, `LlmClientFactory`, `OpenAiCompatibleLlmClient`, `AnthropicLlmClient`,
  `GeminiLlmClient`, package-private `LlmHttp` (shared send + retry).
- Create: `llm.properties.example` (repo root, documented template); add `llm.properties` to `.gitignore`.
- Modify: `src/core/eval/QueryAccuracyEvaluator.java`, `src/core/eval/GroundedAnswerEvaluator.java`
  (`new GroqLlmClient()` → `LlmClientFactory.fromEnvironment()`; result file name uses the resolved model).
- Tests: `LlmConfigTest`, `OpenAiCompatibleLlmClientTest`, `AnthropicLlmClientTest`, `GeminiLlmClientTest`.
- Out of scope: deleting `GroqLlmClient`/`HttpLlmClient` (T04d still owns uncommitted `GroqLlmClient` edits;
  removal is a follow-up), the UI (T13 should call `LlmClientFactory.fromEnvironment()`), provider SDKs
  (dependencies are fixed: raw `java.net.http` + Jackson only), streaming, Gemini thinking controls.

## Contract
`LlmConfig` — record `(Provider provider, String url, String model, String apiKey, int timeoutSeconds,
int maxAttempts, String reasoningEffort)`; `toString()` never prints the key.
- `enum Provider { GROQ, OPENAI, OPENROUTER, OPENAI_COMPATIBLE, ANTHROPIC, GEMINI }`, each with a default URL
  and a standard key env var (`GROQ_API_KEY`, `OPENAI_API_KEY`, `OPENROUTER_API_KEY`, none,
  `ANTHROPIC_API_KEY`, `GEMINI_API_KEY`). `OPENAI_COMPATIBLE` has no default URL (url required) and the key
  is optional (local servers). Gemini's default URL contains `{model}`, substituted at call time.
- `static LlmConfig resolve(Map<String,String> env, Properties file)`; per setting, first non-blank wins:

  | Setting | env var | file key | default |
  |---|---|---|---|
  | provider | `NPS_LLM_PROVIDER` | `provider` | `GROQ` (case-insensitive; unknown → `IllegalArgumentException` listing values) |
  | url | `NPS_LLM_URL` | `url` | provider default |
  | model | `NPS_LLM_MODEL` | `model` | none → `IllegalStateException` |
  | apiKey | `NPS_LLM_API_KEY` | env var named by `api_key_env` | provider's standard env var |
  | timeoutSeconds | `NPS_LLM_TIMEOUT_SECONDS` | `timeout_seconds` | 60 |
  | maxAttempts | `NPS_LLM_MAX_ATTEMPTS` | `max_attempts` | 5 |
  | reasoningEffort | `NPS_LLM_REASONING_EFFORT` | `reasoning_effort` | `low` for GROQ + `openai/gpt-oss*`, else none; `none` → null |

  The file never holds the key itself (only `api_key_env`). Missing key (except `OPENAI_COMPATIBLE`) →
  `IllegalStateException` naming the env var, never the value. Non-numeric / < 1 numbers → `IllegalArgumentException`.
- `static LlmConfig load()` — `resolve(System.getenv(), file)` where file = `NPS_LLM_CONFIG` path if set
  (must exist), else `./llm.properties` if present, else empty.

`LlmClientFactory.create(LlmConfig)` → GROQ/OPENAI/OPENROUTER/OPENAI_COMPATIBLE: `OpenAiCompatibleLlmClient`;
ANTHROPIC: `AnthropicLlmClient`; GEMINI: `GeminiLlmClient`. `fromEnvironment()` = `create(LlmConfig.load())`.

Wire formats (all: POST JSON, retry on 429/503/529 honoring `Retry-After` seconds (default 2) up to
`maxAttempts`; other non-2xx → `LlmException(status)` at once; returned `model` = configured model):
- OpenAI-compatible: `Authorization: Bearer` (omitted when no key); body `model, messages[system,user],
  temperature, max_tokens`, plus `reasoning_effort` when set; reads `choices[0].message.content`,
  `usage.prompt_tokens/completion_tokens`.
- Anthropic Messages: headers `x-api-key`, `anthropic-version: 2023-06-01`; body `model, max_tokens, system,
  messages[user]`, plus `output_config.effort` when set; **no `temperature`** (current Claude models reject
  it with 400); text = concatenation of `content[]` blocks with `type=="text"`; `usage.input_tokens/output_tokens`.
- Gemini `generateContent`: header `x-goog-api-key`; body `systemInstruction.parts[].text`,
  `contents[{role:user,parts[{text}]}]`, `generationConfig{temperature,maxOutputTokens}`; text =
  concatenation of `candidates[0].content.parts[].text`; `usageMetadata.promptTokenCount/candidatesTokenCount`.

## Acceptance tests
`LlmConfigTest`: 1 defaults to GROQ + Groq URL + 60s/5 attempts; 2 env overrides file; 3 file supplies
everything incl. `api_key_env` indirection; 4 provider standard key env fallback (ANTHROPIC_API_KEY);
5 missing model → ISE; 6 missing key → ISE without key text; 7 OPENAI_COMPATIBLE without key OK, without
url → ISE; 8 unknown provider → IAE; 9 gpt-oss on GROQ → effort `low`, `none` disables; 10 `toString` hides
key; 11 factory returns the right class per provider.
`OpenAiCompatibleLlmClientTest`: shape + bearer header; reasoning_effort only when set; no Authorization
header without key; 429 retried then success; gives up after maxAttempts; 500 not retried.
`AnthropicLlmClientTest`: headers, body has system/messages/max_tokens and no temperature; effort in
output_config; text joined from text blocks only (thinking block skipped); usage parsed; 529 retried.
`GeminiLlmClientTest`: `{model}` substituted in path, `x-goog-api-key`, body shape, text + usage parsed, 400 → LlmException.

## Done when
- [x] `bash tools/mvn.sh -q test -Dtest='LlmConfigTest,OpenAiCompatibleLlmClientTest,AnthropicLlmClientTest,GeminiLlmClientTest'` green
- [x] `bash tools/mvn.sh -q test` green, no regressions vs. 158 baseline (T04c) + T04d's 2
- [x] Evaluators compile against the factory; `llm.properties.example` documents every setting

## Context
`src/core/llm/*.java`, `src/tests/core/llm/GroqLlmClientTest.java`, the two evaluator `main` methods (grep),
`specs/T04d-groq-rate-limit-retry.md`.

## Handoff
- 2026-12-13: Done. Root `mvn test` 183/183 (160 before + 23 new: LlmConfigTest 11, OpenAiCompatible 6,
  Anthropic 4, Gemini 2), 0 failures. Added test helper `StubHttpServer` (package-private, tests only).
- Both evaluators now use `LlmConfig.load()` + `LlmClientFactory.create(...)`; result CSV names use the
  resolved model (an NPE if the model came only from the file is gone). Existing Groq env setup works as is:
  the default provider is GROQ, and a gpt-oss model still gets `reasoning_effort=low`.
- Decisions: retries 429/503/529 for every provider (Anthropic 529 = overloaded); Anthropic omits
  `temperature` (current models 400 on it) and maps effort to `output_config.effort`; Gemini ignores effort;
  the key never lives in `llm.properties` (only `api_key_env`); `llm.properties` is git-ignored, with
  `llm.properties.example` as the template.
- Follow-ups: once T04d closes, `GroqLlmClient` and `HttpLlmClient` duplicate `OpenAiCompatibleLlmClient`
  and can be deleted (with their tests): tracked as T04f. T13's Ask panel should call `LlmClientFactory.fromEnvironment()`.
  No real call was made to OpenAI/Anthropic/Gemini (unit tests use a local stub only).
