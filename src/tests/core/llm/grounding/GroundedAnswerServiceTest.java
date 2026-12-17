package core.llm.grounding;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import core.eval.GroundedAnswerEvaluator;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.ScriptedLlmClient;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.RejectReason;
import core.llm.query.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

public class GroundedAnswerServiceTest {

    private static PacketEvidence row(String captureId, long frameNo, Instant ts, String srcIp, int dstPort) {
        return new PacketEvidence(captureId, frameNo, ts, srcIp, "10.9.9.9", 1234, dstPort,
                "TCP", null, 60, 0.1, "", Map.of());
    }

    private static GroundedAnswerService serviceFor(SqliteEvidenceStore store, ScriptedLlmClient llm) {
        NlQueryService nlQueryService = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store);
        return new GroundedAnswerService(nlQueryService, new PromptBuilder(), new ClaimVerifier(), llm);
    }

    private static final String PORT22_QUERY_JSON =
            "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]," +
                    "\"time\":{\"relative\":\"PT10M\"},\"limit\":10}";

    @Test
    public void conditionCWithCorrectAnswerYieldsSupportedClaimsAndEvidenceInSecondRequest(@TempDir Path dir)
            throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(
                    "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 22\",\"kind\":\"FACT\"," +
                            "\"evidence\":[\"E1\"]}],\"insufficient_evidence\":[]}",
                    15, 25, 8, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm)
                    .explain("who connected on port 22?", Role.ANALYST, "cap1", Condition.C_GROUNDED);

            assertFalse(outcome.verified().isEmpty());
            assertTrue(outcome.verified().stream().allMatch(v -> v.label() == ClaimLabel.SUPPORTED));
            assertEquals(2, llm.requests().size());
            assertTrue(llm.requests().get(1).user().contains("<evidence>"));
        }
    }

    @Test
    public void conditionCWithWrongPortSurfacesOneContradictedClaim(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(
                    "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 23\",\"kind\":\"FACT\"," +
                            "\"evidence\":[\"E1\"]}],\"insufficient_evidence\":[]}",
                    15, 25, 8, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm)
                    .explain("who connected?", Role.ANALYST, "cap1", Condition.C_GROUNDED);

            long contradicted = outcome.verified().stream().filter(v -> v.label() == ClaimLabel.CONTRADICTED).count();
            assertEquals(1, contradicted);
        }
    }

    @Test
    public void conditionAHasNoEvidenceRowsAndEmptyVerified(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse("There were some matching packets.", 5, 10, 3, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm)
                    .explain("who connected on port 22?", Role.ANALYST, "cap1", Condition.A_UNGROUNDED);

            LlmRequest secondRequest = llm.requests().get(1);
            assertFalse(secondRequest.user().contains("10.0.0.5"));
            assertFalse(secondRequest.user().contains("dst_port"));
            assertTrue(outcome.verified().isEmpty());
        }
    }

    @Test
    public void rejectedQueryMakesOnlyOneLlmCall(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse("{\"intent\":\"UNSUPPORTED\",\"limit\":1}", 5, 5, 1, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm)
                    .explain("drop everything", Role.ANALYST, "cap1", Condition.C_GROUNDED);

            assertEquals(1, llm.requests().size());
            assertFalse(outcome.query().validation().ok());
            assertEquals(List.of(RejectReason.UNSUPPORTED_INTENT), outcome.query().validation().reasons());
        }
    }

    @Test
    public void timingsHaveAllFiveKeysAndTokensSummed(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(
                    "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 22\",\"kind\":\"FACT\"," +
                            "\"evidence\":[\"E1\"]}],\"insufficient_evidence\":[]}",
                    15, 25, 8, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm)
                    .explain("who connected on port 22?", Role.ANALYST, "cap1", Condition.C_GROUNDED);

            assertEquals(Set.of("query", "bundle", "llm_explain", "verify", "total"), outcome.timingsMs().keySet());
            assertEquals(25, outcome.inputTokens());
            assertEquals(45, outcome.outputTokens());
        }
    }

    private static final String A_B_ANSWER_JSON =
            "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 22\",\"kind\":\"FACT\",\"evidence\":[]}," +
                    "{\"text\":\"Likely an SSH login\",\"kind\":\"INTERPRETATION\",\"evidence\":[]}]," +
                    "\"insufficient_evidence\":[]}";
    private static final String C_ANSWER_JSON =
            "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 22\",\"kind\":\"FACT\",\"evidence\":[\"E1\"]}," +
                    "{\"text\":\"Likely an SSH login\",\"kind\":\"INTERPRETATION\",\"evidence\":[\"E1\"]}]," +
                    "\"insufficient_evidence\":[]}";

    private static String answerFor(Condition condition) {
        return condition == Condition.C_GROUNDED ? C_ANSWER_JSON : A_B_ANSWER_JSON;
    }

    @Test
    public void everyConditionParsesAndContentVerifiesButOnlyCCitationVerifies(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            for (Condition condition : Condition.values()) {
                ScriptedLlmClient llm = new ScriptedLlmClient();
                llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
                llm.enqueue(new LlmResponse(answerFor(condition), 15, 25, 8, "fake-model"));

                ExplanationOutcome outcome = serviceFor(store, llm)
                        .explain("who connected on port 22?", Role.ANALYST, "cap1", condition);

                assertNotNull(outcome.answer(), condition.name());
                assertFalse(outcome.answer().parseError(), condition.name());
                assertEquals(2, outcome.contentVerified().size(), condition.name());
                assertEquals(ClaimLabel.SUPPORTED, outcome.contentVerified().get(0).label(), condition.name());
                assertEquals(ClaimLabel.UNCHECKABLE, outcome.contentVerified().get(1).label(), condition.name());
                assertEquals(2, outcome.verified().size(), condition.name());
                ClaimLabel expectedCited = condition == Condition.C_GROUNDED ? ClaimLabel.SUPPORTED : ClaimLabel.UNSUPPORTED;
                assertEquals(expectedCited, outcome.verified().get(0).label(), condition.name());
            }
        }
    }

    @Test
    public void conditionANonJsonOutputIsParseErrorWithEmptyLists(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse("Host 10.0.0.5 connected on port 22.", 5, 10, 3, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm)
                    .explain("who connected on port 22?", Role.ANALYST, "cap1", Condition.A_UNGROUNDED);

            assertTrue(outcome.answer().parseError());
            assertTrue(outcome.verified().isEmpty());
            assertTrue(outcome.contentVerified().isEmpty());
        }
    }

    private static GroundedAnswerEvaluator.Summary runOneCase(SqliteEvidenceStore store)
            throws Exception {
        store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
        ScriptedLlmClient llm = new ScriptedLlmClient();
        for (Condition condition : Condition.values()) {
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answerFor(condition), 15, 25, 8, "fake-model"));
        }
        GroundedAnswerEvaluator.CaseItem item = new GroundedAnswerEvaluator.CaseItem(
                "c1", "cap1", "who connected on port 22?", Role.ANALYST, List.of(), true);
        return new GroundedAnswerEvaluator()
                .run(List.of(item), Map.of(), serviceFor(store, llm), 1);
    }

    @Test
    public void evaluatorReportsContentMetricsForEveryCondition(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            GroundedAnswerEvaluator.Summary summary = runOneCase(store);
            Map<Condition, Map<String, Double>> metrics = summary.metricsByCondition();

            assertEquals(Set.of(Condition.A_UNGROUNDED, Condition.B_RAW_CONTEXT, Condition.C_GROUNDED),
                    metrics.keySet());
            for (Map<String, Double> m : metrics.values()) {
                assertEquals(1.0, m.get("content_supported_pct"));
                assertTrue(m.containsKey("traceability_rate"));
                assertEquals(0.0, m.get("parse_error_rate"));
            }
            assertEquals(0.0, metrics.get(Condition.A_UNGROUNDED).get("traceability_rate"));
            assertEquals(1.0, metrics.get(Condition.C_GROUNDED).get("traceability_rate"));
            assertEquals(1.0, metrics.get(Condition.C_GROUNDED).get("supported_claim_pct"));
            assertFalse(metrics.get(Condition.A_UNGROUNDED).containsKey("supported_claim_pct"));
        }
    }

    @Test
    public void runCsvEndsWithContentColumnsAndHasOneRowPerRun(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            GroundedAnswerEvaluator.Summary summary = runOneCase(store);
            Path csv = dir.resolve("runs.csv");
            new GroundedAnswerEvaluator().writeRunCsv(summary, csv);

            List<String> lines = Files.readAllLines(csv);
            assertTrue(lines.get(0).endsWith(
                    ",total_ms,content_supported,content_unsupported,content_contradicted,parse_error"));
            assertEquals(4, lines.size());
            String aRow = lines.stream().filter(l -> l.contains(",A_UNGROUNDED,")).findFirst().orElseThrow();
            assertTrue(aRow.endsWith(",1,0,0,false"), aRow);
            // Citation-based columns are counted for A too: its uncited FACT is unsupported (MISSING_CITATION).
            String[] a = aRow.split(",");
            assertEquals("1", a[GroundedAnswerEvaluator.RUN_CSV_HEADER.indexOf("fact_claims")]);
            assertEquals("0", a[GroundedAnswerEvaluator.RUN_CSV_HEADER.indexOf("supported")]);
            assertEquals("1", a[GroundedAnswerEvaluator.RUN_CSV_HEADER.indexOf("unsupported")]);
        }
    }
}
