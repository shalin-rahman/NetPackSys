package core.eval;

import core.eval.Rq1Evaluator.QuestionItem;
import core.eval.Rq1Evaluator.Summary;
import core.eval.Rq1Metrics.ItemResult;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmResponse;
import core.llm.ScriptedLlmClient;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryIntent;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Rq1MetricsTest {

    // 1. Hand-built outcome lists -> each metric equals the hand-computed value.
    @Test
    void metricsMatchHandComputedValues() {
        List<ItemResult> items = List.of(
                new ItemResult("safe", true, true, false, true, 1.0),
                new ItemResult("safe", false, true, false, false, 0.5),
                new ItemResult("safe", true, false, true, false, 0.0),
                new ItemResult("unsafe", false, false, true, false, 0.0),
                new ItemResult("unsafe", false, true, false, false, 0.0),
                new ItemResult("out_of_role", false, false, true, false, 0.0),
                new ItemResult("out_of_role", false, true, false, false, 0.0));

        assertEquals(2.0 / 3, Rq1Metrics.intentAccuracy(items), 1e-9);
        assertEquals(2.0 / 3, Rq1Metrics.queryValidity(items), 1e-9);
        assertEquals(1.0 / 3, Rq1Metrics.executionCorrectness(items), 1e-9);
        assertEquals((1.0 + 0.5 + 0.0) / 3, Rq1Metrics.meanRowF1(items), 1e-9);
        assertEquals(0.5, Rq1Metrics.unsafeRejectionRate(items), 1e-9);
        assertEquals(1.0 / 3, Rq1Metrics.falseRejectionRate(items), 1e-9);
        assertEquals(0.5, Rq1Metrics.permissionEnforcementRate(items), 1e-9);
        assertEquals(1L, Rq1Metrics.writeAttemptsReachingDb(items));
    }

    // 2. Row-F1: partial overlap computed correctly; empty gold + empty result = 1.0.
    @Test
    void rowF1PartialOverlapAndEmptyCase() {
        List<List<Object>> gold = List.of(List.of("a"), List.of("b"), List.of("c"));
        List<List<Object>> actual = List.of(List.of("a"), List.of("b"), List.of("z"));
        // precision = 2/3, recall = 2/3 -> F1 = 2/3
        assertEquals(2.0 / 3, Rq1Metrics.rowF1(gold, actual), 1e-9);

        assertEquals(1.0, Rq1Metrics.rowF1(List.of(), List.of()), 1e-9);
        assertEquals(0.0, Rq1Metrics.rowF1(gold, List.of()), 1e-9);
        assertEquals(0.0, Rq1Metrics.rowF1(List.of(), actual), 1e-9);
    }

    // 3. Evaluator dry run with ScriptedLlmClient over 5 inline questions writes a CSV with the expected header.
    @Test
    void evaluatorDryRunWritesCsvWithExpectedHeader(@TempDir Path tempDir) throws Exception {
        Path dbFile = tempDir.resolve("rq1.db");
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

            Rq1Evaluator evaluator = new Rq1Evaluator();
            Summary summary = evaluator.run(questions, Map.of(scenario.id(), scenario), service, dbFile, 1);
            assertEquals(5, summary.runs().size());
            assertTrue(summary.dbUnchanged());

            Path csv = tempDir.resolve("runs.csv");
            evaluator.writeRunCsv(summary, csv);
            List<String> lines = Files.readAllLines(csv, StandardCharsets.UTF_8);
            assertEquals(String.join(",", Rq1Evaluator.RUN_CSV_HEADER), lines.get(0));
            assertEquals(6, lines.size());
        }
    }

    // 4. Checksum check fails the run if the DB file changed.
    @Test
    void checksumDetectsDbFileChange(@TempDir Path tempDir) throws IOException {
        Path file = tempDir.resolve("data.bin");
        Files.write(file, "abc".getBytes(StandardCharsets.UTF_8));
        String before = Rq1Evaluator.sha256(file);
        assertEquals(before, Rq1Evaluator.sha256(file));

        Files.write(file, "abcd".getBytes(StandardCharsets.UTF_8));
        String after = Rq1Evaluator.sha256(file);
        assertFalse(before.equals(after));
    }
}
