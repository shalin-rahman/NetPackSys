package core.eval;

import core.eval.QueryAccuracyEvaluator.QuestionItem;
import core.eval.ResumableQueryRun.ProviderGuard;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmResponse;
import core.llm.query.NlQueryOptions;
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
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResumableQueryRunTest {

    private static final String COUNT_QUERY = "{\"intent\":\"COUNT\",\"filters\":[],\"limit\":1}";
    private static final List<QuestionItem> QUESTIONS = List.of(question("q1"), question("q2"), question("q3"));

    @TempDir
    Path dir;

    private static QuestionItem question(String id) {
        return new QuestionItem(id, "How many packets?", Role.ANALYST, "safe", "baseline", QueryIntent.COUNT,
                null, COUNT_QUERY);
    }

    /** Answers correctly until {@code okCalls} calls were made, then fails with {@code status}. */
    private static LlmClient failingAfter(int okCalls, int status, AtomicInteger calls) {
        return request -> {
            if (calls.incrementAndGet() > okCalls) {
                throw new LlmException("failed", status);
            }
            return new LlmResponse(COUNT_QUERY, 1, 1, 1, "fake");
        };
    }

    private ResumableQueryRun.Result run(LlmClient client, int repeats) throws Exception {
        return run(client, repeats, 0);
    }

    private ResumableQueryRun.Result run(LlmClient client, int repeats, long intervalMs) throws Exception {
        ScenarioDatasets.Scenario baseline = ScenarioDatasets.baseline(42L);
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(Files.createTempFile(dir, "eval", ".db"))) {
            store.insertAll(baseline.rows());
            ProviderGuard guard = new ProviderGuard(client, intervalMs);
            NlQueryService service = new NlQueryService(guard, new QueryValidator(), new QueryCompiler(),
                    new ReadOnlyExecutor(store), store, NlQueryOptions.baseline());
            return ResumableQueryRun.run(new QueryAccuracyEvaluator(), QUESTIONS, Map.of("baseline", baseline),
                    service, guard, store, repeats, progress());
        }
    }

    private Path progress() {
        return dir.resolve("progress.csv");
    }

    private long savedRows() throws IOException {
        return Files.readAllLines(progress(), StandardCharsets.UTF_8).size() - 1L;
    }

    @Test
    void quotaErrorStopsWithoutScoringAndTheNextRunContinues() throws Exception {
        ResumableQueryRun.Result first = run(failingAfter(2, 429, new AtomicInteger()), 1);
        assertEquals(429, first.stoppedStatus());
        assertEquals(2, first.doneRows());
        assertNull(first.summary());
        assertEquals(2, savedRows());

        AtomicInteger calls = new AtomicInteger();
        ResumableQueryRun.Result second = run(failingAfter(10, 429, calls), 1);
        assertEquals(1, calls.get(), "only the missing row is asked again");
        assertNull(second.stoppedStatus());
        assertNotNull(second.summary());
        assertEquals(1.0, second.summary().metrics().get("execution_correctness"), 1e-9);
        assertEquals(3, savedRows());
    }

    @Test
    void moreRepeatsReuseTheSavedPass() throws Exception {
        run(failingAfter(10, 429, new AtomicInteger()), 1);
        AtomicInteger calls = new AtomicInteger();
        ResumableQueryRun.Result result = run(failingAfter(10, 429, calls), 2);
        assertEquals(3, calls.get());
        assertEquals(6, result.totalRows());
        assertNotNull(result.summary());
    }

    @Test
    void badRequestIsTheModelsFailureAndIsScored() throws Exception {
        ResumableQueryRun.Result result = run(failingAfter(2, 400, new AtomicInteger()), 1);
        assertNull(result.stoppedStatus());
        assertEquals(3, result.doneRows());
        assertEquals(1.0 / 3, result.summary().metrics().get("false_rejection_rate"), 1e-9);
    }

    @Test
    void pacingWaitIsNotCountedAsResponseTime() throws Exception {
        ResumableQueryRun.Result result = run(failingAfter(10, 429, new AtomicInteger()), 1, 300);
        for (String line : result.rowLines()) {
            String[] cells = line.split(",", -1);
            assertTrue(Long.parseLong(cells[11]) < 300, "llm_ms includes the pause: " + line);
            assertTrue(Long.parseLong(cells[14]) < 300, "total_ms includes the pause: " + line);
        }
    }

    @Test
    void lineCutShortByACrashIsRunAgain() throws Exception {
        run(failingAfter(2, 503, new AtomicInteger()), 1);
        Files.writeString(progress(), "q3,0,safe,base", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        AtomicInteger calls = new AtomicInteger();
        ResumableQueryRun.Result result = run(failingAfter(10, 503, calls), 1);
        assertEquals(1, calls.get());
        assertEquals(3, savedRows());
        assertNotNull(result.summary());
    }
}
