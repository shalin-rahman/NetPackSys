# T06 — `QueryCompiler` + `ReadOnlyExecutor`
Status: DONE | Depends: T01, T05 | RQ: 1 | Size: M

## Goal
Turn a validated `QuerySpec` into parameterised SQL and run it on a read-only connection.

## Scope
- Create in `src/core/llm/query/`: `CompiledQuery`, `QueryCompiler`, `ReadOnlyExecutor`, `QueryResult`
- Create tests: `src/tests/core/llm/query/QueryCompilerTest.java`, `ReadOnlyExecutorTest.java`
- Out of scope: LLM, prompts.

## Contract
```java
record CompiledQuery(String sql, List<Object> params) {}
record QueryResult(List<String> columns, List<List<Object>> rows, List<Long> frameNos, long dbMillis) {}
final class QueryCompiler { CompiledQuery compile(QuerySpec validated, String captureId, Instant anchor); }
final class ReadOnlyExecutor { ReadOnlyExecutor(SqliteEvidenceStore store); QueryResult run(CompiledQuery q); }
```
- Compiler only accepts specs that passed `QueryValidator` (re-validates; throws otherwise).
- Column names come from a fixed `Map<String,String>` (field → SQL column); **values only as `?` params**.
- `capture_id = ?` always added. Relative window resolves against `anchor`
  (= `store.latestTimestamp(captureId)`), not the wall clock.
- Intent → SQL shape: `LIST_PACKETS` select rows; `LIST_HOSTS` distinct `src_ip` (or group_by);
  `COUNT` count(*); `TOP_TALKERS` src_ip, count desc; `PORT_ACTIVITY` dst_port, count;
  `PROTOCOL_BREAKDOWN` coalesce(app_proto, transport), count; `DELAY_STATS` min/avg/max total_delay_ms.
- `LIMIT ?` always last. `frameNos` filled when rows are packet-level (needed by grounded-answer citations).
- Executor uses `store.openReadOnly()` only.

## Acceptance tests
`QueryCompilerTest`:
1. Port-22 spec → SQL text contains no literal `22` and no IP; params contain `22`, captureId, window bounds.
2. Value `"x' OR 1=1"` (record built directly in the test) → appears only in params, never in SQL text.
3. Each intent produces SQL that SQLite can prepare against the T01 schema.
`ReadOnlyExecutorTest` (`ScenarioDatasets.portScan22` if T03 is done, else 5 hand-made rows):
4. Port-22 last-10-min → set of src IPs equals the expected set.
5. Handcrafted `CompiledQuery("DELETE FROM packets", [])` → `SQLException`; row count unchanged.
6. `TOP_TALKERS` limit 3 → 3 rows, counts descending.

## Done when
- [x] `mvn -q test -Dtest='QueryCompilerTest,ReadOnlyExecutorTest'` green
- [x] `mvn -q test` green

## Context
`specs/T05-query-spec-validator.md` (Contract section), `src/core/evidence/SqliteEvidenceStore.java` (public API + schema).

## Handoff
- 2026-12-13: Implemented `core.llm.query.{CompiledQuery,QueryResult,QueryCompiler,ReadOnlyExecutor}` in
  `src/core/llm/query/`, plus `QueryCompilerTest`/`ReadOnlyExecutorTest` in `src/tests/core/llm/query/`.
- Deviation (touches a T05 file): the Contract says "Compiler only accepts specs that passed QueryValidator
  (re-validates; throws otherwise)", but `compile()` takes a `QuerySpec` object, not JSON, and
  `QueryValidator` only had `validate(String json, Role role)`. Added an overload
  `validate(QuerySpec spec, Role role)` to `QueryValidator` (`src/core/llm/query/QueryValidator.java`) that
  the existing `validate(String, Role)` now delegates to after parsing — behavior unchanged, confirmed by
  re-running `QueryValidatorTest`/`AccessPolicyTest` (9/9 still green). `compile()` calls this new overload
  with `Role.ANALYST` (the permissive role): role-based field restriction is assumed already applied by
  whoever validated the LLM's JSON with the real role *before* calling `compile()`; this re-validation is a
  structural defense-in-depth check (unknown field/op, SQL fragment, limit range), not a second role gate —
  `compile()`'s signature has no `Role` parameter, so it can't be one anyway. Throws `IllegalArgumentException`
  (unchecked, since the Contract signature declares no checked exception) listing the reject reasons.
- Column map is fixed and 1:1 for the ten plain whitelist fields (`ts`→`ts_ms`, rest identity). `app.<key>`
  fields compile to a parameterised `EXISTS (SELECT 1 FROM app_fields af WHERE af.capture_id = p.capture_id
  AND af.frame_no = p.frame_no AND af.key = ? AND af.value <op> ?)` correlated subquery — not exercised by
  the acceptance tests (none use `app.*`), but needed since `QueryValidator` accepts those fields and the
  compiler has to handle whatever a validated spec contains.
- `contains` compiles to `LIKE ? ESCAPE '\'` with `%`/`_`/`\` escaped in the value first (not required by any
  test, but `contains` is meant for substring search and a literal `%`/`_` in user/LLM text shouldn't act as
  a wildcard).
- Time window: `relative` resolves against the `anchor` parameter per Contract (`end=anchor,
  start=anchor.minus(relative)`); `from`/`to` are used as absolute bounds when `relative` is null. Both
  compile to separate `p.ts_ms >= ?` / `p.ts_ms <= ?` clauses, each only added if that bound is non-null.
  `ReadOnlyExecutorTest`'s port-22 test deliberately uses `from`/`to` (the scenario's own fixed
  `truth.windowStart/windowEnd`) rather than `relative`, to avoid a real flakiness trap: a scenario's actual
  max timestamp (`store.latestTimestamp`, the real-world `anchor`) is always strictly less than
  `ScenarioDatasets`' fixed window end (both baseline and scan-row offsets are drawn `< span`/`< 600s`), so
  an anchor-relative "last 10 min" window can start slightly later than the scenario's true scan window and
  intermittently clip rows near the boundary. `QueryCompilerTest`'s own relative-window test uses a
  hand-picked fixed `anchor` instead of scenario data, so it isn't exposed to this at all.
- `LIMIT ?` is always appended last, including for single-row aggregates (`COUNT`, `DELAY_STATS`) — literal
  per Contract ("`LIMIT ?` always last"), even though it's a no-op there.
- `ReadOnlyExecutor.run` declares `throws SQLException` (the Contract's signature omits a throws clause, but
  `SQLException` is checked and acceptance test 5 asserts it's thrown directly, so wrapping it would have
  been a mismatch). `frameNos` is populated generically by checking for a `"frame_no"` column in the result
  set — true only for `LIST_PACKETS`, so aggregate intents naturally get an empty `frameNos` list without
  intent-specific logic in the executor.
- Tests: `QueryCompilerTest` 3/3 (spec's 3 cases 1:1 — case 3 compiles all 7 real intents, excluding
  `UNSUPPORTED`, and prepares each against a real empty `SqliteEvidenceStore`). `ReadOnlyExecutorTest` 3/3
  (case 4 uses `ScenarioDatasets.portScan22`, confirming `T03` is usable as intended). Root `mvn test`:
  101/101 (baseline 95 + 6 new), 0 failures — no regressions, including the T05 files touched.
- Open for T07: `NlQueryService` (per the package layout) will own calling `QueryValidator.validate(json,
  role)` with the *real* role before `QueryCompiler.compile()` — this task never re-derives or re-checks
  role, so T07 must not skip that step.
