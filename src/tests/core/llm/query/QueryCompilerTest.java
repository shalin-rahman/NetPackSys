package core.llm.query;

import core.evidence.SqliteEvidenceStore;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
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

        CompiledQuery cq = compiler.compile(spec, "cap1", anchor);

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

        CompiledQuery cq = compiler.compile(spec, "cap1", Instant.now());

        assertFalse(cq.sql().contains("OR 1=1"), cq.sql());
        assertFalse(cq.sql().contains("x'"), cq.sql());
        assertTrue(cq.params().contains("x' OR 1=1"));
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
                CompiledQuery cq = compiler.compile(spec, "cap1", anchor);
                try (Connection c = store.openReadOnly();
                     PreparedStatement stmt = c.prepareStatement(cq.sql())) {
                    assertNotNull(stmt, "failed to prepare SQL for " + spec.intent() + ": " + cq.sql());
                }
            }
        }
    }
}
