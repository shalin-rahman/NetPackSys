package core.evidence;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

public class SqliteEvidenceStoreTest {

    private PacketEvidence sample(String captureId, long frameNo, Instant ts, Map<String, String> appFields) {
        return new PacketEvidence(captureId, frameNo, ts, "10.0.0.1", "10.0.0.2", 1234, 80,
                "TCP", "HTTP", 512, 12.5, "GET /", appFields);
    }

    @Test
    public void insertAndCountAndSelectRoundTrips(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            Map<String, String> appFields = new LinkedHashMap<>();
            appFields.put("SNI", "example.com");
            PacketEvidence withFields = sample("cap1", 1, Instant.ofEpochMilli(1000), appFields);
            PacketEvidence withNulls = new PacketEvidence("cap1", 2, Instant.ofEpochMilli(2000),
                    "10.0.0.3", "10.0.0.4", null, null, null, null, 64, null, null, Map.of());
            PacketEvidence third = sample("cap1", 3, Instant.ofEpochMilli(3000), Map.of());

            store.insertAll(List.of(withFields, withNulls, third));

            assertEquals(3, store.count("cap1"));

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery(
                         "SELECT frame_no, ts_ms, src_ip, dst_ip, src_port, dst_port, transport, " +
                         "app_proto, length, total_delay_ms, info FROM packets " +
                         "WHERE capture_id='cap1' AND frame_no=1")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getLong("frame_no"));
                assertEquals(1000, rs.getLong("ts_ms"));
                assertEquals("10.0.0.1", rs.getString("src_ip"));
                assertEquals("10.0.0.2", rs.getString("dst_ip"));
                assertEquals(1234, rs.getInt("src_port"));
                assertEquals(80, rs.getInt("dst_port"));
                assertEquals("TCP", rs.getString("transport"));
                assertEquals("HTTP", rs.getString("app_proto"));
                assertEquals(512, rs.getInt("length"));
                assertEquals(12.5, rs.getDouble("total_delay_ms"), 0.0001);
                assertEquals("GET /", rs.getString("info"));
            }

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery(
                         "SELECT src_port, dst_port, transport, app_proto, total_delay_ms, info FROM packets " +
                         "WHERE capture_id='cap1' AND frame_no=2")) {
                assertTrue(rs.next());
                assertNull(rs.getObject("src_port"));
                assertNull(rs.getObject("dst_port"));
                assertNull(rs.getString("transport"));
                assertNull(rs.getString("app_proto"));
                assertNull(rs.getObject("total_delay_ms"));
                assertNull(rs.getString("info"));
            }

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery(
                         "SELECT key, value FROM app_fields WHERE capture_id='cap1' AND frame_no=1")) {
                assertTrue(rs.next());
                assertEquals("SNI", rs.getString("key"));
                assertEquals("example.com", rs.getString("value"));
                assertFalse(rs.next());
            }

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery(
                         "SELECT count(*) FROM app_fields WHERE capture_id='cap1' AND frame_no=2")) {
                assertTrue(rs.next());
                assertEquals(0, rs.getInt(1));
            }
        }
    }

    @Test
    public void duplicatePrimaryKeyRollsBackWholeInsert(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            PacketEvidence first = sample("cap1", 1, Instant.ofEpochMilli(1000), Map.of());
            store.insertAll(List.of(first));

            PacketEvidence duplicate = sample("cap1", 1, Instant.ofEpochMilli(5000), Map.of());
            PacketEvidence extra = sample("cap1", 2, Instant.ofEpochMilli(6000), Map.of());
            assertThrows(Exception.class, () -> store.insertAll(List.of(extra, duplicate)));

            assertEquals(1, store.count("cap1"));
        }
    }

    @Test
    public void latestTimestampReturnsMaxOrEmpty(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            assertEquals(Optional.empty(), store.latestTimestamp("empty-capture"));

            store.insertAll(List.of(
                    sample("cap1", 1, Instant.ofEpochMilli(1000), Map.of()),
                    sample("cap1", 2, Instant.ofEpochMilli(9000), Map.of()),
                    sample("cap1", 3, Instant.ofEpochMilli(4000), Map.of())
            ));

            assertEquals(Optional.of(Instant.ofEpochMilli(9000)), store.latestTimestamp("cap1"));
        }
    }

    @Test
    public void readOnlyConnectionRejectsWrites(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(sample("cap1", 1, Instant.ofEpochMilli(1000), Map.of())));

            try (Connection c = store.openReadOnly(); Statement s = c.createStatement()) {
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("INSERT INTO packets(capture_id, frame_no, ts_ms) VALUES ('cap1', 99, 1)"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("UPDATE packets SET length=1 WHERE capture_id='cap1'"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("DELETE FROM packets WHERE capture_id='cap1'"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("DROP TABLE packets"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("CREATE TABLE evil(x INTEGER)"));
            }
        }
    }

    @Test
    public void readOnlyConnectionAllowsSelect(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(sample("cap1", 1, Instant.ofEpochMilli(1000), Map.of())));

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT count(*) FROM packets")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
            }
        }
    }

    @Test
    public void reopeningSameFileKeepsDataAndSchemaVersion(@TempDir Path dir) throws Exception {
        Path dbFile = dir.resolve("evidence.db");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dbFile)) {
            store.insertAll(List.of(sample("cap1", 1, Instant.ofEpochMilli(1000), Map.of())));
        }

        try (SqliteEvidenceStore reopened = new SqliteEvidenceStore(dbFile)) {
            assertEquals(1, reopened.count("cap1"));

            try (Connection c = reopened.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery("SELECT version FROM schema_version")) {
                assertTrue(rs.next());
                assertEquals(1, rs.getInt(1));
                assertFalse(rs.next());
            }
        }
    }
}
