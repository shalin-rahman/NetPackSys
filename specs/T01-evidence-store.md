# T01 — Evidence store (SQLite, read-only access)
Status: DONE | Depends: T00 | RQ: 1,2 | Size: M

## Goal
A queryable store of packet evidence with a connection that physically cannot write.

## Scope
- Create: `src/core/evidence/PacketEvidence.java`, `src/core/evidence/SqliteEvidenceStore.java`
- Create tests: `src/tests/core/evidence/SqliteEvidenceStoreTest.java`
- Out of scope: importing logs (T02), query building (T06).

## Contract
```java
public record PacketEvidence(String captureId, long frameNo, Instant ts,
    String srcIp, String dstIp, Integer srcPort, Integer dstPort,
    String transport /* TCP|UDP|null */, String appProto /* HTTP|DNS|TLS|null */,
    int length, Double totalDelayMs, String info, Map<String,String> appFields) {}

public final class SqliteEvidenceStore implements AutoCloseable {
  public SqliteEvidenceStore(Path dbFile);          // creates schema if absent
  public void insertAll(List<PacketEvidence> rows); // one transaction
  public long count(String captureId);
  public Optional<Instant> latestTimestamp(String captureId);
  public Connection openReadOnly() throws SQLException; // mode=ro + PRAGMA query_only=ON
}
```
Schema (exact names — T06 compiles against them):
- `schema_version(version INTEGER)` = 1
- `packets(capture_id TEXT, frame_no INTEGER, ts_ms INTEGER, src_ip TEXT, dst_ip TEXT,
  src_port INTEGER, dst_port INTEGER, transport TEXT, app_proto TEXT, length INTEGER,
  total_delay_ms REAL, info TEXT, PRIMARY KEY(capture_id, frame_no))`
- `app_fields(capture_id TEXT, frame_no INTEGER, key TEXT, value TEXT)`
- Indexes: `packets(ts_ms)`, `packets(dst_port)`, `packets(src_ip)`.

## Acceptance tests — `SqliteEvidenceStoreTest` (use `@TempDir`)
1. Insert 3 rows → `count` = 3; a select returns identical field values (incl. nulls, appFields).
2. Inserting a duplicate `(capture_id, frame_no)` throws and leaves count unchanged (transaction rolled back).
3. `latestTimestamp` returns the max ts; empty capture → `Optional.empty()`.
4. `openReadOnly()`: `INSERT`, `UPDATE`, `DELETE`, `DROP TABLE`, `CREATE TABLE` each throw `SQLException`.
5. `openReadOnly()`: `SELECT` works.
6. Reopening the same file keeps data and `schema_version` = 1.

## Done when
- [x] `mvn -q test -Dtest=SqliteEvidenceStoreTest` green
- [x] `mvn -q test` green

## Context
`src/core/PacketContext.java` (field naming only), this spec.

## Handoff
- 2026-12-13: Implemented `core.evidence.PacketEvidence` (record, exact field order from Contract) and
  `core.evidence.SqliteEvidenceStore` in `src/core/evidence/`. Schema created with `CREATE TABLE IF NOT EXISTS`
  on construction; `schema_version` seeded to 1 only if empty, so reopening an existing file is a no-op there.
- `insertAll`: one transaction over both `packets` and `app_fields` via `setAutoCommit(false)` + manual
  `commit`/`rollback`; a duplicate PK throws on the `packets` insert and rolls back the whole batch, including
  any `app_fields` rows already inserted for earlier items in the same call.
- `openReadOnly()`: had to use `jdbc:sqlite:file:<abs path>?mode=ro` (the `file:` URI prefix, not plain
  `jdbc:sqlite:<path>?mode=ro`) for sqlite-jdbc to actually honor `mode=ro` — confirmed by test 4
  (INSERT/UPDATE/DELETE/DROP/CREATE all throw `SQLException`) plus `PRAGMA query_only=ON` set right after open.
- Tests: `SqliteEvidenceStoreTest` 6/6 (merged the spec's 6 cases 1:1, one test per case). Root `mvn test`:
  70/70 (baseline 64 + 6 new), 0 failures — no regressions.
- Deviations: none from Contract. `count`/`latestTimestamp` reuse the store's own write connection (not a
  fresh read-only one) since they're internal trusted calls, not the LLM-facing query path T06 will build.
- Open for T02/T06: `TabRowLogImporter` (T02) will call `insertAll` with however it maps log rows to
  `PacketEvidence`; `ReadOnlyExecutor` (T06) should use `openReadOnly()` exclusively, never the write connection.
