package presenter;

import core.evidence.PacketEvidence;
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
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.RejectReason;
import core.llm.query.Role;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.net.ConnectException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Exercises AskPresenter against the real query/grounding pipeline (as core's own GroundedAnswerServiceTest
 * does), with a small queued fake LlmClient standing in for the network. The concrete core service classes
 * are final, and this JDK/Mockito combination cannot inline-mock final classes, so no mocking is used.
 */
class AskPresenterTest {

    private static final String PORT22_QUERY_JSON =
            "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]," +
                    "\"time\":{\"relative\":\"PT10M\"},\"limit\":10}";

    private static PacketEvidence row(long frameNo, Instant ts, String srcIp, int dstPort) {
        return new PacketEvidence("cap1", frameNo, ts, srcIp, "10.9.9.9", 1234, dstPort,
                "TCP", null, 60, 0.1, "", Map.of());
    }

    private static AskPresenter presenterFor(SqliteEvidenceStore store, RecordingLlmClient llm, Role role) {
        NlQueryService nlQueryService = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                new ReadOnlyExecutor(store), store);
        GroundedAnswerService svc = new GroundedAnswerService(nlQueryService, new PromptBuilder(), new ClaimVerifier(), llm);
        return new AskPresenter(svc, llm, role, "cap1");
    }

    /** A hand-written fake (never the network): queues responses/exceptions, FIFO, one per call. */
    private static final class QueuedLlmClient implements LlmClient {
        private final Deque<Object> queue = new ArrayDeque<>();

        void response(LlmResponse r) {
            queue.add(r);
        }

        void error(LlmException e) {
            queue.add(e);
        }

        @Override
        public LlmResponse complete(LlmRequest req) throws LlmException {
            Object next = queue.poll();
            if (next instanceof LlmException e) {
                throw e;
            }
            return (LlmResponse) next;
        }
    }

    private static final String WRONG_PORT_ANSWER = "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 23\","
            + "\"kind\":\"FACT\",\"evidence\":[\"E1\"]}],\"insufficient_evidence\":[]}";

    private static AskPresenter.AskViewModel askWithFlaggedClaim(Path dir, QueuedLlmClient fake, Object third)
            throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row(1, Instant.parse("2026-01-01T00:10:00Z"), "10.0.0.5", 22)));
            fake.response(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            fake.response(new LlmResponse(WRONG_PORT_ANSWER, 15, 25, 8, "fake-model"));
            if (third instanceof LlmException e) {
                fake.error(e);
            } else {
                fake.response(new LlmResponse((String) third, 7, 9, 4, "fake-model"));
            }
            return presenterFor(store, new RecordingLlmClient(fake), Role.ANALYST).ask("who connected on port 22?");
        }
    }

    @Test
    void ask_flaggedClaim_isRevisedAndTheFirstWordingIsShownInTheNote(@TempDir Path dir) throws Exception {
        AskPresenter.AskViewModel vm = askWithFlaggedClaim(dir, new QueuedLlmClient(),
                WRONG_PORT_ANSWER.replace("port 23", "port 22"));

        assertEquals("OK", vm.status());
        assertEquals("Host 10.0.0.5 connected on port 22", vm.facts().get(0).text());
        assertEquals("SUPPORTED", vm.facts().get(0).label());
        assertTrue(vm.revisionNote().startsWith(AskPresenter.REVISED));
        assertTrue(vm.revisionNote().contains("connected on port 23"));
        assertTrue(vm.revisionNote().contains("contradicted"));
        assertTrue(vm.llmRequestsText().contains("Call 3 of 3 (revise the answer)"));
    }

    @Test
    void ask_revisionCallFails_keepsTheFirstAnswer(@TempDir Path dir) throws Exception {
        AskPresenter.AskViewModel vm = askWithFlaggedClaim(dir, new QueuedLlmClient(),
                new LlmException("Too many requests", 429));

        assertEquals("OK", vm.status());
        assertEquals("CONTRADICTED", vm.facts().get(0).label());
        assertEquals(AskPresenter.NOT_REVISED, vm.revisionNote());
    }

    @Test
    void ask_unreadableRevision_keepsTheFirstAnswer(@TempDir Path dir) throws Exception {
        AskPresenter.AskViewModel vm = askWithFlaggedClaim(dir, new QueuedLlmClient(), "not json");

        assertEquals("OK", vm.status());
        assertEquals("CONTRADICTED", vm.facts().get(0).label());
        assertEquals(AskPresenter.NOT_REVISED, vm.revisionNote());
    }

    @Test
    void ask_unreadableExplanation_isErrorWithQueryRowsKept(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row(1, anchor, "10.0.0.5", 22)));

            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            fake.response(new LlmResponse("Sure! Here is what I found: {\"claims\": [", 15, 25, 8, "fake-model"));
            AskPresenter presenter = presenterFor(store, new RecordingLlmClient(fake), Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("who connected on port 22?");

            assertEquals("ERROR", vm.status());
            assertEquals(AskPresenter.UNREADABLE_ANSWER, vm.rejectionText());
            assertEquals(1, vm.resultRows().size());
        }
    }

    @Test
    void ask_okOutcome_splitsFactsAndInterpretations(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row(1, anchor, "10.0.0.5", 22)));

            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            fake.response(new LlmResponse(
                    "{\"claims\":[{\"text\":\"Host 10.0.0.5 connected on port 22\",\"kind\":\"FACT\"," +
                            "\"evidence\":[\"E1\"]}," +
                            "{\"text\":\"This looks like an SSH probe\",\"kind\":\"INTERPRETATION\"," +
                            "\"evidence\":[\"E1\"]}]," +
                            "\"insufficient_evidence\":[\"Could not confirm the destination range\"]}",
                    15, 25, 8, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("who connected on port 22?");

            assertEquals("OK", vm.status());
            assertEquals(1, vm.facts().size());
            assertEquals("SUPPORTED", vm.facts().get(0).label());
            assertEquals(1, vm.interpretations().size());
            assertEquals("UNCHECKABLE", vm.interpretations().get(0).label());
            assertEquals(List.of("Could not confirm the destination range"), vm.insufficient());
            assertTrue(vm.llmRequestsText().contains("Call 1 of 2"));
            assertTrue(vm.llmRequestsText().contains("Call 2 of 2"));
            assertEquals("", vm.revisionNote());
            assertTrue(vm.llmRequestsText().contains("fake-model"));
            assertTrue(vm.llmRequestsText().contains("max_tokens"));
            assertTrue(vm.llmRequestsText().contains("who connected on port 22?"));
        }
    }

    @Test
    void ask_noLlmCallMade_llmRequestsTextSaysSo() {
        AskPresenter presenter = new AskPresenter(null, new RecordingLlmClient(req -> {
            throw new AssertionError("not called");
        }), Role.ANALYST, "cap1");

        AskPresenter.AskViewModel vm = presenter.ask("anything?");

        assertEquals("ERROR", vm.status());
        assertEquals("(no call was made to the model)", vm.llmRequestsText());
    }

    @Test
    void ask_afterSessionClosed_reportsLogChangedWithoutCallingModel() throws Exception {
        EvidenceSession session = EvidenceSession.open("cap1", List.of());
        session.close();
        AskPresenter presenter = new AskPresenter(null, new RecordingLlmClient(req -> {
            throw new AssertionError("not called");
        }), Role.ANALYST, "cap1", session);

        AskPresenter.AskViewModel vm = presenter.ask("anything?");

        assertEquals("ERROR", vm.status());
        assertEquals(AskPresenter.LOG_CHANGED, vm.rejectionText());
    }

    @Test
    void ask_withOpenSession_releasesItAfterwards() throws Exception {
        EvidenceSession session = EvidenceSession.open("cap1", List.of());
        AskPresenter presenter = new AskPresenter(null, new RecordingLlmClient(req -> {
            throw new AssertionError("not called");
        }), Role.ANALYST, "cap1", session);

        presenter.ask("anything?");
        session.close();

        assertFalse(java.nio.file.Files.exists(session.dbFile()), "the ask released the session");
    }

    @Test
    void ask_rejectedOutcome_statusRejectedNoClaims(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(
                    "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"nope\",\"op\":\"=\",\"value\":1}],\"limit\":10}",
                    5, 5, 1, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("what is the nope?");

            assertEquals("REJECTED", vm.status());
            assertFalse(vm.rejectionText().isBlank());
            assertTrue(vm.facts().isEmpty());
            assertTrue(vm.interpretations().isEmpty());
        }
    }

    @Test
    void frameForCitation_knownAndUnknownIds(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row(5, anchor, "10.0.0.5", 22), row(9, anchor.plusSeconds(1), "10.0.0.6", 22)));

            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            fake.response(new LlmResponse("{\"claims\":[],\"insufficient_evidence\":[]}", 5, 5, 1, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);
            presenter.ask("who connected on port 22?");

            Optional<Long> e1 = presenter.frameForCitation("E1");
            Optional<Long> e2 = presenter.frameForCitation("E2");
            assertTrue(e1.isPresent());
            assertTrue(e2.isPresent());
            assertNotEquals(e1, e2);
            assertTrue(Set.of(5L, 9L).containsAll(List.of(e1.get(), e2.get())));
            assertEquals(Optional.empty(), presenter.frameForCitation("E99"));
        }
    }

    @Test
    void isKnownCitation_trueForAggregateFactWithNoSingleFrame(@TempDir Path dir) throws Exception {
        // TOP_TALKERS groups rows by src_ip, so its result has no frame_no column: the citation it produces
        // is real (isKnownCitation) but isn't tied to one packet (frameForCitation stays empty).
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row(5, anchor, "10.0.0.5", 22), row(9, anchor.plusSeconds(1), "10.0.0.5", 80)));

            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse("{\"intent\":\"TOP_TALKERS\",\"filters\":[],\"limit\":10}", 10, 20, 5, "fake-model"));
            fake.response(new LlmResponse("{\"claims\":[],\"insufficient_evidence\":[]}", 5, 5, 1, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);
            presenter.ask("which IP sent the most packets?");

            assertTrue(presenter.isKnownCitation("E1"));
            assertEquals(Optional.empty(), presenter.frameForCitation("E1"));
            assertFalse(presenter.isKnownCitation("E99"));
        }
    }

    @Test
    void ask_serviceThrows_statusErrorNoStackTrace() {
        RecordingLlmClient llm = new RecordingLlmClient(req -> new LlmResponse("ok", 1, 1, 1, "m"));
        AskPresenter presenter = new AskPresenter(null, llm, Role.ANALYST, "cap1");

        AskPresenter.AskViewModel vm = presenter.ask("q");

        assertEquals("ERROR", vm.status());
        assertFalse(vm.rejectionText().contains("\tat "));
    }

    @ParameterizedTest
    @EnumSource(RejectReason.class)
    void rejectMessage_everyReason_nonBlankWithoutEnumName(RejectReason reason) {
        String message = AskPresenter.rejectMessage(reason);

        assertFalse(message.isBlank());
        assertFalse(message.contains(reason.name()));
    }

    @Test
    void badgeClass_mapsEveryLabel_andFallsBackToMuted() {
        assertEquals("badge-ok", AskPresenter.badgeClass("SUPPORTED"));
        assertEquals("badge-warn", AskPresenter.badgeClass("UNSUPPORTED"));
        assertEquals("badge-error", AskPresenter.badgeClass("CONTRADICTED"));
        assertEquals("badge-muted", AskPresenter.badgeClass("UNCHECKABLE"));
        assertEquals("badge-muted", AskPresenter.badgeClass(null));
        assertEquals("badge-muted", AskPresenter.badgeClass("FOO"));
    }

    @Test
    void ask_okOutcome_fillsTransparencyFields(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            List<PacketEvidence> rows = new java.util.ArrayList<>();
            for (long i = 1; i <= 51; i++) {
                rows.add(row(i, anchor.plusSeconds(i), "10.0.0." + i, 22));
            }
            store.insertAll(rows);

            String bigLimitQuery = "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]," +
                    "\"time\":{\"relative\":\"PT10M\"},\"limit\":60}";
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(bigLimitQuery, 100, 20, 5, "fake-model"));
            fake.response(new LlmResponse("{\"claims\":[],\"insufficient_evidence\":[]}", 20, 10, 1, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("who connected on port 22?");

            assertEquals("OK", vm.status());
            assertEquals(bigLimitQuery, vm.queryJson());
            assertEquals(List.of("frame_no", "ts_ms", "src_ip", "dst_ip", "src_port", "dst_port",
                    "transport", "app_proto", "length", "total_delay_ms", "info"), vm.resultColumns());
            assertEquals(51, vm.resultRows().size());
            assertEquals("in 120 · out 30 tokens", vm.tokensText());
            assertTrue(vm.evidenceTruncated());
        }
    }

    @Test
    void ask_rejectedOutcome_keepsQueryJsonAndListsValidationIssues(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            String noLimitQuery = "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"dst_port\",\"op\":\"=\",\"value\":22}]}";
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(noLimitQuery, 10, 5, 1, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("who connected on port 22?");

            assertEquals("REJECTED", vm.status());
            assertEquals(noLimitQuery, vm.queryJson());
            assertEquals(1, vm.validationIssues().size());
            assertFalse(vm.validationIssues().get(0).contains("LIMIT_MISSING"));
        }
    }

    @Test
    void ask_viewerForbiddenField_mentionsViewerAndAnalyst(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            String infoQuery = "{\"intent\":\"LIST_PACKETS\",\"filters\":[{\"field\":\"info\",\"op\":\"contains\",\"value\":\"GET\"}],\"limit\":10}";
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.response(new LlmResponse(infoQuery, 10, 5, 1, "fake-model"));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.VIEWER);

            AskPresenter.AskViewModel vm = presenter.ask("What's in the HTTP path?");

            assertEquals("REJECTED", vm.status());
            assertTrue(vm.rejectionText().contains("Viewer"));
            assertTrue(vm.rejectionText().contains("Analyst"));
        }
    }

    @Test
    void ask_llmUnauthorized_statusErrorNamesApiKeyNeverMalformed(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.error(new LlmException("Unauthorized", 401));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("q");

            assertEquals("ERROR", vm.status());
            assertTrue(vm.rejectionText().contains("API key"));
            assertTrue(vm.rejectionText().contains("NPS_LLM_API_KEY"));
            assertFalse(vm.rejectionText().toLowerCase(java.util.Locale.ROOT).contains("malformed"));
        }
    }

    @Test
    void ask_llmRateLimited_statusErrorMentionsRateLimit(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.error(new LlmException("Too many requests", 429));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("q");

            assertEquals("ERROR", vm.status());
            assertTrue(vm.rejectionText().contains("Rate limit"));
        }
    }

    @Test
    void ask_llmConnectFailure_statusErrorCannotReachProvider(@TempDir Path dir) throws Exception {
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            QueuedLlmClient fake = new QueuedLlmClient();
            fake.error(new LlmException("network down", new ConnectException("refused")));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel vm = presenter.ask("q");

            assertEquals("ERROR", vm.status());
            assertTrue(vm.rejectionText().contains("Can't reach the LLM provider"));
        }
    }

    @Test
    void ask_afterFailingAsk_resetAllowsSuccessfulAsk(@TempDir Path dir) throws Exception {
        Instant anchor = Instant.parse("2026-01-01T00:10:00Z");
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"))) {
            store.insertAll(List.of(row(1, anchor, "10.0.0.5", 22)));

            QueuedLlmClient fake = new QueuedLlmClient();
            fake.error(new LlmException("Unauthorized", 401));
            RecordingLlmClient llm = new RecordingLlmClient(fake);
            AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

            AskPresenter.AskViewModel first = presenter.ask("q1");
            assertEquals("ERROR", first.status());

            fake.response(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
            fake.response(new LlmResponse("{\"claims\":[],\"insufficient_evidence\":[]}", 5, 5, 1, "fake-model"));
            AskPresenter.AskViewModel second = presenter.ask("q2");

            assertEquals("OK", second.status());
        }
    }

    @Test
    void ask_closedStoreDuringQuery_statusErrorEvidenceDatabaseError(@TempDir Path dir) throws Exception {
        SqliteEvidenceStore store = new SqliteEvidenceStore(dir.resolve("evidence.db"));
        store.close();

        QueuedLlmClient fake = new QueuedLlmClient();
        fake.response(new LlmResponse(PORT22_QUERY_JSON, 10, 20, 5, "fake-model"));
        RecordingLlmClient llm = new RecordingLlmClient(fake);
        AskPresenter presenter = presenterFor(store, llm, Role.ANALYST);

        AskPresenter.AskViewModel vm = presenter.ask("who connected on port 22?");

        assertEquals("ERROR", vm.status());
        assertTrue(vm.rejectionText().contains("Evidence database error"));
    }
}
