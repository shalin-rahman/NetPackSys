package core.monitor;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class SqliteMonitorStoreTest {

    private static final Instant T0 = Instant.parse("2026-12-17T10:00:00Z");

    @TempDir
    Path dir;

    private static MonitorEvent event(String id, Instant start, Instant end) {
        return new MonitorEvent(id, MonitorEvent.Kind.OUTAGE, MonitorEvent.Scope.WAN, "*", start, end, 100, "down");
    }

    @Test
    void round_roundTrips_withNaNAsMissing() throws Exception {
        try (SqliteMonitorStore store = new SqliteMonitorStore(dir.resolve("sub/m.db"))) {
            store.insertRound(MonitorFixtures.healthyRound(T0));
            store.insertRound(MonitorFixtures.round(T0.plusSeconds(60), null,
                    List.of(MonitorFixtures.sample("1.1.1.1", 5, 5, 0, 0, Double.NaN)), List.of(), false));

            Instant to = T0.plusSeconds(120);
            assertEquals(2, store.roundCount(T0, to));
            assertEquals("192.168.1.1", store.gateway(T0, to));
            List<SqliteMonitorStore.SampleRow> rows = store.samples(T0, to);
            assertEquals(4, rows.size());
            assertTrue(rows.get(0).gateway());
            SqliteMonitorStore.SampleRow lost = rows.get(3);
            assertEquals(5, lost.lost());
            assertTrue(Double.isNaN(lost.avgMs()));
            assertEquals(1, store.roundCount(T0, T0.plusSeconds(60)), "window end is exclusive");

            assertEquals(1, store.dnsStats(T0, to).size());
            SqliteMonitorStore.HttpsStat https = store.httpsStat(T0, to);
            assertEquals(2, https.requests());
            assertEquals(1, https.failures());
            assertEquals(10.0, https.avgConnectMs());
        }
    }

    @Test
    void events_upsertAndOverlapWindow() throws Exception {
        try (SqliteMonitorStore store = new SqliteMonitorStore(dir.resolve("m.db"))) {
            store.upsertEvent(event("a", T0, null));
            store.upsertEvent(event("a", T0, T0.plusSeconds(300)).withWorst(100, "still down"));
            store.upsertEvent(event("b", T0.minusSeconds(7200), T0.minusSeconds(3600)));

            List<MonitorEvent> events = store.events(T0.minusSeconds(60), T0.plusSeconds(3600));
            assertEquals(1, events.size());
            assertEquals(T0.plusSeconds(300), events.get(0).endedAt());
            assertEquals("still down", events.get(0).detail());
            assertEquals(2, store.events(T0.minusSeconds(7200), T0.plusSeconds(60)).size());
        }
    }

    @Test
    void snapshotsAndSpeedTests_roundTrip() throws Exception {
        try (SqliteMonitorStore store = new SqliteMonitorStore(dir.resolve("m.db"))) {
            store.insertSnapshot(new SqliteMonitorStore.PathSnapshot("e1", T0, "1.1.1.1", List.of(
                    new PathSnapshotter.HopStat(1, "192.168.1.1", 10, 0, 1.5),
                    new PathSnapshotter.HopStat(2, null, 0, 0, Double.NaN))));
            store.insertSpeed(new SpeedTester.SpeedResult(T0, 95.5, 19.2, 12, Double.NaN, 25_000_000, 10_000_000));

            List<SqliteMonitorStore.PathSnapshot> snaps = store.snapshots(T0, T0.plusSeconds(1));
            assertEquals(1, snaps.size());
            assertEquals(2, snaps.get(0).hops().size());
            assertNull(snaps.get(0).hops().get(1).ip());
            SpeedTester.SpeedResult speed = store.speedTests(T0, T0.plusSeconds(1)).get(0);
            assertEquals(95.5, speed.downMbps());
            assertTrue(Double.isNaN(speed.loadedMs()));
        }
    }

    @Test
    void purge_deletesOldRows_keepsOpenEvents() throws Exception {
        try (SqliteMonitorStore store = new SqliteMonitorStore(dir.resolve("m.db"))) {
            Instant old = T0.minusSeconds(40L * 86_400);
            store.insertRound(MonitorFixtures.healthyRound(old));
            store.insertRound(MonitorFixtures.healthyRound(T0));
            store.upsertEvent(event("old", old, old.plusSeconds(60)));
            store.upsertEvent(event("open", old, null));

            assertTrue(store.purgeOlderThan(T0.minusSeconds(30L * 86_400)) > 0);

            assertEquals(1, store.roundCount(Instant.EPOCH, T0.plusSeconds(1)));
            List<MonitorEvent> left = store.events(Instant.EPOCH, T0.plusSeconds(1));
            assertEquals(List.of("open"), left.stream().map(MonitorEvent::id).toList());
        }
    }

    @Test
    void closeDangling_endsOpenEventsAtLastRound() throws Exception {
        try (SqliteMonitorStore store = new SqliteMonitorStore(dir.resolve("m.db"))) {
            store.insertRound(MonitorFixtures.healthyRound(T0.plusSeconds(120)));
            store.upsertEvent(event("open", T0, null));

            assertEquals(1, store.closeDangling());
            assertEquals(T0.plusSeconds(120), store.events(T0, T0.plusSeconds(600)).get(0).endedAt());
        }
    }
}
