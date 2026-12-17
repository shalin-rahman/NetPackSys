package core.eval;

import core.eval.GroundedAnswerEvaluator.CaseItem;
import core.eval.GroundedAnswerEvaluator.Summary;
import core.eval.GroundedAnswerMetrics.CaseResult;
import core.eval.GroundedAnswerMetrics.ClaimResult;
import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmResponse;
import core.llm.ScriptedLlmClient;
import core.llm.grounding.Claim;
import core.llm.grounding.ClaimLabel;
import core.llm.grounding.ClaimVerifier;
import core.llm.grounding.GroundedAnswerService;
import core.llm.grounding.PromptBuilder;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GroundedAnswerMetricsTest {

    // 1. Each metric on hand-built inputs equals the hand-computed value.
    @Test
    void metricsMatchHandComputedValues() {
        List<ClaimResult> claims = List.of(
                new ClaimResult(Claim.Kind.FACT, ClaimLabel.SUPPORTED, true),
                new ClaimResult(Claim.Kind.FACT, ClaimLabel.SUPPORTED, true),
                new ClaimResult(Claim.Kind.FACT, ClaimLabel.UNSUPPORTED, false),
                new ClaimResult(Claim.Kind.FACT, ClaimLabel.CONTRADICTED, true),
                new ClaimResult(Claim.Kind.FACT, ClaimLabel.UNCHECKABLE, true),
                new ClaimResult(Claim.Kind.INTERPRETATION, ClaimLabel.UNCHECKABLE, false));

        // 5 FACT claims total; 4 of them "checkable" (all but the UNCHECKABLE one).
        assertEquals(2.0 / 4, GroundedAnswerMetrics.supportedClaimPct(claims), 1e-9);
        assertEquals(1.0 / 5, GroundedAnswerMetrics.unsupportedClaimPct(claims), 1e-9);
        assertEquals(1.0 / 5, GroundedAnswerMetrics.contradictionRate(claims), 1e-9);
        assertEquals(4.0 / 5, GroundedAnswerMetrics.traceabilityRate(claims), 1e-9);
        // T23: the content-check rate keeps UNCHECKABLE FACTs in the denominator, like the other rates.
        assertEquals(2.0 / 5, GroundedAnswerMetrics.supportedFactPct(claims), 1e-9);
        assertEquals(0.0, GroundedAnswerMetrics.supportedFactPct(List.of()), 1e-9);

        List<CaseResult> cases = List.of(
                new CaseResult(false, true),   // unanswerable, flagged -> correct
                new CaseResult(false, false),  // unanswerable, not flagged -> missed
                new CaseResult(true, true),    // answerable, flagged -> false positive
                new CaseResult(true, false));  // answerable, not flagged -> correct

        assertEquals(1.0 / 2, GroundedAnswerMetrics.insufficientRecall(cases), 1e-9);
        assertEquals(1.0 / 2, GroundedAnswerMetrics.insufficientPrecision(cases), 1e-9);

        assertEquals(3.0 / 4, GroundedAnswerMetrics.factInterpAccuracy(3, 4), 1e-9);
    }

    // 2. Cohen's kappa on a textbook 2x2 example equals the known value (+-0.001).
    @Test
    void cohenKappaTextbookExample() {
        List<String> rater1 = new ArrayList<>();
        List<String> rater2 = new ArrayList<>();
        addPairs(rater1, rater2, "Yes", "Yes", 20);
        addPairs(rater1, rater2, "Yes", "No", 5);
        addPairs(rater1, rater2, "No", "Yes", 10);
        addPairs(rater1, rater2, "No", "No", 15);

        assertEquals(0.4, GroundedAnswerMetrics.cohenKappa(rater1, rater2), 0.001);

        Map<String, Double> perLabel = GroundedAnswerMetrics.cohenKappaPerLabel(rater1, rater2);
        assertEquals(0.4, perLabel.get("Yes"), 0.001);
        assertEquals(0.4, perLabel.get("No"), 0.001);
    }

    private static void addPairs(List<String> a, List<String> b, String va, String vb, int n) {
        for (int i = 0; i < n; i++) {
            a.add(va);
            b.add(vb);
        }
    }

    private static PacketEvidence row(String captureId, long frameNo, Instant ts, String srcIp, int dstPort) {
        return new PacketEvidence(captureId, frameNo, ts, srcIp, "10.9.9.9", 1234, dstPort,
                "TCP", null, 60, 0.1, "", Map.of());
    }

    private static final String PORT22_QUERY_JSON =
            "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]," +
                    "\"time\":{\"relative\":\"PT10M\"},\"limit\":10}";
    private static final String CLAIM_ANSWER_JSON =
            "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 22\",\"kind\":\"FACT\"," +
                    "\"evidence\":[\"E1\"]}],\"insufficient_evidence\":[]}";

    private static GroundedAnswerService serviceFor(SqliteEvidenceStore store, ScriptedLlmClient llm) {
        NlQueryService nlQueryService = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store);
        return new GroundedAnswerService(nlQueryService, new PromptBuilder(), new ClaimVerifier(), llm);
    }

    private static List<CaseItem> threeCases() {
        return List.of(
                new CaseItem("c1", "cap1", "who connected on port 22?", Role.ANALYST, List.of(), true),
                new CaseItem("c2", "cap1", "who connected on port 22?", Role.ANALYST, List.of(), true),
                new CaseItem("c3", "cap1", "what was the attacker's intent?", Role.ANALYST, List.of(), false));
    }

    private static ScriptedLlmClient scriptFor(int runs) {
        ScriptedLlmClient llm = new ScriptedLlmClient();
        for (int i = 0; i < runs; i++) {
            llm.enqueue(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            llm.enqueue(new LlmResponse(CLAIM_ANSWER_JSON, 15, 25, 8, "fake-model"));
        }
        return llm;
    }

    // 3. Dry run with ScriptedLlmClient over 3 cases x 4 conditions writes 12 result rows + summary (T25 adds D).
    @Test
    void dryRunWritesTwelveResultRowsAndSummary(@TempDir Path tempDir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(tempDir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = scriptFor(12);
            GroundedAnswerService service = serviceFor(store, llm);

            GroundedAnswerEvaluator evaluator = new GroundedAnswerEvaluator();
            Summary summary = evaluator.run(threeCases(), Map.of(), service, 1);
            assertEquals(12, summary.runs().size());

            Path csv = tempDir.resolve("runs.csv");
            evaluator.writeRunCsv(summary, csv);
            List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
            assertEquals(String.join(",", GroundedAnswerEvaluator.RUN_CSV_HEADER), lines.get(0));
            assertEquals(13, lines.size());

            Path summaryCsv = tempDir.resolve("summary.csv");
            evaluator.writeSummaryCsv(summary, summaryCsv);
            List<String> summaryLines = Files.readAllLines(summaryCsv, StandardCharsets.UTF_8);
            assertEquals(String.join(",", GroundedAnswerEvaluator.SUMMARY_CSV_HEADER), summaryLines.get(0));
            assertTrue(summaryLines.size() > 1);
        }
    }

    // 4. Annotation sample is identical for the same seed.
    @Test
    void annotationSampleIsReproducibleForSameSeed(@TempDir Path tempDir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(tempDir.resolve("evidence.db"))) {
            store.insertAll(List.of(row("cap1", 1, anchor, "10.0.0.5", 22)));

            ScriptedLlmClient llm = scriptFor(12);
            GroundedAnswerService service = serviceFor(store, llm);

            GroundedAnswerEvaluator evaluator = new GroundedAnswerEvaluator();
            Summary summary = evaluator.run(threeCases(), Map.of(), service, 1);

            List<AnnotationExport.Row> sample1 = AnnotationExport.sample(summary.runs(), 7L, 0.25);
            List<AnnotationExport.Row> sample2 = AnnotationExport.sample(summary.runs(), 7L, 0.25);
            assertEquals(sample1, sample2);
            assertTrue(sample1.size() > 0);
        }
    }

    // cases.jsonl validates: >=48 cases, every scenario is one of the 4 known names, >=25% unanswerable.
    @Test
    void casesJsonlValidates() throws IOException {
        List<CaseItem> cases = GroundedAnswerEvaluator.loadCases(Path.of("eval/grounded-answer/cases.jsonl"));
        Set<String> scenarioNames = Set.of("baseline", "portScan22", "dnsBurst", "slowTls");

        assertTrue(cases.size() >= 48, "expected >=48 cases, got " + cases.size());
        for (CaseItem c : cases) {
            assertTrue(scenarioNames.contains(c.scenario()), "unknown scenario: " + c.scenario());
        }

        long unanswerable = cases.stream().filter(c -> !c.answerable()).count();
        double pct = (double) unanswerable / cases.size();
        assertTrue(pct >= 0.25, "unanswerable share too low: " + pct);
    }
}
