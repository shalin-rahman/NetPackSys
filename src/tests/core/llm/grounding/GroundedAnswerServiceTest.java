package core.llm.grounding;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import core.eval.GroundedAnswerEvaluator;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.ScriptedLlmClient;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryResult;
import core.llm.query.QuerySpec;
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

            assertEquals(Set.of("query", "bundle", "llm_explain", "llm_revise", "verify", "total"),
                    outcome.timingsMs().keySet());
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
        return condition == Condition.C_GROUNDED || condition == Condition.D_REVISED
                ? C_ANSWER_JSON : A_B_ANSWER_JSON;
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
                ClaimLabel expectedCited = answerFor(condition).equals(C_ANSWER_JSON)
                        ? ClaimLabel.SUPPORTED : ClaimLabel.UNSUPPORTED;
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

            assertEquals(Set.of(Condition.values()),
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
                    ",total_ms,content_supported,content_unsupported,content_contradicted,parse_error,"
                            + "revised,initial_supported,initial_unsupported,initial_contradicted"));
            assertEquals(5, lines.size());
            String aRow = lines.stream().filter(l -> l.contains(",A_UNGROUNDED,")).findFirst().orElseThrow();
            assertTrue(aRow.endsWith(",1,0,0,false,false,0,1,0"), aRow);
            // Citation-based columns are counted for A too: its uncited FACT is unsupported (MISSING_CITATION).
            String[] a = aRow.split(",");
            assertEquals("1", a[GroundedAnswerEvaluator.RUN_CSV_HEADER.indexOf("fact_claims")]);
            assertEquals("0", a[GroundedAnswerEvaluator.RUN_CSV_HEADER.indexOf("supported")]);
            assertEquals("1", a[GroundedAnswerEvaluator.RUN_CSV_HEADER.indexOf("unsupported")]);
        }
    }

    // ---- T24: oracle evidence ----

    private static QueryResult port22Result() {
        return new QueryResult(List.of("frame_no", "src_ip", "dst_port"),
                List.of(List.of(1L, "10.0.0.5", 22)), List.of(1L), 0);
    }

    @Test
    public void explainWithEvidenceMakesOneLlmCallWithSyntheticQueryOutcome(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(C_ANSWER_JSON, 15, 25, 8, "fake-model"));
            QuerySpec gold = QuerySpec.fromJson(PORT22_QUERY_JSON);
            QueryResult evidence = port22Result();

            ExplanationOutcome outcome = serviceFor(store, llm).explainWithEvidence(
                    "who connected on port 22?", Role.ANALYST, "cap1", Condition.C_GROUNDED, gold, evidence);

            assertEquals(1, llm.requests().size());
            assertTrue(llm.requests().get(0).user().contains("10.0.0.5"));
            assertEquals("", outcome.query().rawLlmOutput());
            assertSame(gold, outcome.query().spec());
            assertTrue(outcome.query().validation().ok());
            assertSame(evidence, outcome.query().result());
            assertEquals(0, outcome.query().inputTokens());
            assertEquals(15, outcome.inputTokens());
            assertEquals(25, outcome.outputTokens());
            assertEquals(Set.of("query", "bundle", "llm_explain", "llm_revise", "verify", "total"),
                    outcome.timingsMs().keySet());
            assertEquals(ClaimLabel.SUPPORTED, outcome.verified().get(0).label());
        }
    }

    @Test
    public void explainWithNullOrEmptyEvidenceGivesEmptyBundleAndParsesInsufficientEvidence(@TempDir Path dir)
            throws Exception {
        String insufficient = "{\"claims\":[],\"insufficient_evidence\":[\"No evidence rows about user intent\"]}";
        QueryResult empty = new QueryResult(List.of("frame_no"), List.of(), List.of(), 0);
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            for (QueryResult evidence : java.util.Arrays.asList(null, empty)) {
                ScriptedLlmClient llm = new ScriptedLlmClient();
                llm.enqueue(new LlmResponse(insufficient, 5, 5, 1, "fake-model"));

                ExplanationOutcome outcome = serviceFor(store, llm).explainWithEvidence(
                        "what was the intent?", Role.VIEWER, "cap1", Condition.C_GROUNDED, null, evidence);

                assertEquals(1, llm.requests().size());
                assertNotNull(outcome.bundle());
                assertTrue(outcome.bundle().items().isEmpty());
                assertNotNull(outcome.query().result());
                assertFalse(outcome.answer().parseError());
                assertEquals(List.of("No evidence rows about user intent"), outcome.answer().insufficientEvidence());
            }
        }
    }

    private static GroundedAnswerEvaluator.Summary runOracle(SqliteEvidenceStore store, ScriptedLlmClient llm,
            List<GroundedAnswerEvaluator.CaseItem> cases, int repeats) {
        return new GroundedAnswerEvaluator().run(cases, Map.of(), serviceFor(store, llm), repeats,
                GroundedAnswerEvaluator.EvidenceMode.ORACLE, new QueryCompiler(), new ReadOnlyExecutor(store), store);
    }

    @Test
    public void oracleRunMakesOnlyExplanationCallsAndTagsRowsOracle(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
            ScriptedLlmClient llm = new ScriptedLlmClient();
            for (int i = 0; i < 2 * 3 * 2 + 2; i++) {
                llm.enqueue(new LlmResponse(C_ANSWER_JSON, 15, 25, 8, "fake-model"));
            }
            List<GroundedAnswerEvaluator.CaseItem> cases = List.of(
                    new GroundedAnswerEvaluator.CaseItem("c1", "cap1", "who connected on port 22?", Role.ANALYST,
                            List.of(), true, PORT22_QUERY_JSON),
                    new GroundedAnswerEvaluator.CaseItem("c2", "cap1", "what was the intent?", Role.VIEWER,
                            List.of(), false, null));

            GroundedAnswerEvaluator.Summary summary = runOracle(store, llm, cases, 2);

            // c2 has an empty bundle, so D's E1 citation is UNKNOWN_ID: one revision per repetition.
            assertEquals(14, llm.requests().size()); // A, B, C: 12 explanations; D: 2 revisions
            assertTrue(llm.requests().stream().noneMatch(r -> r.system().contains("query compiler")));
            assertEquals(16, summary.runs().size());
            assertEquals(0, summary.skippedCases());
            assertEquals(GroundedAnswerEvaluator.EvidenceMode.ORACLE, summary.evidenceMode());

            Path csv = dir.resolve("runs.csv");
            new GroundedAnswerEvaluator().writeRunCsv(summary, csv);
            List<String> lines = Files.readAllLines(csv);
            int modeCol = List.of(lines.get(0).split(",")).indexOf("evidence_mode");
            assertTrue(modeCol >= 0, lines.get(0));
            assertEquals(17, lines.size());
            for (String line : lines.subList(1, lines.size())) {
                assertEquals("ORACLE", line.split(",")[modeCol], line);
            }
        }
    }

    @Test
    public void oracleRunSkipsCaseWithInvalidGoldQuery(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
            ScriptedLlmClient llm = new ScriptedLlmClient();
            for (int i = 0; i < 4; i++) {
                llm.enqueue(new LlmResponse(C_ANSWER_JSON, 15, 25, 8, "fake-model"));
            }
            List<GroundedAnswerEvaluator.CaseItem> cases = List.of(
                    new GroundedAnswerEvaluator.CaseItem("bad", "cap1", "q", Role.VIEWER, List.of(), true,
                            "{\"intent\":\"LIST_HOSTS\",\"group_by\":[\"app.SNI\"],\"limit\":10}"),
                    new GroundedAnswerEvaluator.CaseItem("c1", "cap1", "who connected on port 22?", Role.ANALYST,
                            List.of(), true, PORT22_QUERY_JSON));

            GroundedAnswerEvaluator.Summary summary = assertDoesNotThrow(() -> runOracle(store, llm, cases, 1));

            assertEquals(1, summary.skippedCases());
            assertEquals(4, summary.runs().size());
            assertTrue(summary.runs().stream().allMatch(r -> r.caseItem().id().equals("c1")));
        }
    }

    @Test
    public void summaryCsvHeaderHasEvidenceMode(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            GroundedAnswerEvaluator.Summary summary = runOneCase(store);
            Path csv = dir.resolve("summary.csv");
            new GroundedAnswerEvaluator().writeSummaryCsv(summary, csv);

            List<String> lines = Files.readAllLines(csv);
            assertEquals("condition,evidence_mode,metric,value", lines.get(0));
            assertTrue(lines.get(1).startsWith("A_UNGROUNDED,END_TO_END,"), lines.get(1));
        }
    }

    // ---- T25: condition D (verify, then revise) ----

    private static String answer(String... ports) {
        StringBuilder sb = new StringBuilder("{\"claims\":[");
        for (int i = 0; i < ports.length; i++) {
            sb.append(i > 0 ? "," : "").append("{\"text\":\"Host 10.0.0.5 connected on port ").append(ports[i])
                    .append("\",\"kind\":\"FACT\",\"evidence\":[\"E1\"]}");
        }
        return sb.append("],\"insufficient_evidence\":[]}").toString();
    }

    private static ExplanationOutcome explainD(SqliteEvidenceStore store, ScriptedLlmClient llm) throws Exception {
        store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
        return serviceFor(store, llm).explain("who connected on port 22?", Role.ANALYST, "cap1", Condition.D_REVISED);
    }

    @Test
    public void dRevisesAContradictedClaimAndKeepsTheInitialVerification(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answer("23"), 15, 25, 8, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 7, 9, 4, "fake-model"));

            ExplanationOutcome outcome = explainD(store, llm);

            assertEquals(3, llm.requests().size());
            assertTrue(llm.requests().get(2).user().contains("Host 10.0.0.5 connected on port 23"));
            assertTrue(outcome.revised());
            assertEquals(Condition.D_REVISED, outcome.condition());
            assertFalse(outcome.verified().isEmpty());
            assertTrue(outcome.verified().stream().allMatch(v -> v.label() == ClaimLabel.SUPPORTED));
            assertEquals(ClaimLabel.SUPPORTED, outcome.contentVerified().get(0).label());
            assertEquals(ClaimLabel.CONTRADICTED, outcome.initialVerified().get(0).label());
            assertTrue(outcome.initialAnswer().claims().get(0).text().endsWith("port 23"));
            assertEquals(answer("22"), outcome.rawLlmOutput());
        }
    }

    @Test
    public void dWithAllSupportedMakesNoRevisionCall(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 15, 25, 8, "fake-model"));
            llm.enqueue(new LlmResponse(answer("99"), 7, 9, 4, "fake-model"));

            ExplanationOutcome outcome = explainD(store, llm);

            assertEquals(2, llm.requests().size());
            assertFalse(outcome.revised());
            assertSame(outcome.initialAnswer(), outcome.answer());
            assertEquals(outcome.initialVerified(), outcome.verified());
            assertEquals(0L, outcome.timingsMs().get("llm_revise"));
        }
    }

    @Test
    public void dStillBadAfterRevisionMakesExactlyOneRevisionCall(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answer("23"), 15, 25, 8, "fake-model"));
            llm.enqueue(new LlmResponse(answer("24"), 7, 9, 4, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 7, 9, 4, "fake-model"));

            ExplanationOutcome outcome = explainD(store, llm);

            assertEquals(3, llm.requests().size());
            assertTrue(outcome.revised());
            assertEquals(1, outcome.verified().size());
            assertEquals(ClaimLabel.CONTRADICTED, outcome.verified().get(0).label());
            assertTrue(outcome.answer().claims().get(0).text().endsWith("port 24"));
        }
    }

    @Test
    public void dKeepsInitialAnswerWhenRevisionIsNotJsonOrFails(@TempDir Path dir) throws Exception {
        for (boolean revisionThrows : List.of(false, true)) {
            try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence-" + revisionThrows + ".db"))) {
                ScriptedLlmClient llm = new ScriptedLlmClient();
                llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
                llm.enqueue(new LlmResponse(answer("23"), 15, 25, 8, "fake-model"));
                if (!revisionThrows) {
                    llm.enqueue(new LlmResponse("Sorry, host 10.0.0.5 used port 22.", 7, 9, 4, "fake-model"));
                }

                ExplanationOutcome outcome = assertDoesNotThrow(() -> explainD(store, llm));

                assertEquals(3, llm.requests().size());
                assertFalse(outcome.revised());
                assertSame(outcome.initialAnswer(), outcome.answer());
                assertEquals(answer("23"), outcome.rawLlmOutput());
                assertEquals(ClaimLabel.CONTRADICTED, outcome.verified().get(0).label());
                assertTrue(outcome.timingsMs().containsKey("llm_revise"));
            }
        }
    }

    @Test
    public void tokensSumOverAllCallsAndEveryConditionHasLlmReviseTiming(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answer("23"), 15, 25, 8, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 7, 9, 4, "fake-model"));

            ExplanationOutcome d = explainD(store, llm);

            assertEquals(10 + 15 + 7, d.inputTokens());
            assertEquals(20 + 25 + 9, d.outputTokens());
            for (Condition condition : Condition.values()) {
                ScriptedLlmClient each = new ScriptedLlmClient();
                each.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
                each.enqueue(new LlmResponse(answerFor(condition), 15, 25, 8, "fake-model"));
                ExplanationOutcome outcome = serviceFor(store, each)
                        .explain("who connected on port 22?", Role.ANALYST, "cap1", condition);
                assertTrue(outcome.timingsMs().containsKey("llm_revise"), condition.name());
                assertFalse(outcome.revised(), condition.name());
                assertSame(outcome.answer(), outcome.initialAnswer(), condition.name());
            }
            ScriptedLlmClient rejected = new ScriptedLlmClient();
            rejected.enqueue(new LlmResponse("{\"intent\":\"UNSUPPORTED\",\"limit\":1}", 5, 5, 1, "fake-model"));
            ExplanationOutcome r = serviceFor(store, rejected)
                    .explain("drop everything", Role.ANALYST, "cap1", Condition.D_REVISED);
            assertEquals(1, rejected.requests().size());
            assertEquals(0L, r.timingsMs().get("llm_revise"));
            assertFalse(r.revised());
        }
    }

    @Test
    public void dThroughExplainWithEvidenceRevisesToo(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(answer("23"), 15, 25, 8, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 7, 9, 4, "fake-model"));

            ExplanationOutcome outcome = serviceFor(store, llm).explainWithEvidence("who connected on port 22?",
                    Role.ANALYST, "cap1", Condition.D_REVISED, QuerySpec.fromJson(PORT22_QUERY_JSON), port22Result());

            assertEquals(2, llm.requests().size());
            assertTrue(outcome.revised());
            assertEquals(ClaimLabel.SUPPORTED, outcome.verified().get(0).label());
            assertEquals(ClaimLabel.CONTRADICTED, outcome.initialVerified().get(0).label());
            assertEquals(22, outcome.inputTokens());
        }
    }

    // ---- D reuses C's answer ----

    @Test
    public void reviseStartsFromCsAnswerAndOnlyMakesTheRevisionCall(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answer("23"), 15, 25, 8, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 7, 9, 4, "fake-model"));
            store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
            GroundedAnswerService service = serviceFor(store, llm);
            ExplanationOutcome c = service.explain("who connected on port 22?", Role.ANALYST, "cap1",
                    Condition.C_GROUNDED);

            ExplanationOutcome d = service.revise(c);

            assertEquals(3, llm.requests().size());
            assertEquals(Condition.D_REVISED, d.condition());
            assertTrue(d.revised());
            assertEquals(c.answer(), d.initialAnswer());
            assertEquals(c.verified(), d.initialVerified());
            assertEquals(ClaimLabel.SUPPORTED, d.verified().get(0).label());
            assertEquals(c.inputTokens() + 7, d.inputTokens());
        }
    }

    @Test
    public void reviseWithNothingFlaggedEqualsC(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            ScriptedLlmClient llm = new ScriptedLlmClient();
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(answer("22"), 15, 25, 8, "fake-model"));
            store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
            GroundedAnswerService service = serviceFor(store, llm);
            ExplanationOutcome c = service.explain("who connected on port 22?", Role.ANALYST, "cap1",
                    Condition.C_GROUNDED);

            ExplanationOutcome d = service.revise(c);

            assertEquals(2, llm.requests().size());
            assertEquals(Condition.D_REVISED, d.condition());
            assertFalse(d.revised());
            assertEquals(c.answer(), d.answer());
            assertEquals(c.timingsMs(), d.timingsMs());
        }
    }

    /** C answers 1/2 supported; D starts from that answer and its revision makes both supported. */
    private static GroundedAnswerEvaluator.Summary runOneCaseWithRevision(SqliteEvidenceStore store)
            throws Exception {
        store.insertAll(List.of(row("cap1", 1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
        ScriptedLlmClient llm = new ScriptedLlmClient();
        for (Condition condition : List.of(Condition.A_UNGROUNDED, Condition.B_RAW_CONTEXT, Condition.C_GROUNDED)) {
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(condition == Condition.C_GROUNDED ? answer("22", "23") : A_B_ANSWER_JSON,
                    15, 25, 8, "fake-model"));
        }
        llm.enqueue(new LlmResponse(answer("22", "22"), 7, 9, 4, "fake-model"));
        GroundedAnswerEvaluator.CaseItem item = new GroundedAnswerEvaluator.CaseItem(
                "c1", "cap1", "who connected on port 22?", Role.ANALYST, List.of(), true);
        return new GroundedAnswerEvaluator().run(List.of(item), Map.of(), serviceFor(store, llm), 1);
    }

    @Test
    public void evaluatorReportsRevisionRateAndCToDDeltas(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            GroundedAnswerEvaluator.Summary summary = runOneCaseWithRevision(store);
            Map<Condition, Map<String, Double>> metrics = summary.metricsByCondition();

            assertEquals(0.5, metrics.get(Condition.C_GROUNDED).get("supported_claim_pct"));
            assertEquals(1.0, metrics.get(Condition.D_REVISED).get("supported_claim_pct"));
            assertEquals(1.0, metrics.get(Condition.D_REVISED).get("revision_rate"));
            assertFalse(metrics.get(Condition.C_GROUNDED).containsKey("revision_rate"));
            Map<String, Double> delta = GroundedAnswerEvaluator.deltaCToD(summary);
            assertEquals(0.5, delta.get("delta_supported_claim_pct"));
            assertEquals(0.5, delta.get("delta_content_supported_pct"));
            assertEquals(0.0, delta.get("delta_traceability_rate"));
            assertEquals(-0.5, delta.get("delta_contradiction_rate"));

            Path csv = dir.resolve("summary.csv");
            new GroundedAnswerEvaluator().writeSummaryCsv(summary, csv);
            List<String> lines = Files.readAllLines(csv);
            for (String prefix : List.of("A_UNGROUNDED,", "B_RAW_CONTEXT,", "C_GROUNDED,", "D_REVISED,")) {
                assertTrue(lines.stream().anyMatch(l -> l.startsWith(prefix)), prefix);
            }
            assertTrue(lines.contains("DELTA_C_TO_D,END_TO_END,delta_supported_claim_pct,0.5"), lines.toString());
            assertTrue(lines.contains("DELTA_C_TO_D,END_TO_END,delta_contradiction_rate,-0.5"), lines.toString());
        }
    }

    @Test
    public void runCsvHasARowPerConditionIncludingDAndInitialCounts(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            GroundedAnswerEvaluator.Summary summary = runOneCaseWithRevision(store);
            Path csv = dir.resolve("runs.csv");
            new GroundedAnswerEvaluator().writeRunCsv(summary, csv);

            List<String> lines = Files.readAllLines(csv);
            List<String> header = GroundedAnswerEvaluator.RUN_CSV_HEADER;
            assertEquals(String.join(",", header), lines.get(0));
            assertEquals(List.of("revised", "initial_supported", "initial_unsupported", "initial_contradicted"),
                    header.subList(header.size() - 4, header.size()));
            assertEquals(1 + Condition.values().length, lines.size());
            String[] d = lines.stream().filter(l -> l.contains(",D_REVISED,")).findFirst().orElseThrow().split(",");
            assertEquals(header.size(), d.length);
            assertEquals(header.indexOf("llm_explain_ms") + 1, header.indexOf("llm_revise_ms"));
            assertTrue(Long.parseLong(d[header.indexOf("llm_revise_ms")]) >= 0);
            assertEquals("2", d[header.indexOf("supported")]);
            assertEquals("true", d[header.indexOf("revised")]);
            assertEquals("1", d[header.indexOf("initial_supported")]);
            assertEquals("0", d[header.indexOf("initial_unsupported")]);
            assertEquals("1", d[header.indexOf("initial_contradicted")]);
            String[] c = lines.stream().filter(l -> l.contains(",C_GROUNDED,")).findFirst().orElseThrow().split(",");
            assertEquals("false", c[header.indexOf("revised")]);
            assertEquals("1", c[header.indexOf("initial_supported")]);
        }
    }
}
