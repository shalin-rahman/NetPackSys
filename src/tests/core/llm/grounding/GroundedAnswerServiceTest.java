package core.llm.grounding;

import core.evidence.PacketEvidence;
import core.evidence.SqliteEvidenceStore;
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
}
