package core.monitor;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;

/**
 * T26: the network monitor as one object, for the viewer's Tools → Network Monitor window. Background rounds run
 * while it is started; the speed test and the report run on the caller's thread (call them off the UI thread).
 * The SQLite store opens on first use and stays open until {@link #close()}. No LLM is involved anywhere.
 */
public final class NetworkMonitor implements MonitorControl, AutoCloseable {

    private final MonitorConfig cfg;
    private final ProbeActions actions;
    private final CommandRunner runner;
    private final Clock clock;
    private final ZoneId zone;

    private SqliteMonitorStore store;
    private MonitorScheduler scheduler;

    /** The real monitor: settings from {@code NPS_MON_*} / {@code monitor.properties}, real sockets and commands. */
    public static NetworkMonitor create() {
        return new NetworkMonitor(MonitorConfig.load(), new SocketProbeActions(), CommandRunner.system(),
                Clock.systemUTC(), ZoneId.systemDefault());
    }

    NetworkMonitor(MonitorConfig cfg, ProbeActions actions, CommandRunner runner, Clock clock, ZoneId zone) {
        this.cfg = cfg;
        this.actions = actions;
        this.runner = runner;
        this.clock = clock;
        this.zone = zone;
    }

    @Override
    public MonitorConfig config() {
        return cfg;
    }

    /** Starts the background rounds (the first one runs at once). Events left open by an earlier run are closed first. */
    @Override
    public synchronized void start() throws SQLException {
        MonitorScheduler s = scheduler();
        if (!s.running()) {
            store.closeDangling();
            s.start();
        }
    }

    /** Stops the rounds and closes open events; the store stays open for reports. */
    @Override
    public void stop() {
        MonitorScheduler s;
        synchronized (this) {
            s = scheduler;
        }
        if (s != null) {
            s.stop();
        }
    }

    @Override
    public synchronized boolean isRunning() {
        return scheduler != null && scheduler.running();
    }

    /** The last completed round, or null before the first one. */
    @Override
    public synchronized ProbeRound latestRound() {
        return scheduler == null ? null : scheduler.latestRound();
    }

    @Override
    public synchronized List<MonitorEvent> openEvents() {
        return scheduler == null ? List.of() : scheduler.openEvents();
    }

    /** The gateway being probed, or null when none was found. */
    public synchronized String gateway() {
        return scheduler == null ? null : scheduler.gateway();
    }

    @Override
    public synchronized int completedRounds() {
        return scheduler == null ? 0 : scheduler.completedRounds();
    }

    @Override
    public synchronized int failedRounds() {
        return scheduler == null ? 0 : scheduler.failedRounds();
    }

    /** Runs one capped download/upload test (tens of seconds) and stores it. */
    @Override
    public SpeedTester.SpeedResult runSpeedTest() throws IOException, InterruptedException, SQLException {
        MonitorScheduler s;
        synchronized (this) {
            s = scheduler();
        }
        ProbeRound last = s.latestRound();
        double unloaded = last == null || last.targets().isEmpty() ? Double.NaN : last.targets().get(0).avgMs();
        SpeedTester.SpeedResult result = new SpeedTester(cfg, actions, clock).run(unloaded);
        s.recordSpeed(result);
        return result;
    }

    /** Writes the ISP evidence report for the last {@code window} to {@code reports_dir}; returns the file. */
    @Override
    public Path generateReport(Duration window) throws SQLException, IOException {
        SqliteMonitorStore st;
        synchronized (this) {
            scheduler();
            st = store;
        }
        Instant now = clock.instant();
        return new IspReportGenerator(st, cfg, zone).writeTo(cfg.reportsDir(), now.minus(window), now, now);
    }

    @Override
    public void close() {
        stop();
        synchronized (this) {
            if (store != null) {
                try {
                    store.close();
                } catch (SQLException e) {
                    // closing at shutdown: nothing left to report to
                }
                store = null;
                scheduler = null;
            }
        }
    }

    private MonitorScheduler scheduler() throws SQLException {
        if (scheduler == null) {
            store = new SqliteMonitorStore(cfg.dbFile());
            scheduler = new MonitorScheduler(cfg, new RoundProber(cfg, actions, d -> Thread.sleep(d.toMillis())),
                    new AnomalyDetector(cfg), store, new GatewayLocator(runner),
                    new PathSnapshotter(runner, actions, cfg.traceMaxHops()), clock,
                    r -> Thread.ofVirtual().name("nps-monitor-path").start(r));
        }
        return scheduler;
    }
}
