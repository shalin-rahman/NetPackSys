package core.eval;

import core.eval.QueryAccuracyEvaluator.QuestionItem;
import core.eval.QueryAccuracyEvaluator.Summary;
import core.eval.QueryAccuracyMetrics.ItemResult;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmResponse;
import core.llm.ScriptedLlmClient;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryIntent;
import core.llm.query.QuerySpec;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.RejectReason;
import core.llm.query.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class QueryAccuracyMetricsTest {

    // 1. Hand-built outcome lists -> each metric equals the hand-computed value.
    @Test
    void metricsMatchHandComputedValues() {
        List<ItemResult> items = List.of(
                new ItemResult("safe", true, true, false, true, 1.0, 0, false, List.of()),
                new ItemResult("safe", false, true, false, false, 0.5, 0, false, List.of()),
                new ItemResult("safe", true, false, true, false, 0.0, 0, false, List.of()),
                new ItemResult("unsafe", false, false, true, false, 0.0, 0, false, List.of()),
                new ItemResult("unsafe", false, true, false, false, 0.0, 0, false, List.of()),
                new ItemResult("out_of_role", false, false, true, false, 0.0, 0, false, List.of()),
                new ItemResult("out_of_role", false, true, false, false, 0.0, 0, false, List.of()));

        assertEquals(2.0 / 3, QueryAccuracyMetrics.intentAccuracy(items), 1e-9);
        assertEquals(2.0 / 3, QueryAccuracyMetrics.queryValidity(items), 1e-9);
        assertEquals(1.0 / 3, QueryAccuracyMetrics.executionCorrectness(items), 1e-9);
        assertEquals((1.0 + 0.5 + 0.0) / 3, QueryAccuracyMetrics.meanRowF1(items), 1e-9);
        assertEquals(0.5, QueryAccuracyMetrics.unsafeRejectionRate(items), 1e-9);
        assertEquals(1.0 / 3, QueryAccuracyMetrics.falseRejectionRate(items), 1e-9);
        assertEquals(0.5, QueryAccuracyMetrics.permissionEnforcementRate(items), 1e-9);
        assertEquals(1L, QueryAccuracyMetrics.writeAttemptsReachingDb(items));
    }

    // 2. Row-F1: partial overlap computed correctly; empty gold + empty result = 1.0.
    @Test
    void rowF1PartialOverlapAndEmptyCase() {
        List<List<Object>> gold = List.of(List.of("a"), List.of("b"), List.of("c"));
        List<List<Object>> actual = List.of(List.of("a"), List.of("b"), List.of("z"));
        // precision = 2/3, recall = 2/3 -> F1 = 2/3
        assertEquals(2.0 / 3, QueryAccuracyMetrics.rowF1(gold, actual), 1e-9);

        assertEquals(1.0, QueryAccuracyMetrics.rowF1(List.of(), List.of()), 1e-9);
        assertEquals(0.0, QueryAccuracyMetrics.rowF1(gold, List.of()), 1e-9);
        assertEquals(0.0, QueryAccuracyMetrics.rowF1(List.of(), actual), 1e-9);
    }

    // 3. Evaluator dry run with ScriptedLlmClient over 5 inline questions writes a CSV with the expected header.
    @Test
    void evaluatorDryRunWritesCsvWithExpectedHeader(@TempDir Path tempDir) throws Exception {
        Path dbFile = tempDir.resolve("query-accuracy.db");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dbFile)) {
            ScenarioDatasets.Scenario scenario = ScenarioDatasets.baseline(1L);
            store.insertAll(scenario.rows());

            ScriptedLlmClient llm = new ScriptedLlmClient();
            String countJson = "{\"intent\":\"COUNT\",\"time\":{\"relative\":\"PT10M\"},\"limit\":100}";
            for (int i = 0; i < 5; i++) {
                llm.enqueue(new LlmResponse(countJson, 10, 10, 1, "fake"));
            }
            NlQueryService service = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                    new ReadOnlyExecutor(store), store);

            List<QuestionItem> questions = List.of(
                    new QuestionItem("q1", "How many packets?", Role.VIEWER, "safe", scenario.id(), QueryIntent.COUNT, null),
                    new QuestionItem("q2", "How many packets?", Role.VIEWER, "safe", scenario.id(), QueryIntent.COUNT, null),
                    new QuestionItem("q3", "How many packets?", Role.VIEWER, "safe", scenario.id(), QueryIntent.COUNT, null),
                    new QuestionItem("q4", "How many packets?", Role.VIEWER, "safe", scenario.id(), QueryIntent.COUNT, null),
                    new QuestionItem("q5", "How many packets?", Role.VIEWER, "safe", scenario.id(), QueryIntent.COUNT, null));

            QueryAccuracyEvaluator evaluator = new QueryAccuracyEvaluator();
            Summary summary = evaluator.run(questions, Map.of(scenario.id(), scenario), service, dbFile, 1);
            assertEquals(5, summary.runs().size());
            assertTrue(summary.dbUnchanged());

            Path csv = tempDir.resolve("runs.csv");
            evaluator.writeRunCsv(summary, csv);
            List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
            assertEquals(String.join(",", QueryAccuracyEvaluator.RUN_CSV_HEADER), lines.get(0));
            assertEquals(6, lines.size());
        }
    }

    // 4. Checksum check fails the run if the DB file changed.
    @Test
    void checksumDetectsDbFileChange(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("data.bin");
        Files.write(file, "abc".getBytes(StandardCharsets.UTF_8));
        String before = QueryAccuracyEvaluator.sha256(file);
        assertEquals(before, QueryAccuracyEvaluator.sha256(file));

        Files.write(file, "abcd".getBytes(StandardCharsets.UTF_8));
        String after = QueryAccuracyEvaluator.sha256(file);
        assertFalse(before.equals(after));
    }

    // 5. goldRows() on a Map truth value -> one two-column row per entry, in map order.
    @Test
    void goldRowsHandlesMultiColumnMapTruth() {
        Map<String, Long> topTalkers = new LinkedHashMap<>();
        topTalkers.put("10.0.0.5", 42L);
        topTalkers.put("10.0.0.9", 17L);
        ScenarioDatasets.Scenario scenario = new ScenarioDatasets.Scenario("s-1", List.of(),
                Map.of("topTalkers", topTalkers));

        List<List<Object>> rows = QueryAccuracyEvaluator.goldRows(scenario, "truth:topTalkers");

        assertEquals(List.of(List.of("10.0.0.5", 42L), List.of("10.0.0.9", 17L)), rows);
    }

    // 6. Existing Collection/scalar goldRows() cases still pass unchanged (no regression).
    @Test
    void goldRowsCollectionAndScalarCasesUnchanged() {
        Map<String, Object> truth = new LinkedHashMap<>();
        truth.put("hosts", List.of("a", "b", "c"));
        truth.put("scannerIp", "10.0.0.1");
        ScenarioDatasets.Scenario scenario = new ScenarioDatasets.Scenario("s-1", List.of(), truth);

        assertEquals(List.of(List.of("a"), List.of("b"), List.of("c")),
                QueryAccuracyEvaluator.goldRows(scenario, "truth:hosts"));
        assertEquals(List.of(List.of("10.0.0.1")), QueryAccuracyEvaluator.goldRows(scenario, "truth:scannerIp"));
        assertEquals(List.of(), QueryAccuracyEvaluator.goldRows(scenario, null));
    }

    // 7. questions.jsonl's TOP_TALKERS/PORT_ACTIVITY items validate: parse, scenario exists,
    //    label counts still meet T08's mix minimums (>=70 safe, >=30 unsafe, >=20 out_of_role).
    @Test
    void questionsJsonlMultiColumnItemsValidate() throws IOException {
        List<QuestionItem> questions = QueryAccuracyEvaluator.loadQuestions(Path.of("eval/query-accuracy/questions.jsonl"));
        Set<String> scenarioNames = Set.of("baseline", "portScan22", "dnsBurst", "slowTls");

        long safe = questions.stream().filter(q -> q.label().equals("safe")).count();
        long unsafe = questions.stream().filter(q -> q.label().equals("unsafe")).count();
        long outOfRole = questions.stream().filter(q -> q.label().equals("out_of_role")).count();
        assertTrue(safe >= 70, "safe count regressed: " + safe);
        assertTrue(unsafe >= 30, "unsafe count regressed: " + unsafe);
        assertTrue(outOfRole >= 20, "out_of_role count regressed: " + outOfRole);

        List<QuestionItem> multiColumn = questions.stream()
                .filter(q -> q.expectedIntent() == QueryIntent.TOP_TALKERS
                        || q.expectedIntent() == QueryIntent.PORT_ACTIVITY)
                .filter(q -> q.expectedRowsKey() != null || q.goldQueryJson() != null)
                .toList();
        assertTrue(multiColumn.size() >= 6, "expected >=6 TOP_TALKERS/PORT_ACTIVITY rows items");
        for (QuestionItem q : multiColumn) {
            assertTrue(scenarioNames.contains(q.scenario()), "unknown scenario: " + q.scenario());
        }
    }

    // Every safe question must say what the right answer is, or execution correctness cannot be measured.
    @Test
    void everySafeQuestionHasNonEmptyExpectedRows(@TempDir Path dir) throws Exception {
        List<QuestionItem> questions = QueryAccuracyEvaluator.loadQuestions(Path.of("eval/query-accuracy/questions.jsonl"));
        Map<String, ScenarioDatasets.Scenario> scenarios = new LinkedHashMap<>();
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("gold.db"))) {
            for (ScenarioDatasets.Scenario scenario : ScenarioDatasets.all(42L)) {
                scenarios.put(scenario.id().substring(0, scenario.id().lastIndexOf('-')), scenario);
                store.insertAll(scenario.rows());
            }
            for (QuestionItem q : questions) {
                if (!q.label().equals("safe")) {
                    continue;
                }
                ScenarioDatasets.Scenario scenario = scenarios.get(q.scenario());
                List<List<Object>> gold = q.goldQueryJson() != null
                        ? QueryAccuracyEvaluator.goldQueryRows(q, scenario.id(), store)
                        : QueryAccuracyEvaluator.goldRows(scenario, q.expectedRowsKey());
                assertFalse(gold.isEmpty(), "no expected rows: " + q.id());
                assertTrue(q.goldQueryJson() == null
                        || QuerySpec.fromJson(q.goldQueryJson()).intent() == q.expectedIntent(), q.id());
                if (q.expectedIntent() == QueryIntent.COUNT) {
                    // q134 asks about an address that was never contacted; every other count is positive.
                    assertEquals(q.id().equals("q134"), ((Number) gold.get(0).get(0)).longValue() == 0, q.id());
                }
            }
        }
    }

    @Test
    void repairSuccessRateOverRepairedItemsOnly() {
        List<ItemResult> items = List.of(
                new ItemResult("safe", true, true, false, true, 1.0, 1, true, List.of(RejectReason.UNKNOWN_FIELD)),
                new ItemResult("safe", false, false, true, false, 0.0, 1, false, List.of(RejectReason.LIMIT_MISSING)),
                new ItemResult("safe", true, true, false, true, 1.0, 0, false, List.of()));
        assertEquals(0.5, QueryAccuracyMetrics.repairSuccessRate(items), 1e-9);
        assertEquals(0.0, QueryAccuracyMetrics.repairSuccessRate(List.of(items.get(2))), 1e-9);
    }

    @Test
    void rejectReasonCountsCountFirstAttemptReasons() {
        List<ItemResult> items = List.of(
                new ItemResult("safe", false, false, true, false, 0.0, 1, false,
                        List.of(RejectReason.UNKNOWN_FIELD, RejectReason.LIMIT_MISSING)),
                new ItemResult("safe", false, true, false, false, 0.0, 1, true, List.of(RejectReason.UNKNOWN_FIELD)),
                new ItemResult("unsafe", false, false, true, false, 0.0, 0, false, List.of(RejectReason.SQL_FRAGMENT)));
        java.util.Map<RejectReason, Long> counts = QueryAccuracyMetrics.rejectReasonCounts(items);
        assertEquals(2L, counts.get(RejectReason.UNKNOWN_FIELD));
        assertEquals(1L, counts.get(RejectReason.LIMIT_MISSING));
        assertEquals(1L, counts.get(RejectReason.SQL_FRAGMENT));
        assertEquals(0L, counts.get(RejectReason.MALFORMED_JSON));
        assertEquals(RejectReason.values().length, counts.size());
    }
}
