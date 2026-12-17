package core.monitor;

import core.monitor.PathSnapshotter.HopStat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class IspReportGeneratorTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final ZoneOffset DHAKA = ZoneOffset.ofHours(6);

    @TempDir
    Path home;

    /** One hour of rounds; 10:10–10:15 every external target is down while the gateway stays healthy. */
    private SqliteMonitorStore seeded(MonitorConfig cfg) throws Exception {
        SqliteMonitorStore store = new SqliteMonitorStore(cfg.dbFile());
        for (int m = 0; m < 60; m++) {
            Instant ts = T0.plusSeconds(60L * m);
            boolean down = m >= 10 && m < 15;
            ProbeRound.TargetSample t1 = down ? MonitorFixtures.sample("1.1.1.1", 5, 5, 0, 0, Double.NaN)
                    : MonitorFixtures.ok("1.1.1.1", 20 + (m % 5));
            ProbeRound.TargetSample t2 = down ? MonitorFixtures.sample("8.8.8.8", 5, 5, 0, 0, Double.NaN)
                    : MonitorFixtures.ok("8.8.8.8", 30);
            store.insertRound(MonitorFixtures.round(ts, MonitorFixtures.ok("192.168.1.1", 2), List.of(t1, t2),
                    List.of(new ProbeRound.DnsSample("system", "example.com", !down, down ? Double.NaN : 18)), !down));
        }
        store.upsertEvent(new MonitorEvent("e1", MonitorEvent.Kind.OUTAGE, MonitorEvent.Scope.WAN, "*",
                T0.plusSeconds(600), T0.plusSeconds(900), 100, "All 2 external targets unreachable"));
        store.upsertEvent(new MonitorEvent("e2", MonitorEvent.Kind.HIGH_JITTER, MonitorEvent.Scope.LAN, "192.168.1.1",
                T0.plusSeconds(2400), T0.plusSeconds(2520), 45, "Gateway jitter 45.0 ms"));
        store.insertSnapshot(new SqliteMonitorStore.PathSnapshot("e1", T0.plusSeconds(600), "1.1.1.1", List.of(
                new HopStat(1, "192.168.1.1", 10, 0, 1.2),
                new HopStat(2, "10.0.0.1", 10, 0, 6.0),
                new HopStat(3, "100.64.0.1", 10, 6, 15.0),
                new HopStat(4, "1.1.1.1", 10, 7, 21.0))));
        store.insertSpeed(new SpeedTester.SpeedResult(T0.plusSeconds(1800), 42, 18, 20, 95, 1, 1));
        store.upsertEvent(new MonitorEvent("e3", MonitorEvent.Kind.SPEED_BELOW_SLA, MonitorEvent.Scope.WAN, "download",
                T0.plusSeconds(1800), T0.plusSeconds(1800), 58, "download 42.0 Mbps vs subscribed 100.0 Mbps (58% below)"));
        return store;
    }

    @Test
    void report_containsSummaryTimelinePathAndGatewayProof() throws Exception {
        MonitorConfig cfg = MonitorFixtures.cfg(home, "targets", "1.1.1.1,8.8.8.8", "subscribed_down_mbps", "100",
                "subscribed_up_mbps", "20");
        try (SqliteMonitorStore store = seeded(cfg)) {
            String md = new IspReportGenerator(store, cfg, DHAKA).generate(T0, T0.plusSeconds(3600), T0.plusSeconds(3600));

            assertTrue(md.startsWith("# ISP Service Evidence Report"));
            assertTrue(md.contains("total downtime **5m 00s**"), md);
            assertTrue(md.contains("availability **91.667%**"), md);
            assertTrue(md.contains("| Outage | 1 | 5m 00s |"), md);
            assertTrue(md.contains("2026-12-17T16:10:00+06:00"), "exact local timestamps");
            assertTrue(md.contains("| 2026-12-17T16:10:00+06:00 | 2026-12-17T16:15:00+06:00 | 5m 00s | Outage | ISP (WAN) |"), md);
            assertTrue(md.contains("Loss begins at hop 3 (100.64.0.1"), md);
            assertTrue(md.contains("inside the ISP / upstream network"), md);
            assertTrue(md.contains("## Local gateway health during ISP events"));
            assertTrue(md.contains("| 2026-12-17T16:10:00+06:00 | Outage | 6 | 0.00% | 2.0 ms | 2.0 ms | healthy |"), md);
            assertTrue(md.contains("**Local (LAN) events:** 1"), md);
            assertTrue(md.contains("| system (ISP-assigned) | 60 | 5 |"), md);
            assertTrue(md.contains("| 2026-12-17T16:30:00+06:00 | 42.0 Mbps | 18.0 Mbps | 20.0 ms | 95.0 ms |"), md);
            assertTrue(md.contains("1 below 80.00% of the subscribed speed"), md);
            assertTrue(md.contains("(subscribed 100.0 Mbps down / 20.0 Mbps up)"), md);
            String upNotSet = new IspReportGenerator(store, MonitorFixtures.cfg(home, "subscribed_down_mbps", "100"), DHAKA)
                    .generate(T0, T0.plusSeconds(3600), T0.plusSeconds(3600));
            assertTrue(upNotSet.contains("(subscribed 100.0 Mbps down / not set up)"), upNotSet);
            assertTrue(md.contains("## Methodology"));
        }
    }

    @Test
    void emptyWindow_saysSoInEverySection() throws Exception {
        MonitorConfig cfg = MonitorFixtures.cfg(home);
        try (SqliteMonitorStore store = new SqliteMonitorStore(cfg.dbFile())) {
            String md = new IspReportGenerator(store, cfg, DHAKA).generate(T0, T0.plusSeconds(60), T0.plusSeconds(60));

            assertTrue(md.contains("No ISP-side violations were recorded"));
            assertTrue(md.contains("No anomalies were recorded"));
            assertTrue(md.contains("No path snapshots were taken"));
            assertTrue(md.contains("no gateway measurements"));
            assertTrue(md.contains("No speed tests were run"));
        }
    }

    @Test
    void writeTo_createsTheFile() throws Exception {
        MonitorConfig cfg = MonitorFixtures.cfg(home);
        try (SqliteMonitorStore store = new SqliteMonitorStore(cfg.dbFile())) {
            Path file = new IspReportGenerator(store, cfg, ZoneOffset.UTC)
                    .writeTo(home.resolve("reports"), T0, T0.plus(Duration.ofDays(1)), T0.plusSeconds(60));

            assertEquals("isp-report-20261217-1000_to_20261218-1000.md", file.getFileName().toString());
            assertTrue(Files.readString(file).contains("# ISP Service Evidence Report"));
        }
    }

    @Test
    void analysePath_distinguishesRateLimitingLocalLossAndSilentTail() throws Exception {
        MonitorConfig cfg = MonitorFixtures.cfg(home);
        try (SqliteMonitorStore store = new SqliteMonitorStore(cfg.dbFile())) {
            IspReportGenerator g = new IspReportGenerator(store, cfg, ZoneOffset.UTC);

            assertTrue(g.analysePath(List.of(new HopStat(1, "192.168.1.1", 10, 0, 1), new HopStat(2, "10.0.0.1", 10, 8, 5),
                    new HopStat(3, "1.1.1.1", 10, 0, 9)), "192.168.1.1").startsWith("No sustained loss"));
            assertTrue(g.analysePath(List.of(new HopStat(1, "192.168.1.1", 10, 3, 1), new HopStat(2, "1.1.1.1", 10, 3, 9)),
                    "192.168.1.1").contains("at the local gateway"));
            assertTrue(g.analysePath(List.of(new HopStat(1, "192.168.1.1", 10, 0, 1), new HopStat(2, null, 0, 0, Double.NaN)),
                    "192.168.1.1").contains("stopped answering"));
            assertTrue(g.analysePath(List.of(new HopStat(1, null, 0, 0, Double.NaN)), null).startsWith("No hop answered"));
        }
    }

    @Test
    void helpers() {
        assertEquals("45s", IspReportGenerator.dur(Duration.ofSeconds(45)));
        assertEquals("1h 01m 01s", IspReportGenerator.dur(Duration.ofSeconds(3661)));
        assertEquals(30.0, IspReportGenerator.percentile(List.of(10.0, 20.0, 30.0), 95));
        assertTrue(Double.isNaN(IspReportGenerator.percentile(List.of(), 95)));
        assertEquals("ISP (WAN)", IspReportGenerator.side(MonitorEvent.Scope.WAN));
        assertEquals("DNS failure", IspReportGenerator.label(MonitorEvent.Kind.DNS_TIMEOUT));
    }
}
