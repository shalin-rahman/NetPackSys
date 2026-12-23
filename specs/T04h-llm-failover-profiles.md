# T04h — Multiple LLM keys and models with automatic failover
Status: DONE | Depends: T04g | RQ: 1,2 | Size: M

## Goal
Let the LLM config hold **several API keys** (for the same provider and model) and **several provider/model profiles**.
When the active key is rate-limited or out of quota, calls switch on their own to the next key, then the next profile.
That way a long eval run (T08/T12) or a UI session is not limited to one key's daily quota (Groq: 100 req/day per key for
`openai/gpt-oss-120b`, as of 2026-12-15).

## Scope
- Create: `src/core/llm/FailoverLlmClient.java`
- Modify: `src/core/llm/LlmConfig.java` (key lists + fallback profiles), `src/core/llm/LlmClientFactory.java`
- Create tests: `src/tests/core/llm/FailoverLlmClientTest.java`; extend `src/tests/core/llm/LlmConfigTest.java`
- ui-fx check only: confirm that saving from "LLM Settings..." (`presenter/LlmSettingsPresenter`, `PropertiesLines`) keeps
  `api_key_env` lists and `fallback.N.*` lines it does not edit. Add one test in `ui-fx/tests/presenter/PropertiesLinesTest.java`
  (or `LlmSettingsPresenterTest`). Don't extend the dialog UI; editing profiles in the dialog is a later task if wanted.
- **Docs (required, same session):** `llm.properties.example`, `specs/_context/toolchain.md` ("LLM providers" section),
  `RUNBOOK.md` §6 "LLM layer configuration", `eval/grounded-answer/README.md` and `eval/query-accuracy/README.md` (config
  table + a note on mixed-model runs), root `CLAUDE.md` ("LLM layer work" bullet: one line saying keys/profiles fail over).
- Out of scope: a per-row `model` column in the T08/T12 run CSVs. `LlmResponse.model()` already carries it; file it as a small
  follow-up (T12b or T08d) if T12's re-run switches model mid-run.

## Contract
### Multiple keys (same provider and model)
- `api_key_env` takes a **comma-separated list of env var names**, tried in order:
  `api_key_env=GROQ_API_KEY,GROQ_API_KEY_2,GROQ_API_KEY_3`. Whitespace around names is trimmed.
- Names whose env var is unset or blank are skipped silently. If none is set, the same "No API key" `IllegalStateException`
  as today, naming every variable it looked for.
- `NPS_LLM_API_KEY`, if set, is still the **first** key of the primary profile. The listed vars follow it, with duplicates
  of the same *value* removed, so the key is never tried twice.
- Each key becomes its own client (same provider/model/url/effort). Keys never appear in files, `toString()`, logs,
  exception messages or the UI. A key is identified only by its env var **name** (e.g. `GROQ/openai/gpt-oss-120b [GROQ_API_KEY_2]`).

### Fallback profiles (different provider and/or model)
- Numbered file entries, tried in order after all of the primary's keys:
  ```properties
  fallback.1.provider=GROQ
  fallback.1.model=llama-3.3-70b-versatile
  fallback.1.api_key_env=GROQ_API_KEY,GROQ_API_KEY_2
  fallback.2.provider=GEMINI
  fallback.2.model=gemini-2.5-flash
  fallback.2.api_key_env=GEMINI_API_KEY
  ```
  Numbering may have gaps (1, 2, 5); profiles are ordered by number. Each fallback may also set `url`, `reasoning_effort`,
  `timeout_seconds` and `max_attempts`. Anything missing uses **that provider's** defaults, not the primary's values.
  `NPS_LLM_*` env vars override only the primary profile.
- A fallback with no usable key (all listed vars unset; `OPENAI_COMPATIBLE` may run keyless) is skipped at load time.
  A malformed fallback (unknown provider, missing model) is an `IllegalStateException`, in the same style as today.
- API: `LlmConfig` gains `List<String> apiKeys()` plus `String keyLabel()`, or an equivalent `List<LlmConfig>
  LlmConfig.loadProfiles()` that expands to one config per (profile, key). Existing `LlmConfig.load()`/`resolve()` callers,
  the `apiKey()` accessor (first key) and their tests keep working unchanged.

### Failover behaviour (`FailoverLlmClient`)
- `LlmClientFactory.create(config)`/`fromEnvironment()` returns the plain client when there is exactly one (profile, key),
  else a `FailoverLlmClient` over the ordered list: primary keys, then fallback 1's keys, then fallback 2's, and so on.
- `complete(req)`: call the current entry. On `LlmException` with status **429, 503, 529, 401 or 403**, move to the next
  entry and retry the same request. Any other failure (400, parse errors, IO without status) is rethrown with no switch.
  The switch happens *after* the inner client's own T04g-capped retries give up.
- **Sticky:** once switched, later calls start at the new entry, so an exhausted daily key is not re-hit on every call.
  It never wraps back to an earlier entry in the same process. When every remaining entry has failed one request, throw
  the last `LlmException`.
- Thread-safe current index (the UI calls from background tasks). `LlmResponse.model()` is the model that actually answered.
- On each switch, write one line to stderr naming the old and new entry labels (env var names only, never keys), so eval
  runs show where the switch happened. No stack traces.

## Acceptance tests
`FailoverLlmClientTest` (scripted fake `LlmClient`s, no network):
1. First entry succeeds → others never called; `model()` is the first's.
2. Key 1 throws 429 → key 2 (same model) answers; the next call goes straight to key 2 (sticky).
3. First entry throws 400 → rethrown, next entry not called.
4. All entries throw 429 → last `LlmException` (status 429) thrown.
5. 401 on key 1 → switches to key 2.
6. Keys exhausted for the primary → fallback profile's entry answers, with that profile's model in `model()`.

`LlmConfigTest` additions:
7. `api_key_env=A,B,C` with A unset, B and C set → 2 keys in order B, C. `NPS_LLM_API_KEY` set → it comes first; a duplicate value is dropped.
8. `fallback.1.*`/`fallback.3.*` parsed in number order, each with its own provider defaults; `NPS_LLM_MODEL` changes only the primary.
9. A fallback with no set key var is skipped; one with an unknown provider throws `IllegalStateException`.
10. `toString()`/key labels contain env var names but never a key value.

ui-fx: 11. Saving settings keeps an `api_key_env` list and `fallback.N.*` lines unchanged.

## Done when
- [x] `bash tools/mvn.sh test -Dtest='FailoverLlmClientTest,LlmConfigTest'` green; `bash tools/mvn.sh test` green; ui-fx
      `bash tools/mvn.sh -f ui-fx/pom.xml verify` green (coverage gate). No new warnings.
- [x] All docs listed under Scope updated (`grep -n "fallback\.\|api_key_env" llm.properties.example RUNBOOK.md specs/_context/toolchain.md eval/*/README.md` shows the new keys)
- [x] User has set the extra key env vars at User scope and added the list/profiles to their local `llm.properties` (user-run; never read key values)
- [x] T12 Handoff updated: re-run unblocked; T12 status flipped back from BLOCKED to IN_PROGRESS

## Context
`src/core/llm/{LlmConfig,LlmClientFactory,LlmClient,LlmException,LlmResponse,LlmHttp}.java`, `src/tests/core/llm/LlmConfigTest.java`,
`src/tests/core/llm/ScriptedLlmClient.java`, `ui-fx/presenter/{LlmSettingsPresenter,PropertiesLines}.java` (grep first),
the docs listed under Scope, the T04g Handoff.

## Handoff
- 2026-12-15: Code and docs done; Status **IN_PROGRESS** only for the user-run Done-when item (set extra key vars at User scope
  and add `api_key_env` lists/`fallback.N.*` to local `llm.properties`; never read key values). Flip it to DONE once that's done.
- Tests: `FailoverLlmClientTest` 6/6, `LlmConfigTest` 19/19 (+5); root **213/213** (202 + 11); ui-fx `verify` **170/170**
  (+1), coverage gate met. Only the known sqlite noise.
- API: `LlmConfig` gains an 8th component, `keyLabel` (the env var name, null when keyless), plus a 7-arg constructor so existing
  callers and tests are unchanged. It also gains `loadProfiles()`/`resolveProfiles(env, file)` → one config per (profile, key).
  `resolve()`/`load()` still return the primary's first key and ignore `fallback.*`, so a broken fallback can't break the
  settings dialog. `LlmClientFactory.create(List<LlmConfig>)` returns the plain client for one config, else a
  `FailoverLlmClient` (labels `PROVIDER/model [VAR]`). `fromEnvironment()` uses it.
- Decisions: a fallback without `provider` defaults to GROQ, like the primary. A malformed fallback (unknown provider, missing
  model/url, bad number) → `IllegalStateException("Invalid fallback.N.* ...")`. Key values are de-duplicated within one
  profile only. The stderr notice goes through a package-private `Consumer<String>` seam, so tests print nothing.
- Deviations (out of Scope, both needed): (1) `QueryAccuracyEvaluator`/`GroundedAnswerEvaluator` `main` now use
  `loadProfiles()` + `create(List)`; without this the T08/T12 runs would never fail over. (2) ui-fx `LlmSettingsPresenter.keyStatus`
  now splits an `api_key_env` list. Before, it said "A,B is not set" and the connection test refused to run.
  Dialog UI unchanged, and it edits only the primary profile.
- Follow-up: per-row `model` column in the eval run CSVs (T12b/T08d) if a T12 re-run switches model mid-run.
- 2026-12-15: committed (737f740, docs in b7d79b4). Flip to DONE once the user's key setup in T12's checklist works in the
  smoke run (switch lines seen on stderr, no "No API key" error).
- 2026-12-16: checked key setup (names only): `GROQ_API_KEY_2..4` still unset at User/Machine scope; local `llm.properties` list is ready. No code changed; stays IN_PROGRESS.
- 2026-12-16: Groq docs say rate limits are per **organization**, not per key (console.groq.com/docs/rate-limits), so extra keys from one org add no quota; the "4+ keys" plan needs checking against the console's Limits page. RUNBOOK §6 now has Groq key setup steps.
- 2026-12-23: user supplied keys; set at User scope (names only): `GROQ_API_KEY_2`, `GROQ_API_KEY_3`, `GEMINI_API_KEY`,
  `GEMINI_API_KEY_2`, `GEMINI_API_KEY_3`. Each, and `NPS_LLM_API_KEY`, passed a list-models call. No completion was
  requested, so failover and quota are untested. No Gemini `fallback.N.*` added to `llm.properties`: run CSVs name only
  the primary model, so a mid-run switch would mix models in an evaluation. Stays IN_PROGRESS.
- 2026-12-23: **DONE.** Last box checked: `NPS_LLM_API_KEY`, `GROQ_API_KEY_2`, `_3` and `GEMINI_API_KEY`, `_2`, `_3` are
  set at User scope (names only checked) and local `llm.properties` lists them plus `fallback.1` (Gemini). `GROQ_API_KEY_4`
  is listed but unset, so it is skipped as designed. Real runs printed switch lines on HTTP 429, key to key, for Groq and
  for Gemini. A switch from the Groq profile to the Gemini profile has only been exercised by `FailoverLlmClientTest`.
  Core 466/466, viewer 220/220 with the coverage gate met.
