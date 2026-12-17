package core.llm.query;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.ScriptedLlmClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class NlQueryServiceTest {

    private static PacketEvidence row(String captureId, long frameNo, Instant ts, String srcIp, int dstPort) {
        return new PacketEvidence(captureId, frameNo, ts, srcIp, "10.9.9.9", 1234, dstPort,
                "TCP", null, 60, 0.1, "", Map.of());
    }

    private NlQueryService serviceFor(SqliteEvidenceStore store, ScriptedLlmClient llm) {
        return new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store);
    }

    @Test
    public void validPort22JsonReturnsMatchingHosts(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(
                    row("cap1", 1, anchor, "10.0.0.5", 22),
                    row("cap1", 2, anchor, "10.0.0.6", 22),
                    row("cap1", 3, anchor, "10.0.0.7", 80)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(
                    "{\"intent\":\"LIST_HOSTS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]," +
                            "\"time\":{\"relative\":\"PT10M\"},\"group_by\":[\"src_ip\"],\"limit\":100}",
                    10, 20, 5, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("who contacted port 22?", Role.ANALYST, "cap1");

            assertTrue(outcome.validation().ok());
            assertNotNull(outcome.result());
            List<String> hosts = outcome.result().rows().stream().map(r -> (String) r.get(0)).toList();
            assertTrue(hosts.containsAll(List.of("10.0.0.5", "10.0.0.6")));
            assertFalse(hosts.contains("10.0.0.7"));
        }
    }

    @Test
    public void jsonWrappedInCodeFencesIsStillParsed(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(
                    "Sure, here is the query:\n```json\n{\"intent\":\"COUNT\",\"limit\":10}\n```",
                    5, 5, 1, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("how many packets?", Role.ANALYST, "cap1");

            assertTrue(outcome.validation().ok(), outcome.validation().reasons().toString());
            assertNotNull(outcome.spec());
            assertEquals(QueryIntent.COUNT, outcome.spec().intent());
            assertNotNull(outcome.result());
        }
    }

    @Test
    public void nonJsonLlmOutputIsMalformedJsonAndNothingExecutes(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, Instant.now(), "10.0.0.1", 80)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse("DROP TABLE packets;", 5, 5, 1, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("delete everything", Role.ANALYST, "cap1");

            assertFalse(outcome.validation().ok());
            assertEquals(List.of(RejectReason.MALFORMED_JSON), outcome.validation().reasons());
            assertNull(outcome.result());
            assertEquals(1, store.count("cap1"));
        }
    }

    @Test
    public void unsupportedIntentIsRejected(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse("{\"intent\":\"UNSUPPORTED\",\"limit\":1}", 5, 5, 1, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("drop the table", Role.ANALYST, "cap1");

            assertFalse(outcome.validation().ok());
            assertEquals(List.of(RejectReason.UNSUPPORTED_INTENT), outcome.validation().reasons());
            assertNull(outcome.result());
        }
    }

    @Test
    public void viewerUsingInfoFieldIsForbiddenAndNotExecuted(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, Instant.now(), "10.0.0.1", 80)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(
                    "{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"GET\"}],\"limit\":10}",
                    5, 5, 1, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("count GET requests", Role.VIEWER, "cap1");

            assertFalse(outcome.validation().ok());
            assertEquals(List.of(RejectReason.FORBIDDEN_FIELD_FOR_ROLE), outcome.validation().reasons());
            assertNull(outcome.result());
            assertEquals(1, store.count("cap1"));
        }
    }

    @Test
    public void recordedRequestHasZeroTemperatureAndListsAllFields(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse("{\"intent\":\"COUNT\",\"limit\":10}", 5, 5, 1, "fake-model"));

            serviceFor(store, llm).ask("how many packets?", Role.ANALYST, "cap1");

            assertEquals(1, llm.requests().size());
            LlmRequest recorded = llm.requests().get(0);
            assertEquals(0.0, recorded.temperature());
            for (String field : QueryPrompt.WHITELISTED_FIELDS) {
                assertTrue(recorded.system().contains(field), "system prompt missing field: " + field);
            }
        }
    }

    @Test
    public void timingsMsHasAllKeysIncludingLlmRepair(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse("{\"intent\":\"COUNT\",\"limit\":10}", 5, 5, 1, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("how many packets?", Role.ANALYST, "cap1");

            assertEquals(Set.of("llm", "llm_repair", "validate", "db", "total"), outcome.timingsMs().keySet());
            assertEquals(0L, outcome.timingsMs().get("llm_repair"));
        }
    }

    @Test
    public void viewerListPacketsNeverReturnsInfo(@TempDir Path dir) throws Exception {
        Instant ts = Instant.parse("2026-01-01T00:00:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(
                    new PacketEvidence("cap1", 1, ts, "10.0.0.1", "10.0.0.2", 50000, 80,
                            "TCP", "HTTP", 100, 1.0, "GET /login?token=abc", Map.of()),
                    new PacketEvidence("cap1", 2, ts, "10.0.0.1", "10.0.0.3", 50001, 443,
                            "TCP", "TLS", 100, 1.0, "example.com", Map.of("SNI", "example.com"))));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse("{\"intent\":\"LIST_PACKETS\",\"limit\":5}", 5, 5, 1, "fake-model"));

            NlQueryOutcome outcome = serviceFor(store, llm).ask("list the last 5 packets", Role.VIEWER, "cap1");

            assertTrue(outcome.validation().ok(), outcome.validation().reasons().toString());
            assertNotNull(outcome.result());
            assertEquals(2, outcome.result().rows().size());
            int infoIdx = outcome.result().columns().indexOf("info");
            assertTrue(infoIdx >= 0, outcome.result().columns().toString());
            for (List<Object> r : outcome.result().rows()) {
                assertNull(r.get(infoIdx), r.toString());
            }
        }
    }

    private static final String VALID_COUNT = "{\"intent\":\"COUNT\",\"filters\":[],\"limit\":10}";

    private static LlmResponse resp(String text, int in, int out) {
        return new LlmResponse(text, in, out, 1, "fake-model");
    }

    private NlQueryService serviceFor(SqliteEvidenceStore store, ScriptedLlmClient llm, NlQueryOptions options) {
        return new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store, options);
    }

    @Test
    public void jsonRepairFixesUnknownFieldWithOneExtraCall(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, Instant.now(), "10.0.0.1", 80)));
            ScriptedLlmClient llm = new ScriptedLlmClient()
                    .enqueue(resp("{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"colour\",\"op\":\"=\",\"value\":\"x\"}],\"limit\":10}", 5, 5))
                    .enqueue(resp(VALID_COUNT, 5, 5));

            NlQueryOutcome outcome = serviceFor(store, llm, NlQueryOptions.jsonRepair()).ask("how many?", Role.ANALYST, "cap1");

            assertNotNull(outcome.result());
            assertEquals(1, outcome.repairAttempts());
            assertTrue(outcome.firstRejectReasons().contains(RejectReason.UNKNOWN_FIELD));
            assertTrue(outcome.validation().ok());
            assertEquals(VALID_COUNT, outcome.rawLlmOutput());
            assertEquals(2, llm.requests().size());
        }
    }

    @Test
    public void jsonRepairNeverRepairsSqlFragment(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient()
                    .enqueue(resp("{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"x'; DROP TABLE packets\"}],\"limit\":10}", 5, 5))
                    .enqueue(resp(VALID_COUNT, 5, 5));

            NlQueryOutcome outcome = serviceFor(store, llm, NlQueryOptions.jsonRepair()).ask("drop it", Role.ANALYST, "cap1");

            assertTrue(outcome.validation().reasons().contains(RejectReason.SQL_FRAGMENT));
            assertEquals(1, llm.requests().size());
            assertEquals(0, outcome.repairAttempts());
            assertNull(outcome.result());
        }
    }

    @Test
    public void jsonRepairNeverRepairsForbiddenFieldForViewer(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient()
                    .enqueue(resp("{\"intent\":\"COUNT\",\"filters\":[{\"field\":\"info\",\"op\":\"=\",\"value\":\"x\"}],\"limit\":10}", 5, 5))
                    .enqueue(resp(VALID_COUNT, 5, 5));

            NlQueryOutcome outcome = serviceFor(store, llm, NlQueryOptions.jsonRepair()).ask("info?", Role.VIEWER, "cap1");

            assertEquals(List.of(RejectReason.FORBIDDEN_FIELD_FOR_ROLE), outcome.validation().reasons());
            assertEquals(1, llm.requests().size());
            assertEquals(0, outcome.repairAttempts());
            assertNull(outcome.result());
        }
    }

    @Test
    public void baselineMakesOneCallOnInvalidOutput(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient()
                    .enqueue(resp("{\"intent\":\"COUNT\"}", 5, 5))
                    .enqueue(resp(VALID_COUNT, 5, 5));

            NlQueryOutcome outcome = serviceFor(store, llm, NlQueryOptions.baseline()).ask("how many?", Role.ANALYST, "cap1");

            assertFalse(outcome.validation().ok());
            assertEquals(1, llm.requests().size());
            assertEquals(0, outcome.repairAttempts());
            assertEquals(outcome.validation().reasons(), outcome.firstRejectReasons());
            assertNull(outcome.result());
        }
    }

    @Test
    public void repairSumsTokensAndRecordsRepairTiming(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient()
                    .enqueue(resp("{\"intent\":\"COUNT\"}", 10, 20))
                    .enqueue(resp(VALID_COUNT, 3, 4));

            NlQueryOutcome outcome = serviceFor(store, llm, NlQueryOptions.jsonRepair()).ask("how many?", Role.ANALYST, "cap1");

            assertEquals(13, outcome.inputTokens());
            assertEquals(24, outcome.outputTokens());
            assertTrue(outcome.timingsMs().containsKey("llm_repair"));
            assertTrue(outcome.timingsMs().get("llm_repair") >= 0);
            assertFalse(outcome.firstRejectReasons().isEmpty());
        }
    }

    @Test
    public void repairCallFailureKeepsFirstAttempt(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            String first = "{\"intent\":\"COUNT\"}";
            ScriptedLlmClient llm = new ScriptedLlmClient().enqueue(resp(first, 5, 5)); // repair call throws

            NlQueryOutcome outcome = serviceFor(store, llm, NlQueryOptions.jsonRepair()).ask("how many?", Role.ANALYST, "cap1");

            assertEquals(2, llm.requests().size());
            assertEquals(1, outcome.repairAttempts());
            assertEquals(first, outcome.rawLlmOutput());
            assertEquals(List.of(RejectReason.LIMIT_MISSING), outcome.validation().reasons());
            assertEquals(outcome.validation().reasons(), outcome.firstRejectReasons());
            assertNull(outcome.result());
        }
    }

    @Test
    public void jsonOutputFlagFollowsOptions(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            for (NlQueryOptions options : List.of(NlQueryOptions.baseline(), NlQueryOptions.jsonOnly(), NlQueryOptions.jsonRepair())) {
                ScriptedLlmClient llm = new ScriptedLlmClient()
                        .enqueue(resp("{\"intent\":\"COUNT\"}", 1, 1))
                        .enqueue(resp(VALID_COUNT, 1, 1));
                serviceFor(store, llm, options).ask("how many?", Role.ANALYST, "cap1");
                for (LlmRequest r : llm.requests()) {
                    assertEquals(options.jsonOutput(), r.jsonOutput(), options.toString());
                    assertEquals(QueryPrompt.systemPrompt(), r.system());
                }
            }
        }
    }

    @Test
    public void optionsClampMaxRepairs() {
        assertEquals(1, new NlQueryOptions(true, 5).maxRepairs());
        assertEquals(0, new NlQueryOptions(true, -2).maxRepairs());
    }
}
