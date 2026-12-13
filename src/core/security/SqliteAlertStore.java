package core.security;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.util.List;

public final class SqliteAlertStore implements AutoCloseable {

    private final Path dbFile;
    private final Connection writeConnection;

    public SqliteAlertStore(Path dbFile) throws SQLException {
        this.dbFile = dbFile;
        this.writeConnection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toAbsolutePath());
        createSchemaIfAbsent();
    }

    private void createSchemaIfAbsent() throws SQLException {
        try (Statement s = writeConnection.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS alerts(" +
                    "capture_id TEXT, alert_id TEXT, type TEXT, detected_at_ms INTEGER, source_ip TEXT, " +
                    "target_ip TEXT, observed_fact TEXT, explanation TEXT, confidence REAL, " +
                    "PRIMARY KEY(capture_id, alert_id))");
            s.execute("CREATE TABLE IF NOT EXISTS alert_evidence(" +
                    "capture_id TEXT, alert_id TEXT, frame_no INTEGER)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_alerts_detected_at_ms ON alerts(detected_at_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_alerts_type ON alerts(type)");
        }
    }

    public void insertAll(String captureId, List<SecurityAlert> alerts) throws SQLException {
        writeConnection.setAutoCommit(false);
        try {
            try (PreparedStatement alertStmt = writeConnection.prepareStatement(
                    "INSERT INTO alerts(capture_id, alert_id, type, detected_at_ms, source_ip, target_ip, " +
                            "observed_fact, explanation, confidence) VALUES (?,?,?,?,?,?,?,?,?)");
                 PreparedStatement evidenceStmt = writeConnection.prepareStatement(
                    "INSERT INTO alert_evidence(capture_id, alert_id, frame_no) VALUES (?,?,?)")) {

                for (SecurityAlert alert : alerts) {
                    alertStmt.setString(1, captureId);
                    alertStmt.setString(2, alert.alertId());
                    alertStmt.setString(3, alert.type().name());
                    alertStmt.setLong(4, alert.detectedAt().toEpochMilli());
                    alertStmt.setString(5, alert.sourceIp());
                    if (alert.targetIp() == null) {
                        alertStmt.setNull(6, Types.VARCHAR);
                    } else {
                        alertStmt.setString(6, alert.targetIp());
                    }
                    alertStmt.setString(7, alert.observedFact());
                    alertStmt.setString(8, alert.explanation());
                    alertStmt.setDouble(9, alert.confidence());
                    alertStmt.executeUpdate();

                    for (Long frameNo : alert.evidenceFrameNos()) {
                        evidenceStmt.setString(1, captureId);
                        evidenceStmt.setString(2, alert.alertId());
                        evidenceStmt.setLong(3, frameNo);
                        evidenceStmt.executeUpdate();
                    }
                }
            }
            writeConnection.commit();
        } catch (SQLException e) {
            writeConnection.rollback();
            throw e;
        } finally {
            writeConnection.setAutoCommit(true);
        }
    }

    public long count(String captureId) throws SQLException {
        try (PreparedStatement stmt = writeConnection.prepareStatement(
                "SELECT count(*) FROM alerts WHERE capture_id = ?")) {
            stmt.setString(1, captureId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public Connection openReadOnly() throws SQLException {
        String url = "jdbc:sqlite:file:" + dbFile.toAbsolutePath() + "?mode=ro";
        Connection c = DriverManager.getConnection(url);
        try (Statement s = c.createStatement()) {
            s.execute("PRAGMA query_only=ON");
        }
        return c;
    }

    @Override
    public void close() throws SQLException {
        writeConnection.close();
    }
}
