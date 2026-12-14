# T06c — `QueryCompiler` LIST_HOSTS: honor `app.*` `group_by`
Status: DONE | Depends: T06 | RQ: 1 | Size: S

## Goal
Fix `QueryCompiler.groupByColumn` so a `LIST_HOSTS` query with `group_by:["app.SNI"]` or
`group_by:["app.Query"]` actually returns distinct domain/SNI values, instead of silently falling back
to `p.src_ip` and returning IP addresses.

## Motivation
Found 2026-12-14 while verifying T08c's new eval items (`q131`/`q132`) against the real Groq endpoint.
Both questions ("which domains were queried during the DNS burst?" / "what TLS server names did hosts
connect to?") made the LLM produce exactly the query T07b's prompt work was written to elicit —
`{"intent":"LIST_HOSTS","group_by":["app.Query"],...}` / `["app.SNI"]` — which `QueryValidator` accepts
(`ok=true`). But the **executed result was a list of IP addresses**, not domains: `QueryCompiler.groupByColumn`
(`src/core/llm/query/QueryCompiler.java:70-78`) explicitly special-cases `field.startsWith("app.")` to fall
back to `p.src_ip`:
```java
private String groupByColumn(QuerySpec spec, String fallback) {
    if (spec.groupBy() == null || spec.groupBy().isEmpty()) {
        return fallback;
    }
    String field = spec.groupBy().get(0);
    if (field.startsWith("app.") || !COLUMN_MAP.containsKey(field)) {
        return fallback;
    }
    return "p." + COLUMN_MAP.get(field);
}
```
So the one case `QueryPrompt`'s own worked examples tell the model to produce (`LIST_HOSTS` grouped by
`app.SNI`/`app.Query` for "what domains were visited") is the one case the compiler cannot actually execute
correctly — it silently substitutes the wrong column instead of failing loudly. `QueryCompilerTest`'s
`everyIntentProducesPreparableSql` only exercises `LIST_HOSTS` with no `group_by` and
`port22SpecHasNoLiteralsOnlyParams` only with `group_by:["src_ip"]`; no test ever exercised an `app.*`
`group_by` for `LIST_HOSTS`, so this went undetected since T06.

## Scope
- Modify: `src/core/llm/query/QueryCompiler.java` only (`LIST_HOSTS` case of `buildSelect`/`groupByColumn`,
  and `compile`'s param ordering if the fix needs a key parameter ahead of the `WHERE` params).
- Out of scope: `QueryPrompt`/`QueryValidator` changes (already correct — they already allow and encourage
  this shape), `eval/query-accuracy/questions.jsonl` changes (T08c's job, already done; q131/q132 stay as
  written — their `expected_intent` is unaffected by this bug, only row content was wrong), any other
  `QueryIntent` case (`TOP_TALKERS`/`PORT_ACTIVITY` hardcode their own grouping column, not
  `groupByColumn`, so they're unaffected).

## Contract
- `LIST_HOSTS` with `group_by:["app.<key>"]` compiles to SQL that selects `DISTINCT af.value` from
  `app_fields` filtered to `af.key = '<key>'` (parameterised, not concatenated — same `?`-placeholder
  discipline as `buildAppFieldClause`), joined to `packets` on `(capture_id, frame_no)` and the existing
  `WHERE` clause (capture_id, filters, time window). The exact join/subquery shape is implementation's
  choice; the join param (the key) must be inserted at the correct position in `CompiledQuery.params()`
  for the resulting SQL's placeholder order (likely needs restructuring `compile()` to build select-level
  params before where-level params, since the key seg appears earlier in the SQL text).
- `LIST_HOSTS` with `group_by:["src_ip"]`/`["dst_ip"]`/no `group_by` keeps today's behavior exactly
  (`QueryCompilerTest`'s two existing tests must keep passing unmodified).
- An unknown/unsupported `group_by` field (anything not in `COLUMN_MAP` and not `app.*`) still falls back
  to `p.src_ip` as today (`QueryValidator` already restricts `group_by` to whitelisted fields, so this is
  defensive, not reachable from a validated spec — don't change this fallback's existence, only add the
  new `app.*` branch ahead of it).

## Acceptance tests — add to `QueryCompilerTest`
1. `LIST_HOSTS` with `group_by:["app.SNI"]` compiles to SQL referencing `app_fields`/`af.value` (not
   `p.src_ip`), with the key `"SNI"` appearing only in `params()`, not the SQL text (SQL-injection discipline,
   same style as `valueWithSqlSyntaxAppearsOnlyInParams`).
2. Same for `group_by:["app.Query"]`.
3. End-to-end against a real `SqliteEvidenceStore` (same `@TempDir` pattern as `everyIntentProducesPreparableSql`):
   insert a couple of `PacketEvidence` rows with distinct `SNI`/`Query` app fields via `insertAll`, compile
   and run a `LIST_HOSTS`/`group_by:["app.SNI"]` query through `ReadOnlyExecutor`, assert the returned rows
   are the distinct SNI strings, not IP addresses.
4. `LIST_HOSTS` with `group_by:["src_ip"]` (today's only tested case) still returns `p.src_ip` in the SQL —
   regression guard for the Contract's "keeps today's behavior exactly" clause.

## Done when
- [x] `mvn -q test -Dtest=QueryCompilerTest` green (new tests 1-4 added, passing)
- [x] `mvn -q test` green, no regression vs. the 178-test baseline (T07b's Handoff) plus the new tests
- [x] Manual: re-run T08c's `q131`/`q132` by hand (same throwaway `DebugQueryDump`-style check used by
      T07b/T08c, recreated and deleted) and confirm the returned rows are now domain/SNI strings, not IPs

## Context
- `src/core/llm/query/QueryCompiler.java` (`groupByColumn`, `buildSelect`'s `LIST_HOSTS` case,
  `buildAppFieldClause` for the existing `app_fields` EXISTS-subquery pattern to mirror)
- `src/core/llm/query/QueryValidator.java` (confirms `app.*` is already whitelisted for `group_by` — not
  a validator problem)
- `src/tests/core/llm/query/QueryCompilerTest.java` (existing `LIST_HOSTS` coverage to extend without
  breaking)
- `specs/T08c-eval-site-ip-questions.md`'s Handoff — this task's origin (the real-run finding)
- `specs/_context/log-format.md` for the `PacketEvidence`/`app_fields` wire schema if needed

## Handoff
- 2026-12-14 (implementation session): fixed per Contract. Restructured `QueryCompiler.compile()` to build
  select-level params (just the `app.*` group-by key, when present) ahead of where-level params, then
  concatenate `selectParams + whereParams + [limit]` — needed because the new `LIST_HOSTS`/`app.*` SQL puts
  `af.key = ?` in a `JOIN ... ON` clause that appears before the `WHERE` clause's own `p.capture_id = ?`.
  Added `buildListHostsSelect`/`appGroupByKey`; `groupByColumn` (and its existing fallback-to-`p.src_ip`
  behavior for unknown/unsupported fields) is unchanged, just no longer reached by the `app.*` case. New SQL:
  `SELECT DISTINCT af.value AS host FROM packets p JOIN app_fields af ON af.capture_id = p.capture_id AND
  af.frame_no = p.frame_no AND af.key = ? WHERE <where>` — same `?`-placeholder discipline as
  `buildAppFieldClause`, key never appears in the SQL text.
  Tests: added 4 to `QueryCompilerTest` (SNI/Query compile-shape checks, `src_ip` regression guard, and an
  end-to-end `SqliteEvidenceStore`+`ReadOnlyExecutor` run asserting distinct SNI strings come back, not IPs).
  Confirmed red first (3 failures) before the fix, green after. `mvn -q test -Dtest=QueryCompilerTest`: 7/7.
  Root `mvn test`: 182/182 (baseline 178 + 4 new), 0 failures, 0 regressions.
  Manual real-run check (done): wrote a throwaway `core.eval.DebugQueryDump` (same pattern as T07b/T12,
  deleted after use), seeded a `SqliteEvidenceStore` with `ScenarioDatasets.dnsBurst(1L)` and `.slowTls(1L)`,
  ran `NlQueryService.ask()` for q131's and q132's exact question text against the live Groq
  `openai/gpt-oss-120b` setup (key supplied via `NPS_LLM_API_KEY`, read from the User-scope env var inside
  the same PowerShell process that ran `java`, never echoed to any tool output — see
  `[[bash-powershell-env-isolation]]`). Both questions still produce `LIST_HOSTS`/`group_by` exactly as
  before (`["app.Query"]` / `["app.SNI"]`, `ValidationResult[ok=true]`), and the returned rows are now
  domain/SNI strings (`burst17.example.com`, `slow.example.net`, ...) — no IP addresses in either result set.
  Confirms the fix end-to-end, not just at the unit level.
  Deviation from spec text: none of substance — implementation matches the Contract's suggested join/subquery
  shape exactly (the spec left the exact shape as "implementation's choice").
  Note for a future reader: q131's result also includes `svc*.example.net`/background-row SNI values beyond
  the DNS-burst window, because the LLM's query had no time filter — that's a pre-existing prompt/LLM
  behavior outside this task's scope (T06c only fixes row *content* for `app.*` group-by, not time-window
  targeting), not a regression this task introduced.
