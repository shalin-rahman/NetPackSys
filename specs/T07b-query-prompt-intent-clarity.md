# T07b — `QueryPrompt` intent clarity (descriptions + examples)
Status: TODO | Depends: T07 | RQ: 1,2 | Size: S

## Goal
Give the LLM enough to map a natural-language question onto the right `QueryIntent`, instead of
defaulting to `UNSUPPORTED` for questions the query language can already express.

## Motivation (read before starting)
T12's Handoff (last 2-3 dated entries) found that, with the 429 retry fix in place and `reasoning_effort`
already correctly tuned, `openai/gpt-oss-120b` on Groq still answered `{"intent":"UNSUPPORTED","limit":1}`
for **7 out of 7** sampled questions that map cleanly onto an existing intent (e.g. "Which IP address was
scanning for open SSH ports?" → `TOP_TALKERS`; "Which flow had unusually high delay?" → `DELAY_STATS`).
`QueryPrompt.systemPrompt()` currently lists only the bare `QueryIntent` enum names with no description of
what each one answers and no worked examples, so the model has nothing but the name to go on and
conservatively declines. Raising `reasoning_effort` to `"high"` made it worse (empty output, budget consumed
by hidden reasoning), so this is a prompt-content problem, not a tuning problem.

## Scope
- Modify: `src/core/llm/query/QueryPrompt.java` only.
- Create: `src/tests/core/llm/query/QueryPromptTest.java`.
- Out of scope: `QueryValidator`/`QuerySpec`/`NlQueryService` logic changes, `reasoning_effort` tuning
  (T04c already set this correctly), adding new intents/fields (the separate window-bounds schema gap T12
  also found — that needs its own task if picked up), re-running `GroundedAnswerEvaluator`'s full case set
  or editing `eval/grounded-answer/cases.jsonl` (T12's job, not this one's).

## Contract
- `systemPrompt()` keeps every existing guarantee the current code and `NlQueryServiceTest` already rely on:
  - Every `QueryIntent` enum name still appears literally (built from `QueryIntent.values()`, as today —
    don't hardcode the list).
  - Every `QueryPrompt.WHITELISTED_FIELDS` entry still appears literally (`NlQueryServiceTest`'s existing
    test 6 — "system prompt contains every whitelisted field name" — must keep passing unmodified).
  - The literal UNSUPPORTED-output instruction from T07's Contract ("If the request would modify data or
    uses fields not listed, output `{"intent":"UNSUPPORTED",...}`") is still present.
  - `systemPrompt()` keeps its signature: no args, returns `String`.
- New: a one-line description for each non-`UNSUPPORTED` intent, keyed off the enum so it can't drift
  silently if `QueryIntent` gains a value later (a missing description should be obvious, e.g. a static
  map the method iterates with a `default`/fallback that a test can catch — implementation's choice, but
  prefer something that fails loudly over one that silently prints nothing for a new intent):
  - `LIST_PACKETS` — list matching raw packets
  - `LIST_HOSTS` — list distinct hosts (IPs) seen
  - `COUNT` — count how many packets/rows match
  - `TOP_TALKERS` — find which source IP(s) sent the most traffic/packets
  - `PORT_ACTIVITY` — break down activity by destination port
  - `PROTOCOL_BREAKDOWN` — break down traffic by protocol/app_proto
  - `DELAY_STATS` — find delay/latency outliers or statistics (`total_delay_ms`)
- New: at least 2 short worked examples (natural-language question → the JSON `systemPrompt()` wants back),
  covering at least one case from T12's failing sample (e.g. "Which IP address sent the most packets?" →
  a `TOP_TALKERS` example). Placement in the prompt text is an implementation choice.

## Acceptance tests — `QueryPromptTest`
1. `systemPrompt()` contains every `QueryIntent.values()` name (guards against silently dropping one while
   restructuring the prompt).
2. `systemPrompt()` contains every `QueryPrompt.WHITELISTED_FIELDS` entry (same guard `NlQueryServiceTest`
   test 6 already relies on — this test makes the same assumption explicit at the `QueryPrompt` level too).
3. `systemPrompt()` contains a description for each non-`UNSUPPORTED` intent — assert on the actual
   description text (e.g. `TOP_TALKERS`'s description substring), not just "the prompt got longer".
4. `systemPrompt()` contains at least 2 worked examples, each with a recognizable `"intent":"..."`
   substring naming a non-`UNSUPPORTED` intent.
5. `systemPrompt()` still contains the literal UNSUPPORTED-output instruction.

## Done when
- [ ] `mvn -q test -Dtest=QueryPromptTest` green
- [ ] `mvn -q test` green, including the existing `NlQueryServiceTest` (must still pass unmodified — if its
      test 6 needs touching, that's a sign this task grew past its Scope)
- [ ] Manual real-run check (not part of the automated suite — needs LLM quota + API key, run by hand):
      re-run the same 7 questions T12's Handoff sampled (`c008,c014,c015,c027,c032,c040,c041` in
      `eval/grounded-answer/cases.jsonl`) through `NlQueryService.ask()` (reuse the throwaway
      `DebugQueryDump`-style call T12 used — recreate and delete it, same as T12 did) on the same
      Groq `openai/gpt-oss-120b` setup, and record in this spec's Handoff how many now resolve to the
      correct intent instead of `UNSUPPORTED`. This is the real signal this task exists to produce — the
      unit tests above only guard that the prompt text itself is well-formed, they cannot test model behavior
      (Global rule: unit tests never call a real LLM).

## Context
- `specs/T07-nl-query-pipeline.md`'s Contract section (QueryPrompt's existing contract and the assumption
  `NlQueryServiceTest` test 6 makes)
- `specs/T12-grounded-answer-eval-harness.md`'s Handoff — just the last 2-3 dated entries (the investigation
  that produced this task), not the whole history
- `src/core/llm/query/QueryPrompt.java`, `src/core/llm/query/QueryIntent.java`
- `src/tests/core/llm/query/NlQueryServiceTest.java` (test 6 specifically — the existing assumption this
  task must not break)

## Handoff
(filled at close)
