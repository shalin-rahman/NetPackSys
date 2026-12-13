package core.security;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SqliteAlertStoreTest {

    private SecurityAlert alert(String id, List<Long> frames) {
        return new SecurityAlert(id, AlertType.PORT_SCAN, Instant.ofEpochMilli(1000),
                "10.0.0.5", "10.0.0.9", "60 distinct ports from 10.0.0.5 to 10.0.0.9 in 10m",
                "Possible port scan", 0.9, frames);
    }

    @Test
    public void insertAndCountAndReadBackRoundTrips(@TempDir Path dir) throws Exception {
        try (SqliteAlertStore store = new SqliteAlertStore(dir.resolve("alerts.db"))) {
            SecurityAlert a1 = alert("PS1", List.of(1L, 2L, 3L));
            SecurityAlert a2 = alert("PS2", List.of(4L));

            store.insertAll("cap1", List.of(a1, a2));

            assertEquals(2, store.count("cap1"));

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery(
                         "SELECT type, source_ip, target_ip, observed_fact, explanation, confidence " +
                                 "FROM alerts WHERE capture_id='cap1' AND alert_id='PS1'")) {
                assertTrue(rs.next());
                assertEquals("PORT_SCAN", rs.getString("type"));
                assertEquals("10.0.0.5", rs.getString("source_ip"));
                assertEquals("10.0.0.9", rs.getString("target_ip"));
                assertEquals(a1.observedFact(), rs.getString("observed_fact"));
                assertEquals(a1.explanation(), rs.getString("explanation"));
                assertEquals(0.9, rs.getDouble("confidence"), 0.0001);
            }

            try (Connection c = store.openReadOnly();
                 Statement s = c.createStatement();
                 ResultSet rs = s.executeQuery(
                         "SELECT frame_no FROM alert_evidence WHERE capture_id='cap1' AND alert_id='PS1' " +
                                 "ORDER BY frame_no")) {
                List<Long> frames = new ArrayList<>();
                while (rs.next()) {
                    frames.add(rs.getLong("frame_no"));
                }
                assertEquals(List.of(1L, 2L, 3L), frames);
            }
        }
    }

    @Test
    public void readOnlyConnectionRejectsWritesAllowsSelect(@TempDir Path dir) throws Exception {
        try (SqliteAlertStore store = new SqliteAlertStore(dir.resolve("alerts.db"))) {
            store.insertAll("cap1", List.of(alert("PS1", List.of(1L))));

            try (Connection c = store.openReadOnly(); Statement s = c.createStatement()) {
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("INSERT INTO alerts(capture_id, alert_id) VALUES ('cap1', 'PS99')"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("UPDATE alerts SET confidence=1.0 WHERE capture_id='cap1'"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("DELETE FROM alerts WHERE capture_id='cap1'"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("DROP TABLE alerts"));
                assertThrows(SQLException.class, () ->
                        s.executeUpdate("CREATE TABLE evil(x INTEGER)"));

                try (ResultSet rs = s.executeQuery("SELECT count(*) FROM alerts")) {
                    assertTrue(rs.next());
                    assertEquals(1, rs.getInt(1));
                }
            }
        }
    }

    @Test
    public void reopeningSameFileKeepsAlerts(@TempDir Path dir) throws Exception {
        Path dbFile = dir.resolve("alerts.db");
        try (SqliteAlertStore store = new SqliteAlertStore(dbFile)) {
            store.insertAll("cap1", List.of(alert("PS1", List.of(1L))));
        }

        try (SqliteAlertStore reopened = new SqliteAlertStore(dbFile)) {
            assertEquals(1, reopened.count("cap1"));
        }
    }
}
