package core.llm.query;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.*;

public class QueryCompilerTest {

    private final QueryCompiler compiler = new QueryCompiler();
    private static final Pattern IP_PATTERN = Pattern.compile("\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}");

    @Test
    public void port22SpecHasNoLiteralsOnlyParams() {
        QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS,
                List.of(new Filter("dst_port", "=", 22)),
                new TimeWindow(Duration.parse("PT10M"), null, null),
                List.of("src_ip"), 100);
        Instant anchor = Instant.parse("2026-01-01T01:00:00Z");

        CompiledQuery cq = compiler.compile(spec, "cap1", anchor, Role.ANALYST);

        assertFalse(cq.sql().contains("22"), cq.sql());
        assertFalse(IP_PATTERN.matcher(cq.sql()).find(), cq.sql());

        assertTrue(cq.params().contains(22));
        assertTrue(cq.params().contains("cap1"));
        assertTrue(cq.params().contains(anchor.toEpochMilli()));
        assertTrue(cq.params().contains(anchor.minus(Duration.parse("PT10M")).toEpochMilli()));
        assertTrue(cq.params().contains(100));
    }

    @Test
    public void valueWithSqlSyntaxAppearsOnlyInParams() {
        QuerySpec spec = new QuerySpec(QueryIntent.COUNT,
                List.of(new Filter("info", "=", "x' OR 1=1")),
                null, List.of(), 10);

        CompiledQuery cq = compiler.compile(spec, "cap1", Instant.now(), Role.ANALYST);

        assertFalse(cq.sql().contains("OR 1=1"), cq.sql());
        assertFalse(cq.sql().contains("x'"), cq.sql());
        assertTrue(cq.params().contains("x' OR 1=1"));
    }

    @Test
    public void listHostsGroupBySrcIpStillUsesPSrcIp() {
        QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS, List.of(), null, List.of("src_ip"), 50);

        CompiledQuery cq = compiler.compile(spec, "cap1", Instant.now(), Role.ANALYST);

        assertTrue(cq.sql().contains("p.src_ip"), cq.sql());
        assertFalse(cq.sql().contains("af.value"), cq.sql());
    }

    @Test
    public void listHostsGroupByAppSniUsesAppFieldsValue() {
        QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS, List.of(), null, List.of("app.SNI"), 50);

        CompiledQuery cq = compiler.compile(spec, "cap1", Instant.now(), Role.ANALYST);

        assertTrue(cq.sql().contains("af.value"), cq.sql());
        assertFalse(cq.sql().contains("p.src_ip"), cq.sql());
        assertFalse(cq.sql().contains("SNI"), cq.sql());
        assertTrue(cq.params().contains("SNI"));
    }

    @Test
    public void listHostsGroupByAppQueryUsesAppFieldsValue() {
        QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS, List.of(), null, List.of("app.Query"), 50);

        CompiledQuery cq = compiler.compile(spec, "cap1", Instant.now(), Role.ANALYST);

        assertTrue(cq.sql().contains("af.value"), cq.sql());
        assertFalse(cq.sql().contains("p.src_ip"), cq.sql());
        assertFalse(cq.sql().contains("Query"), cq.sql());
        assertTrue(cq.params().contains("Query"));
    }

    @Test
    public void listHostsGroupByAppSniEndToEndReturnsDistinctSniValues(@TempDir Path dir) throws Exception {
        Instant ts = Instant.parse("2026-01-01T00:00:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(
                    new PacketEvidence("cap1", 1, ts, "10.0.0.1", "93.184.216.34", 50000, 443,
                            "TCP", "TLS", 100, 1.0, "example.com", Map.of("SNI", "example.com")),
                    new PacketEvidence("cap1", 2, ts, "10.0.0.2", "93.184.216.35", 50001, 443,
                            "TCP", "TLS", 100, 1.0, "other.com", Map.of("SNI", "other.com"))));

            QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS, List.of(), null, List.of("app.SNI"), 50);
            CompiledQuery cq = compiler.compile(spec, "cap1", ts.plusSeconds(60), Role.ANALYST);

            QueryResult result = new ReadOnlyExecutor(store).run(cq);

            List<Object> hosts = result.rows().stream().map(row -> row.get(0)).toList();
            assertEquals(2, hosts.size());
            assertTrue(hosts.contains("example.com"));
            assertTrue(hosts.contains("other.com"));
            for (Object host : hosts) {
                assertFalse(IP_PATTERN.matcher((String) host).find(), String.valueOf(host));
            }
        }
    }

    private QueryResult listPacketsWithSecretInfo(Path dir, Role role, List<String> sqlOut) throws Exception {
        Instant ts = Instant.parse("2026-01-01T00:00:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(new PacketEvidence("cap1", 1, ts, "10.0.0.1", "10.0.0.2", 50000, 80,
                    "TCP", "HTTP", 100, 1.0, "GET /secret", Map.of())));
            QuerySpec spec = new QuerySpec(QueryIntent.LIST_PACKETS, List.of(), null, List.of(), 10);
            CompiledQuery cq = compiler.compile(spec, "cap1", ts.plusSeconds(60), role);
            sqlOut.add(cq.sql());
            return new ReadOnlyExecutor(store).run(cq);
        }
    }

    @Test
    public void listPacketsForViewerDoesNotSelectInfo(@TempDir Path dir) throws Exception {
        List<String> sql = new ArrayList<>();
        QueryResult result = listPacketsWithSecretInfo(dir, Role.VIEWER, sql);

        assertFalse(sql.get(0).contains("p.info"), sql.get(0));
        int infoIdx = result.columns().indexOf("info");
        assertTrue(infoIdx >= 0, result.columns().toString());
        assertEquals(1, result.rows().size());
        assertNull(result.rows().get(0).get(infoIdx));
    }

    @Test
    public void listPacketsForAnalystStillReturnsInfo(@TempDir Path dir) throws Exception {
        QueryResult result = listPacketsWithSecretInfo(dir, Role.ANALYST, new ArrayList<>());

        int infoIdx = result.columns().indexOf("info");
        assertEquals("GET /secret", result.rows().get(0).get(infoIdx));
    }

    @Test
    public void viewerListHostsGroupByAppSniIsRejected() {
        QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS, List.of(), null, List.of("app.SNI"), 50);

        assertThrows(IllegalArgumentException.class,
                () -> compiler.compile(spec, "cap1", Instant.now(), Role.VIEWER));
    }

    private Map<Object, Object> protocolBreakdown(Path dir, List<PacketEvidence> packets) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(packets);
            QuerySpec spec = new QuerySpec(QueryIntent.PROTOCOL_BREAKDOWN, List.of(), null, List.of(), 10);
            CompiledQuery cq = compiler.compile(spec, "cap1", Instant.parse("2026-01-01T00:01:00Z"), Role.ANALYST);

            Map<Object, Object> counts = new HashMap<>();
            for (List<Object> row : new ReadOnlyExecutor(store).run(cq).rows()) {
                counts.put(row.get(0), ((Number) row.get(1)).intValue());
            }
            return counts;
        }
    }

    private static PacketEvidence packet(int frameNo, String transport, String appProto) {
        return new PacketEvidence("cap1", frameNo, Instant.parse("2026-01-01T00:00:00Z"), "10.0.0.1", "10.0.0.2",
                50000, 22, transport, appProto, 100, 1.0, "", Map.of());
    }

    @Test
    public void protocolBreakdownReportsUnknownAppProtoAsTransport(@TempDir Path dir) throws Exception {
        Map<Object, Object> counts = protocolBreakdown(dir, List.of(
                packet(1, "TCP", "UNKNOWN"), packet(2, "TCP", "UNKNOWN"), packet(3, "TCP", "UNKNOWN"),
                packet(4, "UDP", "DNS"), packet(5, "UDP", "DNS"),
                packet(6, "UDP", "UNKNOWN")));

        assertEquals(Map.of("TCP", 3, "DNS", 2, "UDP", 1), counts);
    }

    @Test
    public void protocolBreakdownKeepsUnknownWhenTransportIsNull(@TempDir Path dir) throws Exception {
        Map<Object, Object> counts = protocolBreakdown(dir, List.of(packet(1, null, "UNKNOWN")));

        assertEquals(Map.of("UNKNOWN", 1), counts);
    }

    @Test
    public void protocolBreakdownLeavesRealAppProtoUnaffected(@TempDir Path dir) throws Exception {
        Map<Object, Object> counts = protocolBreakdown(dir, List.of(packet(1, "TCP", "TLS")));

        assertEquals(Map.of("TLS", 1), counts);
    }

    @Test
    public void everyIntentProducesPreparableSql(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T01:00:00Z");
        List<QuerySpec> specs = List.of(
                new QuerySpec(QueryIntent.LIST_PACKETS, List.of(), null, List.of(), 10),
                new QuerySpec(QueryIntent.LIST_HOSTS, List.of(), null, List.of(), 10),
                new QuerySpec(QueryIntent.COUNT, List.of(), null, List.of(), 10),
                new QuerySpec(QueryIntent.TOP_TALKERS, List.of(), null, List.of(), 10),
                new QuerySpec(QueryIntent.PORT_ACTIVITY, List.of(), null, List.of(), 10),
                new QuerySpec(QueryIntent.PROTOCOL_BREAKDOWN, List.of(), null, List.of(), 10),
                new QuerySpec(QueryIntent.DELAY_STATS, List.of(), null, List.of(), 10)
        );

        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            for (QuerySpec spec : specs) {
                CompiledQuery cq = compiler.compile(spec, "cap1", anchor, Role.ANALYST);
                try (Connection c = store.openReadOnly();
                     PreparedStatement stmt = c.prepareStatement(cq.sql())) {
                    assertNotNull(stmt, "failed to prepare SQL for " + spec.intent() + ": " + cq.sql());
                }
            }
        }
    }
}
