package core.monitor;

import core.monitor.MonitorFixtures.FakeActions;
import core.monitor.MonitorFixtures.MutableClock;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class MonitorSchedulerTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");
    private static final String TRACE = """
              1    <1 ms    <1 ms    <1 ms  192.168.1.1
              2     8 ms     7 ms     9 ms  100.64.0.1
              3     *        *        *     Request timed out.
            """;

    @TempDir
    Path home;

    private final FakeActions actions = new FakeActions();
    private final MutableClock clock = new MutableClock(T0);
    private final List<List<String>> commands = new ArrayList<>();
    private SqliteMonitorStore store;
    private MonitorScheduler scheduler;
    private MonitorConfig cfg;

    @BeforeEach
    void setUp() throws Exception {
        cfg = MonitorFixtures.cfg(home, "gateway", "192.168.1.1", "targets", "1.1.1.1,8.8.8.8",
                "pings_per_round", "3", "dns_resolvers", "1.1.1.1", "dns_names", "example.com",
                "subscribed_down_mbps", "100");
        store = new SqliteMonitorStore(cfg.dbFile());
        CommandRunner runner = (cmd, timeout) -> {
            commands.add(cmd);
            return TRACE;
        };
        scheduler = new MonitorScheduler(cfg, new RoundProber(cfg, actions, d -> { }), new AnomalyDetector(cfg),
                store, new GatewayLocator(runner), new PathSnapshotter(runner, actions, 20), clock, Runnable::run);
    }

    @AfterEach
    void tearDown() throws Exception {
        store.close();
    }

    private void round() throws Exception {
        scheduler.runRound();
        clock.advanceSeconds(60);
    }

    @Test
    void healthyRounds_areStored_withoutEvents() throws Exception {
        round();
        round();

        assertEquals(2, scheduler.completedRounds());
        assertEquals("192.168.1.1", scheduler.gateway());
        assertEquals(2, store.roundCount(T0, clock.instant()));
        assertTrue(store.events(T0, clock.instant()).isEmpty());
        assertEquals(3, scheduler.latestRound().gateway().sent());
        assertTrue(commands.isEmpty(), "configured gateway: no route command, no traceroute");
    }

    @Test
    void wanOutage_opensEvent_takesOneSnapshot_andClosesAfterRecovery() throws Exception {
        round();
        actions.down.addAll(List.of("1.1.1.1", "8.8.8.8"));
        round();
        round();

        assertEquals(1, scheduler.openEvents().size());
        MonitorEvent open = scheduler.openEvents().get(0);
        assertEquals(MonitorEvent.Kind.OUTAGE, open.kind());
        assertEquals(MonitorEvent.Scope.WAN, open.scope());
        assertEquals(1, commands.size(), "one traceroute for the outage");
        List<SqliteMonitorStore.PathSnapshot> snaps = store.snapshots(T0, clock.instant());
        assertEquals(open.id(), snaps.get(0).eventId());
        assertEquals("1.1.1.1", snaps.get(0).target());
        assertEquals(3, snaps.get(0).hops().size());

        actions.down.clear();
        round();
        round();

        assertTrue(scheduler.openEvents().isEmpty());
        MonitorEvent closed = store.events(T0, clock.instant()).get(0);
        assertEquals(T0.plusSeconds(60), closed.startedAt());
        assertEquals(T0.plusSeconds(180), closed.endedAt());
    }

    @Test
    void snapshotCooldown_limitsTraceroutesPerTarget() throws Exception {
        for (int i = 0; i < 2; i++) {
            actions.down.addAll(List.of("1.1.1.1", "8.8.8.8"));
            round();
            actions.down.clear();
            round();
            round();
        }
        assertEquals(2, store.events(T0, clock.instant()).size());
        assertEquals(1, commands.size(), "second outage is inside the 15-minute cooldown");
    }

    @Test
    void lanFault_takesNoSnapshot() throws Exception {
        actions.down.addAll(List.of("192.168.1.1", "1.1.1.1", "8.8.8.8"));
        round();

        assertTrue(scheduler.openEvents().stream().allMatch(e -> e.scope() == MonitorEvent.Scope.LAN));
        assertTrue(commands.isEmpty());
    }

    @Test
    void latencySpike_needsABaselineFirst() throws Exception {
        for (int i = 0; i < MonitorScheduler.BASELINE_MIN_ROUNDS; i++) {
            round();
        }
        actions.rtt.put("8.8.8.8", 400.0);
        round();

        assertEquals(MonitorEvent.Kind.LATENCY_SPIKE, scheduler.openEvents().get(0).kind());
        assertEquals("8.8.8.8", scheduler.openEvents().get(0).target());
    }

    @Test
    void failingRound_isCounted_andTheNextRoundRuns() throws Exception {
        actions.failIcmp = new IllegalStateException("boom");
        scheduler.safeRound();
        assertEquals(1, scheduler.failedRounds());

        actions.failIcmp = null;
        scheduler.safeRound();
        assertEquals(1, scheduler.completedRounds());
    }

    @Test
    void recordSpeed_storesResult_andSlaEvent() throws Exception {
        scheduler.recordSpeed(new SpeedTester.SpeedResult(T0, 40, 10, 12, 80, 1, 1));

        assertEquals(1, store.speedTests(T0, T0.plusSeconds(1)).size());
        MonitorEvent e = store.events(T0, T0.plusSeconds(1)).get(0);
        assertEquals(MonitorEvent.Kind.SPEED_BELOW_SLA, e.kind());
        assertFalse(e.open());
    }

    @Test
    void startAndStop_runInTheBackground() throws Exception {
        scheduler.start();
        assertTrue(scheduler.running());
        long deadline = System.currentTimeMillis() + 5000;
        while (scheduler.completedRounds() == 0 && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        scheduler.stop();

        assertFalse(scheduler.running());
        assertTrue(scheduler.completedRounds() >= 1);
    }
}
