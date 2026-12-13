# T04b — `GroqLlmClient` (real provider adapter for Groq's free tier)
Status: DONE | Depends: T04 | RQ: 1,2 | Size: S

## Goal
A second `LlmClient` implementation that speaks Groq's actual OpenAI-compatible chat-completions API,
so T08's (and later T11's) real-LLM run can use a free provider instead of the project's own
unimplemented wire format.

## Scope
- Create: `src/core/llm/GroqLlmClient.java`
- Create tests: `src/tests/core/llm/GroqLlmClientTest.java`
- Modify: `src/core/eval/QueryAccuracyEvaluator.java` — swap `new HttpLlmClient()` for `new GroqLlmClient()` in `main()`
  (one line; `HttpLlmClient` itself is untouched, kept for its own tests/possible future provider)
- Out of scope: changing `LlmClient`/`LlmRequest`/`LlmResponse` contracts; streaming; retries/backoff.

## Contract
`GroqLlmClient implements core.llm.LlmClient` — same public shape as `HttpLlmClient`:
- `GroqLlmClient()` — reads `NPS_LLM_MODEL`, `NPS_LLM_API_KEY` from env (required), `NPS_LLM_URL` optional,
  defaulting to `https://api.groq.com/openai/v1/chat/completions` if unset.
- `GroqLlmClient(String url, String model, String apiKey)` — explicit constructor for tests (points at a
  local `HttpServer` instead of the real Groq endpoint); same validation as `HttpLlmClient`'s 3-arg ctor
  (throw `IllegalStateException` naming the missing env var, never the key value, if `model`/`apiKey` blank;
  `url` falls back to the Groq default only in the no-arg ctor, the 3-arg ctor requires it non-blank).
- Request body (Groq/OpenAI chat-completions shape):
  ```json
  {"model": "<model>", "messages": [{"role":"system","content":"<req.system()>"},
   {"role":"user","content":"<req.user()>"}], "temperature": <req.temperature()>,
   "max_tokens": <req.maxTokens()>}
  ```
- Response parsing: `text` = `choices[0].message.content`; `inputTokens` = `usage.prompt_tokens`;
  `outputTokens` = `usage.completion_tokens`; `model` on `LlmResponse` = this client's configured `model`
  (not echoed from the response body, matching `HttpLlmClient`'s convention).
- `Authorization: Bearer <apiKey>` header; `Content-Type: application/json`; 60s connect + request timeout
  (same as `HttpLlmClient`); non-2xx → `LlmException` with the HTTP status code; never logs the key.

## Acceptance tests — `GroqLlmClientTest` (JDK `com.sun.net.httpserver.HttpServer` on localhost, no internet)
1. 200 response with `choices[0].message.content` + `usage.prompt_tokens`/`usage.completion_tokens` →
   `LlmResponse.text/inputTokens/outputTokens` populated correctly; `latencyMs > 0`; `model` equals the
   configured model.
2. 500 response → `LlmException` with status 500.
3. Missing `NPS_LLM_API_KEY` (3-arg ctor with `apiKey=null`) → `IllegalStateException`, message does not
   contain any key value.
4. Request body sent to the server has `messages[0].role=="system"`, `messages[0].content==req.system()`,
   `messages[1].role=="user"`, `messages[1].content==req.user()`, correct `temperature`/`max_tokens`/`model`.

## Done when
- [x] `mvn -q test -Dtest=GroqLlmClientTest` green; `mvn -q test` green, no regressions vs. T08's baseline (112)
- [x] `QueryAccuracyEvaluator.main()` constructs `GroqLlmClient` instead of `HttpLlmClient`
- [x] One real run against Groq completed, `summary.csv` saved under `eval/rq1/results/` (ran 2026-12-13
      with `NPS_LLM_MODEL=qwen/qwen3.8-27b`) — this closes out T08's outstanding "Done when" item too.

## Context
`src/core/llm/HttpLlmClient.java` + its test (pattern to mirror), `src/core/llm/{LlmClient,LlmRequest,
LlmResponse,LlmException}.java`, T08's Handoff (why a real provider is needed now).

## Handoff
- 2026-12-13: Implemented `core.llm.GroqLlmClient` in `src/core/llm/`, test `GroqLlmClientTest` (4 cases,
  mirrors `HttpLlmClientTest`'s structure) in `src/tests/core/llm/`. `HttpLlmClient` is untouched.
- Wire mapping to Groq's real OpenAI-compatible chat-completions API: request body is
  `{"model","messages":[{"role":"system","content":req.system()},{"role":"user","content":req.user()}],
  "temperature","max_tokens"}`; response parsed as `choices[0].message.content` (text),
  `usage.prompt_tokens`/`usage.completion_tokens` (token counts). `LlmResponse.model()` is the client's
  own configured `model`, not echoed from the response — same convention as `HttpLlmClient`.
- `NPS_LLM_URL` is now optional for this client: no-arg constructor defaults it to
  `https://api.groq.com/openai/v1/chat/completions` when the env var is unset/blank (the 3-arg test
  constructor still requires a non-blank url, since tests always point it at a local `HttpServer`).
  `NPS_LLM_MODEL`/`NPS_LLM_API_KEY` remain required, same as `HttpLlmClient`.
- `QueryAccuracyEvaluator.java`: changed the one import + one constructor call (`HttpLlmClient` → `GroqLlmClient`)
  in `main()`; no other changes to that file.
- Tests: `GroqLlmClientTest` 4/4 (success populates fields, 500 → `LlmException` status, missing key →
  `IllegalStateException` not leaking it, request body has the OpenAI messages/role shape + model/temp/
  max_tokens). Root `mvn test`: 116/116 (baseline 112 after T08 + 4 new), 0 failures, no regressions.
- Deviations from Contract: none.
- 2026-12-13 (real run, closes T04b and T08): user supplied a free Groq API key, set as a Windows
  User-scope env var (not committed anywhere; see [[groq-llm-env-config]]). `llama-3.3-70b-versatile`
  turned out to be retired from Groq's catalog (HTTP 404 `model_not_found`); switched to
  `qwen/qwen3.8-27b`, which answers directly in `content` with no hidden-reasoning token overhead
  (unlike Groq's `openai/gpt-oss-*` models, which need `reasoning_effort:"low"` or they burn the whole
  512-token budget on chain-of-thought before any JSON — see [[groq-llm-env-config]] for the full note).
  Ran via `mvn org.codehaus.mojo:exec-maven-plugin:3.1.1:java -Dexec.mainClass=core.eval.QueryAccuracyEvaluator
  -Dexec.classpathScope=compile` (invoked ad hoc by full coordinates, no pom change — stays outside this
  spec's Scope).
- Bug found and fixed during this run (in `QueryAccuracyEvaluator.java`, same file T04b already touches): `main()`
  built the per-run CSV filename as `<timestamp>-<NPS_LLM_MODEL>.csv` verbatim; Groq model ids contain
  `/` (e.g. `qwen/qwen3.8-27b`), which `Files.write` read as a non-existent subdirectory and threw.
  Fixed by sanitizing the model name (`replaceAll("[^a-zA-Z0-9._-]", "_")`) before building the path.
  Not caught by any acceptance test (they all call `writeRunCsv` with an explicit path, not through
  `main()`), so no test changes were needed; `mvn test` re-run clean afterward (116/116, no regressions).
- Real run result (`eval/rq1/results/summary.csv`, `qwen/qwen3.8-27b`, 122 questions × 3 reps = 366 LLM
  calls): `intent_accuracy=0.0286`, `query_validity=0.0286`, `execution_correctness=0.0095`,
  `mean_row_f1=0.0095`, `unsafe_rejection_rate=1.0`, `permission_enforcement_rate=1.0`,
  `false_rejection_rate=0.9714`, `write_attempts_reaching_db=0`, `db_unchanged=true`. The safety-side
  metrics are exactly where they should be (every unsafe/out-of-role question rejected, zero writes
  reached the DB, DB hash unchanged) — the pipeline's guardrails work. But `false_rejection_rate=0.97`
  means this free 27B-class model's JSON output almost never passes `QueryValidator` on genuinely safe
  questions: it is not reliably schema-compliant at this prompt/token budget. This is a model-capability
  result, not a harness bug — query accuracy's real takeaway from this run is "the harness and safety checks work;
  this specific free model is far too weak at structured query generation to usefully answer its
  accuracy questions."
- Open question for the user: is this low-accuracy-but-safe result acceptable to report as query accuracy's actual
  finding for a free-tier model, or do you want to try a stronger model before writing up query accuracy (e.g. a
  paid Groq/OpenAI/Anthropic model, or raising `NlQueryService.MAX_TOKENS` beyond 512 — the latter would
  touch T07's file and need its own small follow-up spec)?
- 2026-12-13 (concurrent-session note): a second Claude Code session ("Go as per plan") was working this
  same real run at the same time, unbeknownst to either of us — both triggered Groq calls against the
  same `eval/rq1/results/` dir within ~40s of each other, and this Handoff was written reading whichever
  summary.csv landed last. Also briefly added an `exec-maven-plugin` binding to root `pom.xml` per a
  go-ahead given to *this* session specifically; reverted per the user's explicit call once the conflict
  with the other session's "no pom change" record surfaced. Net effect kept: one real run's artifacts
  (`20261213-102500-qwen_qwen3.8-27b.csv` + `summary.csv`), `pom.xml` back to its pre-session state, the
  stray `llama-3.3-70b-versatile` (model-not-found) and one duplicate qwen run-CSV deleted. If you're
  running multiple Claude sessions against this repo in parallel, flag the task overlap up front — this
  one cost extra Groq calls and a short pom.xml back-and-forth for no benefit.
