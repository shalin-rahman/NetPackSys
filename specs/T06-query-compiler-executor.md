# T06 — `QueryCompiler` + `ReadOnlyExecutor`
Status: TODO | Depends: T01, T05 | RQ: 1 | Size: M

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
- `LIMIT ?` always last. `frameNos` filled when rows are packet-level (needed by RQ2 citations).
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
- [ ] `mvn -q test -Dtest='QueryCompilerTest,ReadOnlyExecutorTest'` green
- [ ] `mvn -q test` green

## Context
`specs/T05-query-spec-validator.md` (Contract section), `src/core/evidence/SqliteEvidenceStore.java` (public API + schema).

## Handoff
