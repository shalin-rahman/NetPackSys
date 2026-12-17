package presenter;

import core.capture.CaptureFailedException;
import core.capture.GeneratorReport;
import core.llm.LlmException;
import org.pcap4j.core.PcapNativeException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import presenter.UserMessages.Level;
import presenter.UserMessages.Operation;
import presenter.UserMessages.UserMessage;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.net.ConnectException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.file.AccessDeniedException;
import java.nio.file.NoSuchFileException;
import java.sql.SQLException;
import java.util.concurrent.CancellationException;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class UserMessagesTest {

    static Stream<Arguments> knownExceptions() {
        return Stream.of(
                Arguments.of(new NoSuchFileException("x"), Level.ERROR, "File not found"),
                Arguments.of(new FileNotFoundException("x"), Level.ERROR, "File not found"),
                Arguments.of(new AccessDeniedException("x"), Level.ERROR, "Permission denied"),
                Arguments.of(new IOException("disk full"), Level.ERROR, "Couldn't read/write the file"),
                Arguments.of(new SQLException("boom"), Level.ERROR, "Evidence database error"),
                Arguments.of(new LlmException("x", 401), Level.ERROR, "API key rejected"),
                Arguments.of(new LlmException("x", 403), Level.ERROR, "API key rejected"),
                Arguments.of(new LlmException("x", 404), Level.ERROR, "Model not found"),
                Arguments.of(new LlmException("x", 429), Level.WARNING, "Rate limit reached"),
                Arguments.of(new LlmException("x", 500), Level.WARNING, "LLM provider unavailable"),
                Arguments.of(new LlmException("x", 503), Level.WARNING, "LLM provider unavailable"),
                Arguments.of(new ConnectException("x"), Level.ERROR, "Can't reach the LLM provider"),
                Arguments.of(new UnknownHostException("x"), Level.ERROR, "Can't reach the LLM provider"),
                Arguments.of(new HttpTimeoutException("x"), Level.WARNING, "LLM took too long"),
                Arguments.of(new IllegalStateException("NPS_LLM_API_KEY is not set"), Level.ERROR, "LLM not configured"),
                Arguments.of(new IllegalStateException("NPS_LLM_TIMEOUT_SECONDS must be a positive integer, got 'x'"),
                        Level.ERROR, "LLM timeout setting invalid"),
                Arguments.of(new IllegalArgumentException("NPS_LLM_TIMEOUT_SECONDS must be a positive integer, got '0'"),
                        Level.ERROR, "LLM timeout setting invalid"),
                Arguments.of(new InterruptedException(), Level.INFO, "Cancelled"),
                Arguments.of(new CancellationException(), Level.INFO, "Cancelled"),
                Arguments.of(new OutOfMemoryError(), Level.ERROR, "Not enough memory")
        );
    }

    @Test
    void askConfig_timeoutError_namesTimeoutNotKeyOrModel() {
        UserMessage msg = UserMessages.fromException(Operation.ASK,
                new IllegalStateException("NPS_LLM_TIMEOUT_SECONDS must be a positive integer, got 'abc'"));
        assertTrue(msg.what().contains("NPS_LLM_TIMEOUT_SECONDS"), msg.what());
        assertFalse(msg.what().contains("NPS_LLM_API_KEY"), msg.what());
        assertFalse(msg.what().contains("NPS_LLM_MODEL"), msg.what());
    }

    @Test
    void askConfig_unclassified_fallsBackToLlmSettings() {
        assertEquals("LLM not configured — check Tools → LLM Settings",
                UserMessages.askConfigError(new IllegalArgumentException("Unknown LLM provider 'x'")));
        assertEquals("LLM timeout setting invalid — check Tools → LLM Settings",
                UserMessages.askConfigError(new IllegalStateException("NPS_LLM_TIMEOUT_SECONDS must be ...")));
    }

    @ParameterizedTest
    @MethodSource("knownExceptions")
    void fromException_mapsKnownTypes(Throwable t, Level expectedLevel, String expectedTitle) {
        UserMessage msg = UserMessages.fromException(Operation.LOAD_LOG, t);
        assertEquals(expectedLevel, msg.level());
        assertEquals(expectedTitle, msg.title());
    }

    @Test
    void fromException_walksCauseChainToFindKnownType() {
        RuntimeException wrapper = new RuntimeException("wrapped", new NoSuchFileException("missing.txt"));
        UserMessage msg = UserMessages.fromException(Operation.LOAD_LOG, wrapper);
        assertEquals("File not found", msg.title());
    }

    @Test
    void fromException_selfReferencingCauseDoesNotLoop() {
        Exception a = new Exception("a");
        Exception b = new Exception("b", a);
        a.initCause(b);

        UserMessage msg = UserMessages.fromException(Operation.LOAD_LOG, a);
        assertEquals("Unexpected error", msg.title());
    }

    @Test
    void fromException_unknownType_isUnexpectedErrorWithLogPathHint() {
        UserMessage msg = UserMessages.fromException(Operation.LOAD_LOG, new RuntimeException("something odd"));
        assertEquals(Level.ERROR, msg.level());
        assertEquals("Unexpected error", msg.title());
        assertTrue(msg.hint().contains(".netpacksys"));
        assertTrue(msg.hint().contains("ui.log"));
    }

    @Test
    void fromException_detailsNeverContainStackFrameOrNewlineAndAreBounded() {
        String longMessage = "x".repeat(400);
        UserMessage msg = UserMessages.fromException(Operation.LOAD_LOG, new RuntimeException(longMessage));
        assertFalse(msg.details().contains("\tat "));
        assertFalse(msg.details().contains("\n"));
        assertTrue(msg.details().length() <= 300);
    }

    @Test
    void fromException_nullMessageNeverShowsLiteralNull() {
        UserMessage msg = UserMessages.fromException(Operation.LOAD_LOG, new RuntimeException());
        assertFalse(msg.details().contains("null"));
        assertTrue(msg.details().contains("(no message)"));
    }

    @Test
    void demoLoaded_isSuccessAndSaysSynthetic() {
        UserMessage msg = UserMessages.demoLoaded("portScan22", 1594);
        assertEquals(Level.SUCCESS, msg.level());
        assertTrue(msg.what().startsWith("Loaded demo portScan22: "));
        assertTrue(msg.what().endsWith(" synthetic packets"));
    }

    @Test
    void loadResult_zeroPacketsAndZeroSkipped_isWarning() {
        UserMessage msg = UserMessages.loadResult("log.txt", 0, 0, 100);
        assertEquals(Level.WARNING, msg.level());
        assertEquals("No packets found", msg.title());
    }

    @Test
    void loadResult_skippedBlocks_isWarning() {
        UserMessage msg = UserMessages.loadResult("log.txt", 5, 2, 100);
        assertEquals(Level.WARNING, msg.level());
        assertTrue(msg.what().contains("5") && msg.what().contains("2"));
    }

    @Test
    void loadResult_success_mentionsCountAndSeconds() {
        UserMessage msg = UserMessages.loadResult("log.txt", 1234, 0, 800);
        assertEquals(Level.SUCCESS, msg.level());
        assertTrue(msg.what().contains("1,234"));
        assertTrue(msg.what().contains("0.8 s"));
    }

    @Test
    void captureResult_zeroPackets_mentionsProtocolsAndDuration() {
        UserMessage msg = UserMessages.captureResult(0, 10, "ALL", "out.txt");
        assertEquals(Level.WARNING, msg.level());
        assertTrue(msg.hint().contains("ALL"));
        assertTrue(msg.hint().contains("10"));
    }

    @Test
    void captureResult_nonZeroPackets_isSuccess() {
        UserMessage msg = UserMessages.captureResult(42, 10, "ALL", "out.txt");
        assertEquals(Level.SUCCESS, msg.level());
    }

    // ---- T21: generator and probe summary

    @Test
    void captureResult_withGeneratedTraffic_appendsCount() {
        UserMessage msg = UserMessages.captureResult(42, 10, "ALL", "out.txt",
                new GeneratorReport(4, 4, 4, 0, 0, 0), null);
        assertEquals(Level.SUCCESS, msg.level());
        assertEquals("Captured 42 packets to out.txt. · generated 12 requests", msg.what());
        assertEquals("", msg.hint());
    }

    @Test
    void captureResult_allGeneratedFailed_addsNetworkHint() {
        UserMessage msg = UserMessages.captureResult(5, 10, "ALL", "out.txt",
                new GeneratorReport(0, 0, 0, 4, 0, 0), null);
        assertTrue(msg.what().endsWith(" · generated 0 requests, 4 failed"), msg.what());
        assertEquals("No generated request got through — check the network connection or firewall"
                + " (or set NPS_GEN_DNS to your router).", msg.hint());
    }

    @Test
    void withGeneratorSummary_captureFailure_appendsSummaryAndKeepsT16Message() {
        UserMessage failure = UserMessages.fromException(Operation.CAPTURE,
                new CaptureFailedException(5, new IOException()));
        UserMessage msg = UserMessages.withGeneratorSummary(failure,
                new GeneratorReport(2, 1, 1, 1, 30, 2), "192.168.1.1");
        assertEquals(failure.level(), msg.level());
        assertEquals(failure.title(), msg.title());
        assertEquals(failure.what() + " · generated 4 requests, 1 failed · probed 30 ports on 192.168.1.1 (2 open)",
                msg.what());
        assertEquals(failure.hint(), msg.hint());
        assertEquals(failure.details(), msg.details());
    }

    @Test
    void withGeneratorSummary_noReportOrNothingGenerated_isUnchanged() {
        UserMessage failure = UserMessages.fromException(Operation.CAPTURE,
                new CaptureFailedException(5, new IOException()));
        assertEquals(failure, UserMessages.withGeneratorSummary(failure, null, null));
        assertEquals(failure, UserMessages.withGeneratorSummary(failure, GeneratorReport.NONE, "192.168.1.1"));
    }

    @Test
    void captureResult_zeroPacketsAllGeneratedFailed_hintNamesTheNetwork() {
        UserMessage msg = UserMessages.captureResult(0, 10, "ALL", "out.txt",
                new GeneratorReport(0, 0, 0, 4, 0, 0), null);
        assertEquals(Level.WARNING, msg.level());
        assertTrue(msg.what().contains("4 failed"));
        assertTrue(msg.hint().startsWith("No generated request got through"));
    }

    @Test
    void captureResult_someFailed_listsFailures() {
        UserMessage msg = UserMessages.captureResult(42, 10, "ALL", "out.txt",
                new GeneratorReport(3, 3, 3, 2, 0, 0), null);
        assertTrue(msg.what().endsWith(" · generated 9 requests, 2 failed"), msg.what());
        assertEquals("", msg.hint());
    }

    @Test
    void captureResult_withProbe_appendsProbeSummary() {
        UserMessage msg = UserMessages.captureResult(42, 10, "ALL", "out.txt",
                new GeneratorReport(4, 4, 4, 0, 62, 3), "192.168.1.1");
        assertTrue(msg.what().endsWith(" · generated 12 requests · probed 62 ports on 192.168.1.1 (3 open)"),
                msg.what());
    }

    @Test
    void captureResult_generatorIdleOrAbsent_unchanged() {
        String plain = UserMessages.captureResult(42, 10, "ALL", "out.txt").what();
        assertEquals(plain, UserMessages.captureResult(42, 10, "ALL", "out.txt", null, null).what());
        assertEquals(plain, UserMessages.captureResult(42, 10, "ALL", "out.txt", GeneratorReport.NONE, null).what());
    }

    @Test
    void fileSize_boundaries() {
        assertEquals("0 B", UserMessages.fileSize(0));
        assertEquals("1023 B", UserMessages.fileSize(1023));
        assertEquals("1.0 KB", UserMessages.fileSize(1024));
        assertEquals("1.5 KB", UserMessages.fileSize(1536));
        assertEquals("2.3 MB", UserMessages.fileSize(2_400_000));
    }

    // ---- T16: capture failures ----

    @Test
    void captureFailedAfterPackets_isWarningStoppedEarly() {
        UserMessage msg = UserMessages.fromException(Operation.CAPTURE, new CaptureFailedException(5, new IOException()));
        assertEquals(Level.WARNING, msg.level());
        assertEquals("Capture stopped early", msg.title());
        assertTrue(msg.what().contains("5"), msg.what());
    }

    @Test
    void captureFailedWithZeroPackets_isStillStoppedEarly_notADriverError() {
        UserMessage msg = UserMessages.fromException(Operation.CAPTURE,
                new CaptureFailedException(0, new PcapNativeException("x")));
        assertEquals(Level.WARNING, msg.level());
        assertEquals("Capture stopped early", msg.title());
        assertEquals("The capture failed before any packet was recorded.", msg.what());
        assertEquals("Check the network adapter and try again.", msg.hint());
    }

    @Test
    void captureFailedAfterPackets_hintIsAlwaysTheAdapterHint() {
        UserMessage npcap = UserMessages.fromException(Operation.CAPTURE,
                new CaptureFailedException(7, new PcapNativeException("x")));
        assertEquals(Level.WARNING, npcap.level());
        assertEquals("Check the network adapter and try again.", npcap.hint());

        UserMessage unknown = UserMessages.fromException(Operation.CAPTURE,
                new CaptureFailedException(7, new RuntimeException("x")));
        assertEquals("Check the network adapter and try again.", unknown.hint());
    }

    @Test
    void captureWasRunning_walksTheCauseChain() {
        assertTrue(UserMessages.captureWasRunning(
                new RuntimeException(new CaptureFailedException(0, new IOException()))));
        assertFalse(UserMessages.captureWasRunning(new PcapNativeException("failed to open")));
        assertFalse(UserMessages.captureWasRunning(null));
    }
}
