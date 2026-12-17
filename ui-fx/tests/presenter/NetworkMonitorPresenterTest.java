package presenter;

import core.monitor.MonitorConfig;
import core.monitor.MonitorControl;
import core.monitor.MonitorEvent;
import core.monitor.ProbeRound;
import core.monitor.SpeedTester;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import presenter.NetworkMonitorPresenter.Health;
import presenter.NetworkMonitorPresenter.ReportWindow;
import presenter.NetworkMonitorPresenter.StatusLine;
import presenter.UserMessages.Level;
import presenter.UserMessages.UserMessage;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

class NetworkMonitorPresenterTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final double NAN = Double.NaN;

    @TempDir
    Path home;

    private FakeMonitor monitor;
    private NetworkMonitorPresenter presenter;

    /** Scriptable {@link MonitorControl}: each field is what the next call returns or throws. */
    private static final class FakeMonitor implements MonitorControl {
        MonitorConfig config;
        boolean running;
        ProbeRound round;
        List<MonitorEvent> open = List.of();
        int completed;
        int failed;
        Exception failure;
        SpeedTester.SpeedResult speed;
        Path report;
        Duration lastWindow;
        int starts;
        int stops;

        @Override
        public MonitorConfig config() {
            return config;
        }

        @Override
        public void start() throws SQLException {
            starts++;
            if (failure instanceof SQLException e) {
                throw e;
            }
            if (failure instanceof RuntimeException e) {
                throw e;
            }
        }

        @Override
        public void stop() {
            stops++;
        }

        @Override
        public boolean isRunning() {
            return running;
        }

        @Override
        public ProbeRound latestRound() {
            return round;
        }

        @Override
        public List<MonitorEvent> openEvents() {
            return open;
        }

        @Override
        public int completedRounds() {
            return completed;
        }

        @Override
        public int failedRounds() {
            return failed;
        }

        @Override
        public SpeedTester.SpeedResult runSpeedTest() throws IOException, InterruptedException, SQLException {
            throwFailure();
            return speed;
        }

        @Override
        public Path generateReport(Duration window) throws SQLException, IOException {
            lastWindow = window;
            try {
                throwFailure();
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
            return report;
        }

        private void throwFailure() throws IOException, InterruptedException, SQLException {
            if (failure instanceof IOException e) {
                throw e;
            }
            if (failure instanceof InterruptedException e) {
                throw e;
            }
            if (failure instanceof SQLException e) {
                throw e;
            }
            if (failure instanceof RuntimeException e) {
                throw e;
            }
        }
    }

    private MonitorConfig cfg(String... kv) {
        Properties p = new Properties();
        for (int i = 0; i < kv.length; i += 2) {
            p.setProperty(kv[i], kv[i + 1]);
        }
        return MonitorConfig.resolve(Map.of(), p, home);
    }

    @BeforeEach
    void setUp() {
        monitor = new FakeMonitor();
        monitor.config = cfg("subscribed_down_mbps", "100");
        presenter = new NetworkMonitorPresenter(monitor, Clock.fixed(T0.plusSeconds(125), ZoneOffset.UTC));
    }

    private static ProbeRound.TargetSample target(String t, int lost, double avg, double jitter, double tcp) {
        return new ProbeRound.TargetSample(t, t, 5, lost, avg, avg, avg, jitter, tcp);
    }

    private static MonitorEvent event(MonitorEvent.Scope scope) {
        return new MonitorEvent("e", MonitorEvent.Kind.OUTAGE, scope, "*", T0, null, 100, "All targets down");
    }

    private void running(ProbeRound round, List<MonitorEvent> open) {
        monitor.running = true;
        monitor.round = round;
        monitor.open = open;
    }

    private static ProbeRound healthy() {
        return new ProbeRound(T0, target("192.168.1.1", 0, 2, 1, NAN), List.of(target("1.1.1.1", 0, 20, 1, 12)),
                List.of(new ProbeRound.DnsSample("1.1.1.1", "example.com", true, 15)),
                new ProbeRound.HttpsSample("https://h/", true, 10, 20, 30));
    }

    @Test
    void start_success_andFailures() {
        UserMessage ok = presenter.start();
        assertEquals(Level.SUCCESS, ok.level());
        assertTrue(ok.what().contains("every 60 s"));
        assertEquals(1, monitor.starts);

        monitor.failure = new SQLException("locked");
        UserMessage fail = presenter.start();
        assertEquals(Level.ERROR, fail.level());
        assertEquals("Monitor database error", fail.title());
        assertEquals("SQLException", fail.details(), "never the raw exception message");

        monitor.failure = new IllegalStateException("x");
        assertEquals(Level.ERROR, presenter.start().level());
    }

    @Test
    void stop_stopsTheMonitor() {
        assertEquals(Level.INFO, presenter.stop().level());
        assertEquals(1, monitor.stops);
    }

    @Test
    void statusText_showsRoundsAndSkips() {
        assertEquals("Stopped", presenter.statusText());
        monitor.running = true;
        monitor.completed = 12;
        assertEquals("Running, every 60 s; 12 rounds", presenter.statusText());
        monitor.failed = 2;
        assertEquals("Running, every 60 s; 12 rounds (2 skipped)", presenter.statusText());
    }

    @Test
    void verdict_followsTheOpenEventScopes() {
        assertEquals("Monitor stopped", presenter.verdict());
        assertEquals(Health.UNKNOWN, presenter.verdictHealth());

        running(null, List.of());
        assertEquals("Waiting for the first round…", presenter.verdict());

        running(healthy(), List.of());
        assertEquals("All healthy", presenter.verdict());
        assertEquals(Health.OK, presenter.verdictHealth());

        running(healthy(), List.of(event(MonitorEvent.Scope.WAN)));
        assertTrue(presenter.verdict().startsWith("ISP (WAN) problem"));
        assertEquals(Health.DOWN, presenter.verdictHealth());

        running(healthy(), List.of(event(MonitorEvent.Scope.WAN), event(MonitorEvent.Scope.LAN)));
        assertTrue(presenter.verdict().startsWith("Local network problem"));
        assertEquals(Health.DOWN, presenter.verdictHealth());

        running(healthy(), List.of(event(MonitorEvent.Scope.DNS)));
        assertTrue(presenter.verdict().startsWith("DNS problem"));
        assertEquals(Health.DEGRADED, presenter.verdictHealth());
    }

    @Test
    void statusLines_beforeFirstRound() {
        assertEquals("Press Start to begin monitoring", presenter.statusLines().get(0).value());
        monitor.running = true;
        assertEquals(Health.UNKNOWN, presenter.statusLines().get(0).health());
    }

    @Test
    void statusLines_healthyRound() {
        running(healthy(), List.of());
        List<StatusLine> lines = presenter.statusLines();

        assertEquals(4, lines.size());
        assertEquals(new StatusLine("Local gateway 192.168.1.1", "2.0 ms, 0% loss, jitter 1.0 ms", Health.OK), lines.get(0));
        assertEquals(Health.OK, lines.get(1).health());
        assertEquals(new StatusLine("DNS 1.1.1.1", "15.0 ms", Health.OK), lines.get(2));
        assertEquals(new StatusLine("HTTPS", "connect 10.0 ms, TLS 20.0 ms, first byte 30.0 ms", Health.OK), lines.get(3));
    }

    @Test
    void statusLines_faults() {
        ProbeRound round = new ProbeRound(T0, null, List.of(
                target("1.1.1.1", 5, NAN, NAN, NAN),
                target("8.8.8.8", 5, NAN, NAN, 14),
                target("9.9.9.9", 2, 30, 1, 12)),
                List.of(new ProbeRound.DnsSample("system", "a", false, NAN),
                        new ProbeRound.DnsSample("1.1.1.1", "a", true, 10),
                        new ProbeRound.DnsSample("1.1.1.1", "b", false, NAN)),
                ProbeRound.HttpsSample.failed("https://h/"));
        running(round, List.of());
        List<StatusLine> lines = presenter.statusLines();

        assertEquals(Health.UNKNOWN, lines.get(0).health());
        assertEquals(new StatusLine("1.1.1.1", "No reply", Health.DOWN), lines.get(1));
        assertEquals(new StatusLine("8.8.8.8", "ICMP filtered; TCP connect 14.0 ms", Health.OK), lines.get(2));
        assertEquals(Health.DEGRADED, lines.get(3).health());
        assertEquals(new StatusLine("DNS system resolver", "No answer", Health.DOWN), lines.get(4));
        assertEquals(new StatusLine("DNS 1.1.1.1", "10.0 ms, some lookups failed", Health.DEGRADED), lines.get(5));
        assertEquals(new StatusLine("HTTPS", "Failed", Health.DOWN), lines.get(6));
    }

    @Test
    void statusLines_slowGatewayIsDegraded() {
        running(new ProbeRound(T0, target("192.168.1.1", 0, 35, 1, NAN), List.of(), List.of(), null), List.of());
        assertEquals(Health.DEGRADED, presenter.statusLines().get(0).health());
    }

    @Test
    void eventRows_showStartDurationAndSide() {
        running(healthy(), List.of(event(MonitorEvent.Scope.WAN)));
        assertEquals(List.of("Since 10:00:00 (2m 05s): Outage, ISP (WAN), *: All targets down"), presenter.eventRows());
    }

    @Test
    void speedTest_resultsAndSla() {
        monitor.speed = new SpeedTester.SpeedResult(T0, 50, 10, 12, 80, 1, 1);
        UserMessage below = presenter.runSpeedTest();
        assertEquals(Level.WARNING, below.level());
        assertTrue(below.what().contains("Download 50.0 Mbps, upload 10.0 Mbps"));
        assertTrue(below.hint().contains("Below the subscribed speed"));
        assertTrue(presenter.lastSpeedText().startsWith("10:00:00: Download 50.0 Mbps"));

        monitor.speed = new SpeedTester.SpeedResult(T0, 95, 10, 12, NAN, 1, 1);
        UserMessage within = presenter.runSpeedTest();
        assertEquals(Level.SUCCESS, within.level());
        assertEquals("Within the subscribed speed.", within.hint());
        assertTrue(within.what().contains("– loaded"));

        monitor.config = cfg();
        assertTrue(presenter.runSpeedTest().hint().contains("subscribed_down_mbps"));

        monitor.config = cfg("subscribed_up_mbps", "50");
        assertEquals(Level.WARNING, presenter.runSpeedTest().level(), "upload 10 of 50 is below 80%");
    }

    @Test
    void speedTest_failures() {
        assertEquals("Not run yet", presenter.lastSpeedText());

        monitor.failure = new IOException("reset");
        UserMessage io = presenter.runSpeedTest();
        assertEquals("Speed test couldn't finish", io.title());
        assertEquals("IOException", io.details());

        monitor.failure = new SQLException("x");
        assertEquals("Monitor database error", presenter.runSpeedTest().title());

        monitor.failure = new InterruptedException();
        assertEquals(Level.INFO, presenter.runSpeedTest().level());
        assertTrue(Thread.interrupted(), "interrupt flag restored (and cleared here)");

        monitor.failure = new IllegalStateException("x");
        assertEquals(Level.ERROR, presenter.runSpeedTest().level());
    }

    @Test
    void report_successAndFailures() {
        monitor.report = home.resolve("r.md");
        NetworkMonitorPresenter.ReportOutcome ok = presenter.generateReport(ReportWindow.LAST_7D);
        assertEquals(monitor.report, ok.file());
        assertEquals(Duration.ofDays(7), monitor.lastWindow);
        assertEquals(Level.SUCCESS, ok.message().level());

        monitor.failure = new IOException("disk");
        NetworkMonitorPresenter.ReportOutcome io = presenter.generateReport(ReportWindow.LAST_24H);
        assertNull(io.file());
        assertEquals("Couldn't write the report", io.message().title());

        monitor.failure = new SQLException("x");
        assertEquals("Monitor database error", presenter.generateReport(ReportWindow.LAST_30D).message().title());

        monitor.failure = new IllegalStateException("x");
        assertEquals(Level.ERROR, presenter.generateReport(ReportWindow.LAST_24H).message().level());
    }

    @Test
    void reportWindows_andConfigWarnings() {
        assertEquals("Last 24 hours", ReportWindow.LAST_24H.toString());
        assertEquals(Duration.ofDays(30), ReportWindow.LAST_30D.duration());

        monitor.config = cfg("interval_seconds", "x");
        assertEquals(1, presenter.configWarnings().size());
        assertFalse(presenter.running());
    }
}
