package presenter;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import model.PacketRecord;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScenarioAdapterTest {

    private static final Instant TS = Instant.parse("2026-01-01T00:00:01.500Z");

    @Test
    void names_matchScenarioDatasetsInOrder_rowsDelegate() {
        List<String> expected = ScenarioDatasets.all(42).stream()
                .map(s -> s.id().substring(0, s.id().lastIndexOf('-')))
                .toList();
        assertEquals(expected, ScenarioAdapter.names());
        assertEquals(List.of("baseline", "portScan22", "dnsBurst", "slowTls"), ScenarioAdapter.names());
        String id = ScenarioAdapter.captureId("portScan22");
        List<PacketEvidence> expectedRows = ScenarioDatasets.portScan22(42).rows().stream()
                .map(r -> new PacketEvidence(id, r.frameNo(), r.ts(), r.srcIp(), r.dstIp(), r.srcPort(), r.dstPort(),
                        r.transport(), r.appProto(), r.length(), r.totalDelayMs(), r.info(), r.appFields()))
                .toList();
        assertEquals(expectedRows, ScenarioAdapter.rows("portScan22", 42));
    }

    @Test
    void toRecord_mapsFields_nullsDoNotThrow_rootLocaleDelay() {
        PacketEvidence dns = new PacketEvidence("c", 7, TS, "10.0.0.1", "10.0.0.2", 5353, 53,
                "UDP", "DNS", 70, 0.5, "example.com", Map.of("Query", "example.com"));
        Locale previous = Locale.getDefault();
        Locale.setDefault(Locale.GERMANY);
        try {
            PacketRecord r = ScenarioAdapter.toRecord(dns);
            assertEquals(7, r.frameNo());
            assertEquals(TS.toString(), r.timestamp());
            assertEquals("10.0.0.1", r.srcIp());
            assertEquals("10.0.0.2", r.dstIp());
            assertEquals(5353, r.srcPort());
            assertEquals(53, r.dstPort());
            assertEquals("DNS", r.protocol());
            assertEquals("70", r.length());
            assertEquals("example.com", r.info());
            assertEquals("0.500000 ms", r.totalDelay());
            assertTrue(r.rawContent().contains("TotalNodalDelay=0.500000 ms"));
        } finally {
            Locale.setDefault(previous);
        }

        PacketEvidence bare = new PacketEvidence("c", 8, TS, "10.0.0.1", "10.0.0.2", null, null,
                "TCP", null, 60, null, null, null);
        PacketRecord r = ScenarioAdapter.toRecord(bare);
        assertEquals("TCP", r.protocol());
        assertEquals("", r.totalDelay());
        assertFalse(r.rawContent().contains("null"));
        assertFalse(r.rawContent().contains("DELAY_SUMMARY"));
        assertFalse(r.rawContent().contains("TRANSPORT"));

        PacketEvidence unknownApp = new PacketEvidence("c", 9, TS, "a", "b", 1, 2,
                "TCP", "UNKNOWN", 60, 0.1, "", Map.of());
        assertEquals("TCP", ScenarioAdapter.toRecord(unknownApp).protocol());
    }

    @Test
    void rawContent_parsesBackThroughPacketDetailPresenter() {
        PacketEvidence tls = new PacketEvidence("c", 42, TS, "10.0.0.5", "10.0.0.9", 51000, 443,
                "TCP", "TLS", 500, 1.234567, "slow.example.net", Map.of("SNI", "slow.example.net"));
        String raw = ScenarioAdapter.toRecord(tls).rawContent();

        List<PacketDetailPresenter.Layer> layers = PacketDetailPresenter.layers(raw);
        assertEquals("FRAME", layers.get(0).name());
        PacketDetailPresenter.Layer transport = layers.stream()
                .filter(l -> l.name().equals("TRANSPORT")).findFirst().orElseThrow();
        assertEquals("51000", value(transport, "SrcPort"));
        assertEquals("443", value(transport, "DstPort"));
        assertEquals(tls.totalDelayMs(), PacketDetailPresenter.delays(raw).totalMs(), 1e-6);
    }

    @Test
    void rows_carryTheSessionCaptureId_soStatsQueriesFindThem() throws Exception {
        for (String name : ScenarioAdapter.names()) {
            List<PacketEvidence> rows = ScenarioAdapter.rows(name, 42);
            String id = ScenarioAdapter.captureId(name);
            assertTrue(rows.stream().allMatch(r -> id.equals(r.captureId())), name);
        }
        try (EvidenceSession session = EvidenceSession.open(ScenarioAdapter.captureId("portScan22"),
                ScenarioAdapter.rows("portScan22", 42))) {
            StatsPresenter.StatsTable top = new StatsPresenter(session).run(core.llm.query.QueryIntent.TOP_TALKERS);
            assertFalse(top.rows().isEmpty());
            StatsPresenter.StatsTable delay = new StatsPresenter(session).run(core.llm.query.QueryIntent.DELAY_STATS);
            assertFalse(delay.rows().get(0).get(0).isEmpty(), "min_delay should not be blank");
        }
    }

    @Test
    void rows_unknownName_throws() {
        assertThrows(IllegalArgumentException.class, () -> ScenarioAdapter.rows("nope", 42));
    }

    private static String value(PacketDetailPresenter.Layer layer, String key) {
        return layer.fields().stream().filter(e -> e.getKey().equals(key))
                .map(Map.Entry::getValue).findFirst().orElse(null);
    }
}
