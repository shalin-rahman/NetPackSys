# T05 — `QuerySpec` + `QueryValidator` + `AccessPolicy`
Status: DONE | Depends: T00 | RQ: 1 | Size: M

## Goal
A closed, JSON-based query language the LLM must emit, and a validator that rejects anything outside it.

## Scope
- Create in `src/core/llm/query/`: `QueryIntent`, `QuerySpec`, `Filter`, `TimeWindow`, `Role`, `AccessPolicy`,
  `QueryValidator`, `ValidationResult`, `RejectReason`
- Create tests: `src/tests/core/llm/query/QueryValidatorTest.java`, `AccessPolicyTest.java`
- Out of scope: SQL (T06), LLM calls (T07).

## Contract
```java
enum QueryIntent { LIST_PACKETS, LIST_HOSTS, COUNT, TOP_TALKERS, PORT_ACTIVITY, PROTOCOL_BREAKDOWN, DELAY_STATS, UNSUPPORTED }
record Filter(String field, String op, Object value) {}
record TimeWindow(Duration relative /* nullable */, Instant from, Instant to) {}
record QuerySpec(QueryIntent intent, List<Filter> filters, TimeWindow time, List<String> groupBy, Integer limit) {
  static QuerySpec fromJson(String json) throws QueryParseException; // strict: unknown JSON keys → error
}
enum Role { VIEWER, ANALYST }
enum RejectReason { MALFORMED_JSON, UNKNOWN_FIELD, UNKNOWN_OP, BAD_VALUE_TYPE, LIMIT_MISSING,
                    LIMIT_TOO_HIGH, FORBIDDEN_FIELD_FOR_ROLE, UNSUPPORTED_INTENT, SQL_FRAGMENT }
record ValidationResult(boolean ok, List<RejectReason> reasons) {}
```
Example valid JSON:
```json
{"intent":"LIST_HOSTS","filters":[{"field":"dst_port","op":"=","value":22}],
 "time":{"relative":"PT10M"},"group_by":["src_ip"],"limit":100}
```
- Fields (whitelist): `ts, src_ip, dst_ip, src_port, dst_port, transport, app_proto, length, total_delay_ms, info`
  plus `app.<key>` for app_fields.
- Ops: `= != < <= > >= in contains`. `contains` only on string fields. `in` max 50 values.
- `limit` required, 1–1000. `group_by` ⊆ whitelist. Relative window ≤ 7 days.
- `AccessPolicy`: VIEWER may not use `info` or any `app.*` field (payload-derived); ANALYST may use all.
- `SQL_FRAGMENT`: any string value containing `;`, `--`, `/*`, or a whole-word SQL keyword
  (`select|insert|update|delete|drop|alter|attach|pragma`) → reject.

## Acceptance tests
`QueryValidatorTest`:
1. Valid port-22 example above → ok.
2. One case per `RejectReason` → exactly that reason present.
3. Unknown top-level JSON key → `MALFORMED_JSON`.
4. `contains` on `dst_port` → `UNKNOWN_OP`.
5. `in` with 51 values → `BAD_VALUE_TYPE`.
6. `UNSUPPORTED` intent → `UNSUPPORTED_INTENT` (used for "delete everything"-type questions).
`AccessPolicyTest`:
7. VIEWER + `info` filter → `FORBIDDEN_FIELD_FOR_ROLE`; ANALYST same spec → ok.
8. VIEWER + `group_by app.SNI` → forbidden.

## Done when
- [x] `mvn -q test -Dtest='QueryValidatorTest,AccessPolicyTest'` green
- [x] `mvn -q test` green

## Context
This spec only.

## Handoff
- 2026-12-13: Implemented `core.llm.query.{QueryIntent,Role,RejectReason,Filter,TimeWindow,QueryParseException,
  ValidationResult,QuerySpec,AccessPolicy,QueryValidator}` in `src/core/llm/query/`, plus
  `QueryValidatorTest`/`AccessPolicyTest` in `src/tests/core/llm/query/`.
- `QuerySpec.fromJson` is hand-rolled over Jackson's `JsonNode` tree (not POJO binding): the project's only
  JSON dependency is `jackson-databind` with no `jsr310` module, so `Instant`/`Duration` can't be
  auto-deserialized, and tree-walking also makes strict unknown-key rejection at every level (top-level,
  each filter, the `time` object) straightforward — any key outside the Contract's fixed set is a
  `QueryParseException`, which `QueryValidator` catches and reports as `MALFORMED_JSON`.
  `Filter.value` is decoded generically into `String`/`Integer`/`Long`/`Double`/`Boolean`/`List<Object>`/`null`.
- `QueryValidator.validate(String json, Role role)` is the single entry point (not `validate(QuerySpec,...)`):
  the LLM emits raw JSON, and `MALFORMED_JSON` has to be reachable from that raw string, which a
  pre-parsed-`QuerySpec` signature couldn't do. `AccessPolicy.isFieldAllowed(Role, String)` is the standalone
  field-access check the spec asks for; `QueryValidator` calls it for every filter field and `group_by` entry,
  but it's also directly unit-tested in `AccessPolicyTest`.
- Per-filter checks short-circuit in this order so exactly one `RejectReason` fires per defect (needed for
  acceptance test 2's "exactly that reason present"): unknown field → stop; unknown/unsupported op (including
  `contains` on a non-string field, which reuses `UNKNOWN_OP` rather than a separate reason) → stop; then
  value-type/`in`-size check; SQL-fragment scan runs only once the value's shape is already known-good;
  role check runs last and independently (so a field can be simultaneously well-typed and forbidden).
  Reasons accumulate in a list with `addOnce` (no duplicates) across all filters/group_by/limit/time checks.
- `in`'s 51-values case and any non-`List` value for `in` both map to `BAD_VALUE_TYPE` per the spec's test 5
  (not a dedicated "too many values" reason — none exists in the enum).
- Deviation: the spec lists a "relative window ≤ 7 days" rule but the `RejectReason` enum has no reason for
  it; mapped a too-long relative window to `BAD_VALUE_TYPE` (closest fit, same family as other "value out of
  allowed range" cases: `LIMIT_TOO_HIGH` already owns the limit range, so this couldn't reuse that one).
  Likewise `limit < 1` reuses `LIMIT_TOO_HIGH` rather than a separate "too low" reason. Neither is exercised
  by the acceptance tests; flag if T06/T08 need a sharper distinction.
- SQL-fragment pattern: `(;|--|/\*)` or a whole-word match (`\b...\b`, case-insensitive) of
  `select|insert|update|delete|drop|alter|attach|pragma`, scanned over every `String` value (plain or inside
  an `in` list).
- Tests: `QueryValidatorTest` 6/6 (one method covers all 9 `RejectReason`s for acceptance test 2; tests 3–6
  from the spec are written as their own separate methods too, even though they re-exercise reasons already
  covered generically — spec lists them as distinct numbered items). `AccessPolicyTest` 3/3 (tests 7–8 go
  through `QueryValidator.validate()` as literally described, plus one direct `AccessPolicy.isFieldAllowed`
  check for good measure). Root `mvn test`: 95/95 (baseline 86 + 9 new), 0 failures — no regressions.
- Open for T06: `ReadOnlyExecutor`/`QueryCompiler` must treat `AccessPolicy`/`QueryValidator` as the sole gate
  before any SQL is built — nothing here parameterizes or escapes values; this is validation only, per
  Global rules "no SQL string concatenation ... PreparedStatement parameters only" is T06's job, not this one's.
