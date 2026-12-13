# T01 — Evidence store (SQLite, read-only access)
Status: TODO | Depends: T00 | RQ: 1,2 | Size: M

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
- [ ] `mvn -q test -Dtest=SqliteEvidenceStoreTest` green
- [ ] `mvn -q test` green

## Context
`src/core/PacketContext.java` (field naming only), this spec.

## Handoff
