# T06d — VIEWER role: keep payload-derived columns out of query results
Status: DONE | Depends: T06 | RQ: 1 | Size: S

## Goal
A VIEWER-role query never returns `info` or any `app.*` value, even when the query has no filter on those
fields.

## Motivation
Raised 2026-12-14 by a whole-codebase code review (finding 4, confirmed against the code the same day).
`AccessPolicy` denies VIEWER the payload-derived fields (`info`, `app.*`), but it is only consulted for
**filters and group_by**. `QueryCompiler.buildSelect` always projects `p.info` for `LIST_PACKETS`, and
`compile` re-validates as `Role.ANALYST` whatever the caller's role. So with VIEWER selected, "list the last 10
packets" → `{intent: LIST_PACKETS, limit: 10}` passes validation, and the result rows and the evidence bundle
sent to the LLM contain `info` values such as `GET /login?token=…`, DNS names and TLS SNI. That is exactly
the data the role is meant to deny.

## Scope
- Modify: `src/core/llm/query/QueryCompiler.java`, `src/core/llm/query/NlQueryService.java` (pass the role through)
- Modify tests: `src/tests/core/llm/query/QueryCompilerTest.java`, `NlQueryServiceTest` (add cases)
- Check (read only) the other `compile` callers (ui-fx `StatsPresenter`, eval harnesses) and update their calls.
  They stay ANALYST-equivalent unless they carry a role.
- Out of scope: changing `AccessPolicy`'s field list, and the T13 Viewer-rejection discrepancy against the live
  model (a separate decision recorded in T13's Handoff).

## Contract
- `QueryCompiler.compile(QuerySpec validated, String captureId, Instant anchor, Role role)`: re-validates with
  `role`, not `ANALYST`. The old 3-arg overload is removed (update the callers). If removing it breaks too many
  callers, keep it delegating with `Role.ANALYST` and record that in the Handoff.
- For `Role.VIEWER`, `LIST_PACKETS` projects every column it projects today except `p.info`. Do not drop the
  column; return it as `NULL AS info`, so row shape and column names don't change for the UI or
  `EvidenceBundle`.
- `LIST_HOSTS` with an `app.*` group_by is already rejected for VIEWER by `AccessPolicy`. Keep it that way and
  add a test that proves it.
- `NlQueryService.ask(question, role, captureId)` passes its `role` to `compile`.

## Acceptance tests
`QueryCompilerTest`:
1. `LIST_PACKETS` compiled for VIEWER → the SQL doesn't select `p.info`, and executing it on a store whose row
   has `info="GET /secret"` returns `info` null.
2. The same spec compiled for ANALYST → `info` equals `"GET /secret"` (no regression).
3. VIEWER + `LIST_HOSTS` with `group_by:["app.SNI"]` → rejected (`IllegalArgumentException` from re-validation).

`NlQueryServiceTest`:

4. A `ScriptedLlmClient` returns `{intent:LIST_PACKETS, limit:5}`, called with `Role.VIEWER` → no result row has
   a non-null `info`.

## Done when
- [ ] `bash tools/mvn.sh -q test -Dtest='QueryCompilerTest,NlQueryServiceTest'` green
- [ ] `bash tools/mvn.sh -q test` green; ui-fx `mvn -q test` green after `install -DskipTests` (caller signature change)

## Context
- `src/core/llm/query/QueryCompiler.java`, `src/core/llm/query/AccessPolicy.java`, `src/core/llm/query/NlQueryService.java`
- `src/tests/core/llm/query/QueryCompilerTest.java`, `src/tests/core/llm/query/NlQueryServiceTest.java`
- grep `\.compile(` across `src/` for the callers

## Handoff
- 2026-12-15 DONE. `QueryCompiler.compile(spec, captureId, anchor, Role)` re-validates with the caller's role; the 3-arg
  overload is removed. Callers updated: `NlQueryService` (passes `ask`'s role), ui-fx `StatsPresenter` (its `ROLE`
  constant), `QueryCompilerTest`/`ReadOnlyExecutorTest` (`Role.ANALYST`). Eval harnesses don't call `compile` directly.
- VIEWER `LIST_PACKETS` selects `NULL AS info` (via `AccessPolicy.isFieldAllowed`), so columns/row shape are unchanged.
- Tests: QueryCompilerTest +3 (VIEWER info null, ANALYST unchanged, VIEWER app.SNI group_by rejected), NlQueryServiceTest +1.
  Root `mvn test` 224 green; ui-fx `mvn test` 170 green after `install -DskipTests`. No new warnings.
- Follow-up: none. The VIEWER `info`-null column could show as blank in the Ask panel, which is the intended behaviour.
