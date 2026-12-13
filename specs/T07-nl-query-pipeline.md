# T07 — NL → query pipeline
Status: TODO | Depends: T04, T06 | RQ: 1 | Size: M

## Goal
One service call: natural-language question + role → validated, executed, read-only result (or a reasoned rejection).

## Scope
- Create: `src/core/llm/query/NlQueryService.java`, `NlQueryOutcome.java`, `QueryPrompt.java`
- Create tests: `src/tests/core/llm/query/NlQueryServiceTest.java`
- Out of scope: explanations (RQ2), UI.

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
- [ ] `mvn -q test -Dtest=NlQueryServiceTest` green
- [ ] `mvn -q test` green

## Context
Contract sections of specs T04, T05, T06.

## Handoff
