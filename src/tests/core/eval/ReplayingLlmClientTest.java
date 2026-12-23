package core.eval;

import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.grounding.ClaimVerifier;
import core.llm.grounding.GroundedAnswerService;
import core.llm.grounding.PromptBuilder;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryPrompt;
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
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ReplayingLlmClientTest {

    @TempDir
    Path dir;

    private static final LlmRequest REQUEST = new LlmRequest("s", "u", 0.0, 10);

    private Path file() {
        return dir.resolve("progress.jsonl");
    }

    private static LlmClient numbered(AtomicInteger calls) {
        return r -> new LlmResponse("reply " + calls.incrementAndGet(), 3, 4, 500, "fake");
    }

    @Test
    void savedRepliesAreReplayedInOrderAndOnlyNewOnesAreRequested() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ReplayingLlmClient first = new ReplayingLlmClient(numbered(calls), 0, file());
        assertEquals("reply 1", first.complete(REQUEST).text());
        assertEquals("reply 2", first.complete(REQUEST).text());

        ReplayingLlmClient second = new ReplayingLlmClient(numbered(calls), 0, file());
        LlmResponse replayed = second.complete(REQUEST);
        assertEquals("reply 1", replayed.text());
        assertEquals(3, replayed.inputTokens());
        assertEquals(4, replayed.outputTokens());
        assertEquals("reply 2", second.complete(REQUEST).text());
        assertEquals("reply 3", second.complete(REQUEST).text());
        assertEquals(3, calls.get());
        assertEquals(3, second.savedReplies());
    }

    @Test
    void unavailableProviderStopsAndSavesNothing() throws Exception {
        ReplayingLlmClient client = new ReplayingLlmClient(r -> {
            throw new LlmException("quota", 429);
        }, 0, file());
        ReplayingLlmClient.ProviderUnavailableException stop = assertThrows(
                ReplayingLlmClient.ProviderUnavailableException.class, () -> client.complete(REQUEST));
        assertEquals(429, stop.status());
        assertEquals(0, client.savedReplies());
    }

    @Test
    void badRequestIsPassedOnAsTheModelsFailure() throws Exception {
        ReplayingLlmClient client = new ReplayingLlmClient(r -> {
            throw new LlmException("bad", 400);
        }, 0, file());
        assertThrows(LlmException.class, () -> client.complete(REQUEST));
    }

    @Test
    void aLineCutShortByACrashIsDroppedAndAskedAgain() throws IOException, LlmException {
        AtomicInteger calls = new AtomicInteger();
        new ReplayingLlmClient(numbered(calls), 0, file()).complete(REQUEST);
        Files.writeString(file(), "{\"key\":\"ab", StandardCharsets.UTF_8, StandardOpenOption.APPEND);

        ReplayingLlmClient again = new ReplayingLlmClient(numbered(calls), 0, file());
        assertEquals("reply 1", again.complete(REQUEST).text());
        assertEquals("reply 2", again.complete(REQUEST).text());
        assertEquals(2, new ReplayingLlmClient(numbered(calls), 0, file()).savedReplies());
    }

    @Test
    void timeCorrectionSwapsTheWaitForTheProviderLatency() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        ReplayingLlmClient client = new ReplayingLlmClient(numbered(calls), 200, file());
        client.complete(REQUEST);
        client.drainCorrections();
        client.complete(REQUEST); // waits about 200 ms, reports 500 ms of provider time
        long correction = client.drainCorrections().get(0);
        assertTrue(correction > 100 && correction <= 500, "correction " + correction);
        assertTrue(client.drainCorrections().isEmpty());
    }

    @Test
    void anEvaluationStoppedByQuotaContinuesWithoutRepeatingCalls() throws Exception {
        String query = "{\"intent\":\"COUNT\",\"filters\":[],\"limit\":1}";
        String answer = "{\"claims\":[],\"insufficient_evidence\":[]}";
        LlmClient model = r -> new LlmResponse(
                r.system().equals(QueryPrompt.systemPrompt()) ? query : answer, 1, 1, 500, "fake");
        GroundedAnswerEvaluator.CaseItem item = new GroundedAnswerEvaluator.CaseItem(
                "c1", "baseline", "How many packets?", Role.ANALYST, List.of(), true);
        ScenarioDatasets.Scenario baseline = ScenarioDatasets.baseline(42L);

        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(baseline.rows());
            AtomicInteger calls = new AtomicInteger();
            LlmClient limited = r -> {
                if (calls.incrementAndGet() > 3) {
                    throw new LlmException("quota", 429);
                }
                return model.complete(r);
            };
            assertThrows(ReplayingLlmClient.ProviderUnavailableException.class,
                    () -> evaluate(new ReplayingLlmClient(limited, 0, file()), item, baseline, store));

            AtomicInteger resumed = new AtomicInteger();
            LlmClient counting = r -> {
                resumed.incrementAndGet();
                return model.complete(r);
            };
            GroundedAnswerEvaluator.Summary summary =
                    evaluate(new ReplayingLlmClient(counting, 0, file()), item, baseline, store);

            assertEquals(3, resumed.get(), "A, B and C make 6 calls, 3 were saved; D makes none");
            assertEquals(4, summary.runs().size());
            // A replayed call reports the provider time it took when it was first made.
            assertTrue(summary.runs().get(0).outcome().timingsMs().get("total") >= 1000);
        }
    }

    private static GroundedAnswerEvaluator.Summary evaluate(ReplayingLlmClient llm,
            GroundedAnswerEvaluator.CaseItem item, ScenarioDatasets.Scenario scenario, SqliteEvidenceStore store) {
        NlQueryService queries = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store);
        GroundedAnswerService service =
                new GroundedAnswerService(queries, new PromptBuilder(), new ClaimVerifier(), llm);
        return new GroundedAnswerEvaluator(llm::drainCorrections).run(List.of(item),
                Map.of("baseline", scenario), service, 1);
    }
}
