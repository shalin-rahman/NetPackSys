package core.llm.query;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class ReadOnlyExecutorTest {

    private final QueryCompiler compiler = new QueryCompiler();

    private static PacketEvidence row(String captureId, long frameNo, String srcIp, int dstPort) {
        return new PacketEvidence(captureId, frameNo, Instant.parse("2026-01-01T00:00:00Z"),
                srcIp, "10.9.9.9", 1234, dstPort, "TCP", null, 60, 0.1, "", Map.of());
    }

    @Test
    public void portScanLast10MinSrcIpsMatchTruth(@TempDir Path dir) throws Exception {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.portScan22(321);

        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(scenario.rows());

            Instant windowStart = (Instant) scenario.truth().get("windowStart");
            Instant windowEnd = (Instant) scenario.truth().get("windowEnd");
            @SuppressWarnings("unchecked")
            Set<String> expected = (Set<String>) scenario.truth().get("hostsContactingPort22");

            QuerySpec spec = new QuerySpec(QueryIntent.LIST_HOSTS,
                    List.of(new Filter("dst_port", "=", 22)),
                    new TimeWindow(null, windowStart, windowEnd),
                    List.of(), 10);

            CompiledQuery cq = compiler.compile(spec, scenario.id(), windowEnd, Role.ANALYST);
            ReadOnlyExecutor executor = new ReadOnlyExecutor(store);
            QueryResult result = executor.run(cq);

            Set<String> actual = new LinkedHashSet<>();
            for (List<Object> r : result.rows()) {
                actual.add((String) r.get(0));
            }
            assertEquals(expected, actual);
        }
    }

    @Test
    public void handcraftedWriteStatementThrowsAndLeavesDataUnchanged(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("capX", 1, "10.0.0.1", 80), row("capX", 2, "10.0.0.2", 80)));

            ReadOnlyExecutor executor = new ReadOnlyExecutor(store);
            CompiledQuery malicious = new CompiledQuery("DELETE FROM packets", List.of());

            assertThrows(SQLException.class, () -> executor.run(malicious));
            assertEquals(2, store.count("capX"));
        }
    }

    @Test
    public void topTalkersLimit3ReturnsDescendingCounts(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            List<PacketEvidence> rows = new ArrayList<>();
            long frameNo = 1;
            for (int i = 0; i < 5; i++) rows.add(row("capX", frameNo++, "10.0.0.1", 80));
            for (int i = 0; i < 3; i++) rows.add(row("capX", frameNo++, "10.0.0.2", 80));
            for (int i = 0; i < 4; i++) rows.add(row("capX", frameNo++, "10.0.0.3", 80));
            for (int i = 0; i < 1; i++) rows.add(row("capX", frameNo++, "10.0.0.4", 80));
            store.insertAll(rows);

            QuerySpec spec = new QuerySpec(QueryIntent.TOP_TALKERS, List.of(), null, List.of(), 3);
            CompiledQuery cq = compiler.compile(spec, "capX", Instant.now(), Role.ANALYST);
            ReadOnlyExecutor executor = new ReadOnlyExecutor(store);
            QueryResult result = executor.run(cq);

            assertEquals(3, result.rows().size());
            long previous = Long.MAX_VALUE;
            for (List<Object> r : result.rows()) {
                long count = ((Number) r.get(1)).longValue();
                assertTrue(count <= previous, "counts should be non-increasing");
                previous = count;
            }
        }
    }
}
