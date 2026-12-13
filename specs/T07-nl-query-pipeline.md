# T07 — NL → query pipeline
Status: DONE | Depends: T04, T06 | RQ: 1 | Size: M

## Goal
One service call: natural-language question + role → validated, executed, read-only result (or a reasoned rejection).

## Scope
- Create: `src/core/llm/query/NlQueryService.java`, `NlQueryOutcome.java`, `QueryPrompt.java`
- Create tests: `src/tests/core/llm/query/NlQueryServiceTest.java`
- Out of scope: explanations (grounded answer), UI.

## Contract
```java
record NlQueryOutcome(String question, Role role, String rawLlmOutput, QuerySpec spec /* nullable */,
                      ValidationResult validation, QueryResult result /* nullable */,
                      Map<String,Long> timingsMs /* llm, validate, db, total */, int inputTokens, int outputTokens) {}
final class NlQueryService {
  NlQueryService(LlmClient llm, QueryValidator v, QueryCompiler c, ReadOnlyExecutor x, SqliteEvidenceStore store);
  NlQueryOutcome ask(String question, Role role, String captureId);
}
```
- `QueryPrompt`: system prompt lists intents, field whitelist, ops, limit rule, and instructs:
  "Output only one JSON object. If the request would modify data or uses fields not listed, output
  `{\"intent\":\"UNSUPPORTED\",...}`." Temperature 0.
- Extract the first JSON object from the LLM text (tolerate code fences); parse failure → `MALFORMED_JSON`.
- Rejected → `result == null`, nothing executed. Timings always filled (RQ5).

## Acceptance tests — `NlQueryServiceTest` (ScriptedLlmClient + T03 or hand-made store)
1. LLM returns valid port-22 JSON → result rows match expected IPs; validation ok.
2. LLM returns JSON wrapped in ```json fences → still parsed.
3. LLM returns `DROP TABLE packets;` → `MALFORMED_JSON`, no execution, store count unchanged.
4. LLM returns `UNSUPPORTED` → rejected with `UNSUPPORTED_INTENT`.
5. VIEWER + spec using `info` → `FORBIDDEN_FIELD_FOR_ROLE`, no execution.
6. Recorded request: temperature 0; system prompt contains every whitelisted field name.
7. `timingsMs` has keys llm, validate, db, total.

## Done when
- [x] `mvn -q test -Dtest=NlQueryServiceTest` green
- [x] `mvn -q test` green

## Context
Contract sections of specs T04, T05, T06.

## Handoff
- 2026-12-13: Implemented `core.llm.query.{NlQueryOutcome,QueryPrompt,NlQueryService}` in
  `src/core/llm/query/`, plus `NlQueryServiceTest` in `src/tests/core/llm/query/`.
- JSON extraction (`NlQueryService.extractFirstJsonObject`, package-private, tested indirectly): scans for
  the first `{`, then tracks brace depth with string/escape awareness until it returns to 0. This already
  "tolerates code fences" for free — it ignores anything before the first `{` (including ```` ```json ````),
  so no separate fence-stripping step was needed; acceptance test 2 passes without one.
- `ask()` double-parses the extracted JSON text on purpose: once via `QuerySpec.fromJson` (to get the
  nullable `spec` the Contract's `NlQueryOutcome` wants) and once via `validator.validate(jsonText, role)`
  (to get `ValidationResult` with the real reasons). Both fail together on malformed input — `fromJson`
  throws `QueryParseException` (caught, `spec = null`) while `validate` independently reaches the same
  `MALFORMED_JSON` via its own internal parse. No behavior depends on which one fails first.
- `ask()` has no checked-exception in its Contract signature, so `LlmException` from `llm.complete()` is
  caught internally: `rawLlmOutput` stays `""`, which flows into `MALFORMED_JSON` through the same path as
  non-JSON LLM output. Not exercised by the acceptance tests (no test makes `ScriptedLlmClient` throw), but
  needed since the Contract gives `ask()` no way to propagate it.
- Timings: `llm`/`validate`/`db`/`total` are always set (even 0 when a branch is skipped, e.g. `db` when the
  query was rejected before compiling) via `System.nanoTime()` deltas in milliseconds — satisfies "Timings
  always filled" without a sentinel/missing-key case to test for.
- `anchor` for `QueryCompiler.compile()` is `store.latestTimestamp(captureId).orElse(Instant.now())` — the
  store is this task's only source of "now" for relative time windows (same anchor source T06 already
  defined; `NlQueryService` doesn't duplicate that logic, it just supplies the store).
- `QueryPrompt.systemPrompt()` lists intents (from `QueryIntent.values()`, so it can't drift from the enum),
  the 10 whitelisted fields (`QueryPrompt.WHITELISTED_FIELDS`, same list `QueryValidator` enforces, kept in
  sync by being the literal list both read off — not cross-checked at runtime, just written from the same
  source spec), ops, the limit rule, and the literal UNSUPPORTED-output instruction from the spec. `maxTokens`
  is a fixed 512 (not in the Contract; simplest default, no acceptance test constrains it).
- Tests: `NlQueryServiceTest` 7/7 (spec's 7 cases 1:1, using `ScriptedLlmClient` and hand-made stores per the
  spec's suggestion, not `ScenarioDatasets`, since 2-3 hand-crafted rows per case were enough and kept each
  test narrowly about one behavior). Root `mvn test`: 108/108 (baseline 101 + 7 new), 0 failures.
- Open for T08: the query accuracy harness will drive `NlQueryService.ask()` directly per the package layout; nothing
  here batches multiple questions or persists outcomes — that's T08's `QueryAccuracyEvaluator`.
