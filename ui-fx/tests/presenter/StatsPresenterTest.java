package presenter;

import core.evidence.PacketEvidence;
import core.llm.query.QueryIntent;
import core.llm.query.ReadOnlyExecutor;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Fixture: 6 rows, 2 hosts, TCP/UDP transports (DNS over UDP), ports 22/53/443, known per-row delays 1..6 ms. */
class StatsPresenterTest {

    private static PacketEvidence row(long frameNo, String src, String dst, String transport, String appProto,
                                        int dstPort, double delayMs) {
        return new PacketEvidence("cap1", frameNo, Instant.parse("2026-01-01T00:00:00Z").plusSeconds(frameNo),
                src, dst, 40000 + (int) frameNo, dstPort, transport, appProto, 100, delayMs, "", Map.of());
    }

    private static EvidenceSession sessionWithFixture() throws Exception {
        return EvidenceSession.open("cap1", List.of(
                row(1, "10.0.0.1", "10.0.0.2", "TCP", null, 22, 1.0),
                row(2, "10.0.0.1", "10.0.0.2", "TCP", null, 443, 2.0),
                row(3, "10.0.0.1", "10.0.0.2", "UDP", "DNS", 53, 3.0),
                row(4, "10.0.0.1", "10.0.0.2", "TCP", null, 22, 4.0),
                row(5, "10.0.0.2", "10.0.0.1", "TCP", null, 443, 5.0),
                row(6, "10.0.0.2", "10.0.0.1", "UDP", "DNS", 53, 6.0)));
    }

    @Test
    void protocolBreakdown_countsMatchFixture() throws Exception {
        try (EvidenceSession session = sessionWithFixture()) {
            StatsPresenter.StatsTable table = new StatsPresenter(session).run(QueryIntent.PROTOCOL_BREAKDOWN);

            assertNull(table.error());
            int protoIdx = table.columns().indexOf("protocol");
            int countIdx = table.columns().indexOf("count");
            Map<String, String> counts = table.rows().stream()
                    .collect(Collectors.toMap(r -> r.get(protoIdx), r -> r.get(countIdx)));
            assertEquals("4", counts.get("TCP"));
            assertEquals("2", counts.get("DNS"));
        }
    }

    @Test
    void topTalkers_busiestSourceRanksFirst() throws Exception {
        try (EvidenceSession session = sessionWithFixture()) {
            StatsPresenter.StatsTable table = new StatsPresenter(session).run(QueryIntent.TOP_TALKERS);

            assertNull(table.error());
            assertEquals("10.0.0.1", table.rows().get(0).get(table.columns().indexOf("src_ip")));
        }
    }

    @Test
    void delayStats_minAvgMaxMatchHandCalculation() throws Exception {
        try (EvidenceSession session = sessionWithFixture()) {
            StatsPresenter.StatsTable table = new StatsPresenter(session).run(QueryIntent.DELAY_STATS);

            assertNull(table.error());
            List<String> row = table.rows().get(0);
            assertEquals(1.0, Double.parseDouble(row.get(table.columns().indexOf("min_delay"))), 1e-6);
            assertEquals(3.5, Double.parseDouble(row.get(table.columns().indexOf("avg_delay"))), 1e-6);
            assertEquals(6.0, Double.parseDouble(row.get(table.columns().indexOf("max_delay"))), 1e-6);
        }
    }

    @Test
    void emptySession_noRowsNoError() throws Exception {
        try (EvidenceSession session = EvidenceSession.open("cap1", List.of())) {
            StatsPresenter.StatsTable table = new StatsPresenter(session).run(QueryIntent.PROTOCOL_BREAKDOWN);

            assertNull(table.error());
            assertTrue(table.rows().isEmpty());
        }
    }

    @Test
    void unsupportedIntent_errorSetNothingThrown() throws Exception {
        try (EvidenceSession session = sessionWithFixture()) {
            StatsPresenter.StatsTable table = new StatsPresenter(session).run(QueryIntent.UNSUPPORTED);

            assertNotNull(table.error());
            assertTrue(table.rows().isEmpty());
        }
    }

    /** 300 hosts: even-numbered ones send one packet, odd-numbered ones two, so half the rows drill to a frame. */
    private static EvidenceSession sessionWith300Hosts(Map<String, Long> expectedSingleFrame) throws Exception {
        List<PacketEvidence> rows = new ArrayList<>();
        long frame = 1;
        for (int h = 0; h < 300; h++) {
            String ip = "10.1." + (h / 250) + "." + (h % 250 + 1);
            int packets = h % 2 == 0 ? 1 : 2;
            if (packets == 1) {
                expectedSingleFrame.put(ip, frame);
            }
            for (int p = 0; p < packets; p++) {
                rows.add(row(frame++, ip, "10.0.0.254", "TCP", null, 443, 1.0));
            }
        }
        return EvidenceSession.open("cap1", rows);
    }

    @Test
    void hosts_300Hosts_drillDownFramesFromOneGroupedQuery() throws Exception {
        Map<String, Long> expected = new HashMap<>();
        try (EvidenceSession session = sessionWith300Hosts(expected)) {
            AtomicInteger calls = new AtomicInteger();
            StatsPresenter presenter = new StatsPresenter(session, (store, query) -> {
                calls.incrementAndGet();
                return new ReadOnlyExecutor(store).run(query);
            });

            StatsPresenter.StatsTable table = presenter.run(QueryIntent.LIST_HOSTS);

            assertNull(table.error());
            assertEquals(300, table.rows().size());
            int hostIdx = table.columns().indexOf("host");
            for (int i = 0; i < table.rows().size(); i++) {
                String host = table.rows().get(i).get(hostIdx);
                assertEquals(expected.get(host), table.frameNos().get(i), host);
            }
            assertEquals(2, calls.get(), "one stats query plus one grouped drill-down query");
        }
    }

    @Test
    void protocolBreakdown_drillDownMatchesTransportAndAppProto() throws Exception {
        try (EvidenceSession session = EvidenceSession.open("cap1", List.of(
                row(1, "10.0.0.1", "10.0.0.2", "TCP", null, 22, 1.0),
                row(2, "10.0.0.1", "10.0.0.2", "UDP", "DNS", 53, 1.0),
                row(3, "10.0.0.1", "10.0.0.2", "TCP", "HTTP", 80, 1.0),
                row(4, "10.0.0.1", "10.0.0.2", "TCP", "HTTP", 80, 1.0)))) {
            StatsPresenter.StatsTable table = new StatsPresenter(session).run(QueryIntent.PROTOCOL_BREAKDOWN);

            int protoIdx = table.columns().indexOf("protocol");
            Map<String, Long> frames = new HashMap<>();
            for (int i = 0; i < table.rows().size(); i++) {
                frames.put(table.rows().get(i).get(protoIdx), table.frameNos().get(i));
            }
            assertNull(frames.get("TCP"), "TCP matches three packets by transport");
            assertEquals(2L, frames.get("DNS"));
            assertNull(frames.get("HTTP"));
        }
    }

    @Test
    void delayStats_hasNoDrillDownQuery() throws Exception {
        try (EvidenceSession session = sessionWithFixture()) {
            AtomicInteger calls = new AtomicInteger();
            StatsPresenter.StatsTable table = new StatsPresenter(session, (store, query) -> {
                calls.incrementAndGet();
                return new ReadOnlyExecutor(store).run(query);
            }).run(QueryIntent.DELAY_STATS);

            assertNull(table.frameNos().get(0));
            assertEquals(1, calls.get());
        }
    }
}
