package core.monitor;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * T26: monitor metrics in one SQLite file (WAL mode, PreparedStatement only). {@link #purgeOlderThan} is the log
 * rotation: it deletes rows past the retention window and returns the space with an incremental vacuum. One
 * connection, shared by the scheduler thread and report generation, so every method is synchronized.
 */
public final class SqliteMonitorStore implements AutoCloseable {

    /** One target's ICMP result in one round. */
    public record SampleRow(Instant ts, boolean gateway, String target, int sent, int lost, double avgMs,
                            double maxMs, double jitterMs) {
    }

    /** A path snapshot taken when an event opened. */
    public record PathSnapshot(String eventId, Instant ts, String target, List<PathSnapshotter.HopStat> hops) {
    }

    public record DnsStat(String resolver, long queries, long failures, double avgMs) {
    }

    public record HttpsStat(long requests, long failures, double avgConnectMs, double avgTlsMs, double avgFirstByteMs) {
    }

    private final Connection connection;

    public SqliteMonitorStore(Path dbFile) throws SQLException {
        Path parent = dbFile.toAbsolutePath().getParent();
        if (parent != null) {
            try {
                Files.createDirectories(parent);
            } catch (IOException e) {
                throw new SQLException("cannot create the monitor database folder", e);
            }
        }
        this.connection = DriverManager.getConnection("jdbc:sqlite:" + dbFile.toAbsolutePath());
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA auto_vacuum=INCREMENTAL");   // takes effect on a new file only
            s.execute("PRAGMA journal_mode=WAL");
            s.execute("CREATE TABLE IF NOT EXISTS rounds(ts_ms INTEGER PRIMARY KEY, gateway TEXT)");
            s.execute("CREATE TABLE IF NOT EXISTS target_samples(ts_ms INTEGER, is_gateway INTEGER, target TEXT, "
                    + "address TEXT, sent INTEGER, lost INTEGER, min_ms REAL, avg_ms REAL, max_ms REAL, "
                    + "jitter_ms REAL, tcp_ms REAL)");
            s.execute("CREATE TABLE IF NOT EXISTS dns_samples(ts_ms INTEGER, resolver TEXT, name TEXT, ok INTEGER, ms REAL)");
            s.execute("CREATE TABLE IF NOT EXISTS https_samples(ts_ms INTEGER, url TEXT, ok INTEGER, connect_ms REAL, "
                    + "tls_ms REAL, first_byte_ms REAL)");
            s.execute("CREATE TABLE IF NOT EXISTS speed_tests(ts_ms INTEGER, down_mbps REAL, up_mbps REAL, "
                    + "unloaded_ms REAL, loaded_ms REAL, down_bytes INTEGER, up_bytes INTEGER)");
            s.execute("CREATE TABLE IF NOT EXISTS events(event_id TEXT PRIMARY KEY, kind TEXT, scope TEXT, target TEXT, "
                    + "started_ms INTEGER, ended_ms INTEGER, worst REAL, detail TEXT)");
            s.execute("CREATE TABLE IF NOT EXISTS path_hops(event_id TEXT, ts_ms INTEGER, target TEXT, hop INTEGER, "
                    + "ip TEXT, sent INTEGER, lost INTEGER, avg_ms REAL)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_target_samples_ts ON target_samples(ts_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_dns_samples_ts ON dns_samples(ts_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_https_samples_ts ON https_samples(ts_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_speed_tests_ts ON speed_tests(ts_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_events_started ON events(started_ms)");
            s.execute("CREATE INDEX IF NOT EXISTS idx_path_hops_ts ON path_hops(ts_ms)");
        } catch (SQLException e) {
            connection.close();
            throw e;
        }
    }

    public synchronized void insertRound(ProbeRound round) throws SQLException {
        long ts = round.ts().toEpochMilli();
        connection.setAutoCommit(false);
        try {
            try (PreparedStatement r = connection.prepareStatement("INSERT OR REPLACE INTO rounds(ts_ms, gateway) VALUES (?,?)");
                 PreparedStatement t = connection.prepareStatement("INSERT INTO target_samples(ts_ms, is_gateway, target, "
                         + "address, sent, lost, min_ms, avg_ms, max_ms, jitter_ms, tcp_ms) VALUES (?,?,?,?,?,?,?,?,?,?,?)");
                 PreparedStatement d = connection.prepareStatement(
                         "INSERT INTO dns_samples(ts_ms, resolver, name, ok, ms) VALUES (?,?,?,?,?)");
                 PreparedStatement h = connection.prepareStatement("INSERT INTO https_samples(ts_ms, url, ok, connect_ms, "
                         + "tls_ms, first_byte_ms) VALUES (?,?,?,?,?,?)")) {
                r.setLong(1, ts);
                setText(r, 2, round.gateway() == null ? null : round.gateway().target());
                r.executeUpdate();
                if (round.gateway() != null) {
                    insertSample(t, ts, true, round.gateway());
                }
                for (ProbeRound.TargetSample s : round.targets()) {
                    insertSample(t, ts, false, s);
                }
                for (ProbeRound.DnsSample s : round.dns()) {
                    d.setLong(1, ts);
                    d.setString(2, s.resolver());
                    d.setString(3, s.name());
                    d.setInt(4, s.ok() ? 1 : 0);
                    setReal(d, 5, s.ms());
                    d.executeUpdate();
                }
                if (round.https() != null) {
                    h.setLong(1, ts);
                    h.setString(2, round.https().url());
                    h.setInt(3, round.https().ok() ? 1 : 0);
                    setReal(h, 4, round.https().connectMs());
                    setReal(h, 5, round.https().tlsMs());
                    setReal(h, 6, round.https().firstByteMs());
                    h.executeUpdate();
                }
            }
            connection.commit();
        } catch (SQLException e) {
            connection.rollback();
            throw e;
        } finally {
            connection.setAutoCommit(true);
        }
    }

    private static void insertSample(PreparedStatement t, long ts, boolean gateway, ProbeRound.TargetSample s)
            throws SQLException {
        t.setLong(1, ts);
        t.setInt(2, gateway ? 1 : 0);
        t.setString(3, s.target());
        t.setString(4, s.address());
        t.setInt(5, s.sent());
        t.setInt(6, s.lost());
        setReal(t, 7, s.minMs());
        setReal(t, 8, s.avgMs());
        setReal(t, 9, s.maxMs());
        setReal(t, 10, s.jitterMs());
        setReal(t, 11, s.tcpMs());
        t.executeUpdate();
    }

    /** Inserts the event, or updates it (worst value, end) when its id is already stored. */
    public synchronized void upsertEvent(MonitorEvent e) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT INTO events(event_id, kind, scope, target, "
                + "started_ms, ended_ms, worst, detail) VALUES (?,?,?,?,?,?,?,?) ON CONFLICT(event_id) DO UPDATE SET "
                + "ended_ms=excluded.ended_ms, worst=excluded.worst, detail=excluded.detail")) {
            p.setString(1, e.id());
            p.setString(2, e.kind().name());
            p.setString(3, e.scope().name());
            p.setString(4, e.target());
            p.setLong(5, e.startedAt().toEpochMilli());
            if (e.endedAt() == null) {
                p.setNull(6, Types.INTEGER);
            } else {
                p.setLong(6, e.endedAt().toEpochMilli());
            }
            setReal(p, 7, e.worst());
            p.setString(8, e.detail());
            p.executeUpdate();
        }
    }

    public synchronized void insertSnapshot(PathSnapshot snapshot) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT INTO path_hops(event_id, ts_ms, target, hop, ip, "
                + "sent, lost, avg_ms) VALUES (?,?,?,?,?,?,?,?)")) {
            for (PathSnapshotter.HopStat hop : snapshot.hops()) {
                p.setString(1, snapshot.eventId());
                p.setLong(2, snapshot.ts().toEpochMilli());
                p.setString(3, snapshot.target());
                p.setInt(4, hop.hop());
                setText(p, 5, hop.ip());
                p.setInt(6, hop.sent());
                p.setInt(7, hop.lost());
                setReal(p, 8, hop.avgMs());
                p.executeUpdate();
            }
        }
    }

    public synchronized void insertSpeed(SpeedTester.SpeedResult r) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("INSERT INTO speed_tests(ts_ms, down_mbps, up_mbps, "
                + "unloaded_ms, loaded_ms, down_bytes, up_bytes) VALUES (?,?,?,?,?,?,?)")) {
            p.setLong(1, r.ts().toEpochMilli());
            setReal(p, 2, r.downMbps());
            setReal(p, 3, r.upMbps());
            setReal(p, 4, r.unloadedMs());
            setReal(p, 5, r.loadedMs());
            p.setLong(6, r.downBytes());
            p.setLong(7, r.upBytes());
            p.executeUpdate();
        }
    }

    /** Events left open by an earlier run that ended without closing them are closed at that run's last round. */
    public synchronized int closeDangling() throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("UPDATE events SET ended_ms = max(started_ms, "
                + "coalesce((SELECT max(ts_ms) FROM rounds), started_ms)) WHERE ended_ms IS NULL")) {
            return p.executeUpdate();
        }
    }

    /** Deletes everything recorded before {@code cutoff} (events: those that ended before it); returns rows deleted. */
    public synchronized int purgeOlderThan(Instant cutoff) throws SQLException {
        long ms = cutoff.toEpochMilli();
        int deleted = 0;
        for (String sql : List.of("DELETE FROM rounds WHERE ts_ms < ?", "DELETE FROM target_samples WHERE ts_ms < ?",
                "DELETE FROM dns_samples WHERE ts_ms < ?", "DELETE FROM https_samples WHERE ts_ms < ?",
                "DELETE FROM speed_tests WHERE ts_ms < ?", "DELETE FROM path_hops WHERE ts_ms < ?",
                "DELETE FROM events WHERE ended_ms IS NOT NULL AND ended_ms < ?")) {
            try (PreparedStatement p = connection.prepareStatement(sql)) {
                p.setLong(1, ms);
                deleted += p.executeUpdate();
            }
        }
        try (Statement s = connection.createStatement()) {
            s.execute("PRAGMA incremental_vacuum");
        }
        return deleted;
    }

    // ---------------------------------------------------------------- reads for the report, window [from, to)

    public synchronized long roundCount(Instant from, Instant to) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT count(*) FROM rounds WHERE ts_ms >= ? AND ts_ms < ?")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    /** The gateway most often probed in the window, or null. */
    public synchronized String gateway(Instant from, Instant to) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT gateway FROM rounds WHERE ts_ms >= ? AND ts_ms < ? "
                + "AND gateway IS NOT NULL GROUP BY gateway ORDER BY count(*) DESC LIMIT 1")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                return rs.next() ? rs.getString(1) : null;
            }
        }
    }

    public synchronized List<SampleRow> samples(Instant from, Instant to) throws SQLException {
        List<SampleRow> out = new ArrayList<>();
        try (PreparedStatement p = connection.prepareStatement("SELECT ts_ms, is_gateway, target, sent, lost, avg_ms, "
                + "max_ms, jitter_ms FROM target_samples WHERE ts_ms >= ? AND ts_ms < ? ORDER BY ts_ms")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    out.add(new SampleRow(Instant.ofEpochMilli(rs.getLong(1)), rs.getInt(2) == 1, rs.getString(3),
                            rs.getInt(4), rs.getInt(5), real(rs, 6), real(rs, 7), real(rs, 8)));
                }
            }
        }
        return out;
    }

    /** Events that overlap the window: started before {@code to} and not ended before {@code from}. */
    public synchronized List<MonitorEvent> events(Instant from, Instant to) throws SQLException {
        List<MonitorEvent> out = new ArrayList<>();
        try (PreparedStatement p = connection.prepareStatement("SELECT event_id, kind, scope, target, started_ms, ended_ms, "
                + "worst, detail FROM events WHERE started_ms < ? AND (ended_ms IS NULL OR ended_ms >= ?) "
                + "ORDER BY started_ms")) {
            p.setLong(1, to.toEpochMilli());
            p.setLong(2, from.toEpochMilli());
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    long ended = rs.getLong(6);
                    Instant endedAt = rs.wasNull() ? null : Instant.ofEpochMilli(ended);
                    out.add(new MonitorEvent(rs.getString(1), MonitorEvent.Kind.valueOf(rs.getString(2)),
                            MonitorEvent.Scope.valueOf(rs.getString(3)), rs.getString(4),
                            Instant.ofEpochMilli(rs.getLong(5)), endedAt, real(rs, 7), rs.getString(8)));
                }
            }
        }
        return out;
    }

    public synchronized List<PathSnapshot> snapshots(Instant from, Instant to) throws SQLException {
        Map<String, PathSnapshot> byEvent = new LinkedHashMap<>();
        try (PreparedStatement p = connection.prepareStatement("SELECT event_id, ts_ms, target, hop, ip, sent, lost, avg_ms "
                + "FROM path_hops WHERE ts_ms >= ? AND ts_ms < ? ORDER BY ts_ms, event_id, hop")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    String id = rs.getString(1);
                    PathSnapshot snap = byEvent.get(id);
                    if (snap == null) {
                        snap = new PathSnapshot(id, Instant.ofEpochMilli(rs.getLong(2)), rs.getString(3), new ArrayList<>());
                        byEvent.put(id, snap);
                    }
                    snap.hops().add(new PathSnapshotter.HopStat(rs.getInt(4), rs.getString(5), rs.getInt(6),
                            rs.getInt(7), real(rs, 8)));
                }
            }
        }
        List<PathSnapshot> out = new ArrayList<>();
        for (PathSnapshot s : byEvent.values()) {
            out.add(new PathSnapshot(s.eventId(), s.ts(), s.target(), List.copyOf(s.hops())));
        }
        return out;
    }

    public synchronized List<SpeedTester.SpeedResult> speedTests(Instant from, Instant to) throws SQLException {
        List<SpeedTester.SpeedResult> out = new ArrayList<>();
        try (PreparedStatement p = connection.prepareStatement("SELECT ts_ms, down_mbps, up_mbps, unloaded_ms, loaded_ms, "
                + "down_bytes, up_bytes FROM speed_tests WHERE ts_ms >= ? AND ts_ms < ? ORDER BY ts_ms")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    out.add(new SpeedTester.SpeedResult(Instant.ofEpochMilli(rs.getLong(1)), real(rs, 2), real(rs, 3),
                            real(rs, 4), real(rs, 5), rs.getLong(6), rs.getLong(7)));
                }
            }
        }
        return out;
    }

    public synchronized List<DnsStat> dnsStats(Instant from, Instant to) throws SQLException {
        List<DnsStat> out = new ArrayList<>();
        try (PreparedStatement p = connection.prepareStatement("SELECT resolver, count(*), sum(1 - ok), avg(ms) "
                + "FROM dns_samples WHERE ts_ms >= ? AND ts_ms < ? GROUP BY resolver ORDER BY resolver")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                while (rs.next()) {
                    out.add(new DnsStat(rs.getString(1), rs.getLong(2), rs.getLong(3), real(rs, 4)));
                }
            }
        }
        return out;
    }

    public synchronized HttpsStat httpsStat(Instant from, Instant to) throws SQLException {
        try (PreparedStatement p = connection.prepareStatement("SELECT count(*), coalesce(sum(1 - ok), 0), avg(connect_ms), "
                + "avg(tls_ms), avg(first_byte_ms) FROM https_samples WHERE ts_ms >= ? AND ts_ms < ?")) {
            bindWindow(p, from, to);
            try (ResultSet rs = p.executeQuery()) {
                rs.next();
                return new HttpsStat(rs.getLong(1), rs.getLong(2), real(rs, 3), real(rs, 4), real(rs, 5));
            }
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }

    private static void bindWindow(PreparedStatement p, Instant from, Instant to) throws SQLException {
        p.setLong(1, from.toEpochMilli());
        p.setLong(2, to.toEpochMilli());
    }

    private static void setReal(PreparedStatement p, int index, double value) throws SQLException {
        if (Double.isNaN(value) || Double.isInfinite(value)) {
            p.setNull(index, Types.REAL);
        } else {
            p.setDouble(index, value);
        }
    }

    private static void setText(PreparedStatement p, int index, String value) throws SQLException {
        if (value == null) {
            p.setNull(index, Types.VARCHAR);
        } else {
            p.setString(index, value);
        }
    }

    private static double real(ResultSet rs, int index) throws SQLException {
        double v = rs.getDouble(index);
        return rs.wasNull() ? Double.NaN : v;
    }
}
