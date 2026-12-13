package core.evidence;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public final class SqliteEvidenceStore implements AutoCloseable {

    private static final int SCHEMA_VERSION = 1;

    private final Path dbFile;
    private final Connection writeConnection;

    public SqliteEvidenceStore(Path dbFile) throws SQLException {
        this.dbFile = dbFile;
        this.writeConnection = DriverManager.getConnection(jdbcUrl(dbFile));
        createSchemaIfAbsent();
    }

    private static String jdbcUrl(Path dbFile) {
        return "jdbc:sqlite:" + dbFile.toAbsolutePath();
    }

    private void createSchemaIfAbsent() throws SQLException {
        try (Statement s = writeConnection.createStatement()) {
            s.execute("CREATE TABLE IF NOT EXISTS schema_version(version INTEGER)");
            s.execute("CREATE TABLE IF NOT EXISTS packets(" +
                    "capture_id TEXT, frame_no INTEGER, ts_ms INTEGER, src_ip TEXT, dst_ip TEXT, " +
                    "src_port INTEGER, dst_port INTEGER, transport TEXT, app_proto TEXT, length INTEGER, " +
                    "total_delay_ms REAL, info TEXT, PRIMARY KEY(capture_id, frame_no))");
            s.execute("CREATE TABLE IF NOT EXISTS app_fields(" +
                    "capture_id TEXT, frame_no INTEGER, key TEXT, value TEXT)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_packets_ts_ms ON packets(ts_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_packets_dst_port ON packets(dst_port)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_packets_src_ip ON packets(src_ip)");

            try (ResultSet rs = s.executeQuery("SELECT count(*) FROM schema_version")) {
                rs.next();
                if (rs.getInt(1) == 0) {
                    s.execute("INSERT INTO schema_version(version) VALUES (" + SCHEMA_VERSION + ")");
                }
            }
        }
    }

    public void insertAll(List<PacketEvidence> rows) throws SQLException {
        writeConnection.setAutoCommit(false);
        try {
            try (PreparedStatement packetStmt = writeConnection.prepareStatement(
                    "INSERT INTO packets(capture_id, frame_no, ts_ms, src_ip, dst_ip, src_port, dst_port, " +
                    "transport, app_proto, length, total_delay_ms, info) VALUES (?,?,?,?,?,?,?,?,?,?,?,?)");
                 PreparedStatement fieldStmt = writeConnection.prepareStatement(
                    "INSERT INTO app_fields(capture_id, frame_no, key, value) VALUES (?,?,?,?)")) {

                for (PacketEvidence row : rows) {
                    packetStmt.setString(1, row.captureId());
                    packetStmt.setLong(2, row.frameNo());
                    packetStmt.setLong(3, row.ts().toEpochMilli());
                    packetStmt.setString(4, row.srcIp());
                    packetStmt.setString(5, row.dstIp());
                    setNullableInt(packetStmt, 6, row.srcPort());
                    setNullableInt(packetStmt, 7, row.dstPort());
                    packetStmt.setString(8, row.transport());
                    packetStmt.setString(9, row.appProto());
                    packetStmt.setInt(10, row.length());
                    setNullableDouble(packetStmt, 11, row.totalDelayMs());
                    packetStmt.setString(12, row.info());
                    packetStmt.executeUpdate();

                    if (row.appFields() != null) {
                        for (Map.Entry<String, String> entry : row.appFields().entrySet()) {
                            fieldStmt.setString(1, row.captureId());
                            fieldStmt.setLong(2, row.frameNo());
                            fieldStmt.setString(3, entry.getKey());
                            fieldStmt.setString(4, entry.getValue());
                            fieldStmt.executeUpdate();
                        }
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

    private static void setNullableInt(PreparedStatement stmt, int index, Integer value) throws SQLException {
        if (value == null) {
            stmt.setNull(index, java.sql.Types.INTEGER);
        } else {
            stmt.setInt(index, value);
        }
    }

    private static void setNullableDouble(PreparedStatement stmt, int index, Double value) throws SQLException {
        if (value == null) {
            stmt.setNull(index, java.sql.Types.REAL);
        } else {
            stmt.setDouble(index, value);
        }
    }

    public long count(String captureId) throws SQLException {
        try (PreparedStatement stmt = writeConnection.prepareStatement(
                "SELECT count(*) FROM packets WHERE capture_id = ?")) {
            stmt.setString(1, captureId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    public Optional<Instant> latestTimestamp(String captureId) throws SQLException {
        try (PreparedStatement stmt = writeConnection.prepareStatement(
                "SELECT max(ts_ms) FROM packets WHERE capture_id = ?")) {
            stmt.setString(1, captureId);
            try (ResultSet rs = stmt.executeQuery()) {
                rs.next();
                long maxMs = rs.getLong(1);
                if (rs.wasNull()) {
                    return Optional.empty();
                }
                return Optional.of(Instant.ofEpochMilli(maxMs));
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
