# T05 — `QuerySpec` + `QueryValidator` + `AccessPolicy`
Status: TODO | Depends: T00 | RQ: 1 | Size: M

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
- [ ] `mvn -q test -Dtest='QueryValidatorTest,AccessPolicyTest'` green
- [ ] `mvn -q test` green

## Context
This spec only.

## Handoff
