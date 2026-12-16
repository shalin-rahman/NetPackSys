package core;

import core.capture.CaptureFailedException;
import core.capture.CaptureService;
import core.capture.PacketHandler;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** T16: a failing capture surfaces as {@link CaptureFailedException}, after the partial log is flushed. */
class CaptureFailurePropagationTest {

    @TempDir
    Path dir;

    /** Hands {@code packets} HTTP packets to the handler, then throws {@code failure} (or returns if it is null). */
    private static final class FakeCapture implements CaptureService {
        private final int packets;
        private final Exception failure;

        FakeCapture(int packets, Exception failure) {
            this.packets = packets;
            this.failure = failure;
        }

        @Override
        public void startCapture(PacketHandler handler, int maxSeconds) throws Exception {
            for (int i = 1; i <= packets; i++) {
                handler.handle(SyntheticPacketFactory.httpRequestStub(i));
            }
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public void close() {
        }
    }

    private Config config(Path log) {
        return new Config("fake", "SIMULATED", 5, Set.of("ALL"), log.toString());
    }

    @Test
    void failureAfterPackets_throwsWithCountAndCause() {
        IOException cause = new IOException("adapter gone");
        PacketAnalyzerApp app = new PacketAnalyzerApp(config(dir.resolve("a.txt")), new FakeCapture(3, cause));

        CaptureFailedException ex = assertThrows(CaptureFailedException.class, app::run);
        assertEquals(3, ex.packetsBeforeFailure());
        assertSame(cause, ex.getCause());
    }

    @Test
    void immediateFailure_throwsWithZeroPackets() {
        IllegalStateException cause = new IllegalStateException("driver error");
        PacketAnalyzerApp app = new PacketAnalyzerApp(config(dir.resolve("b.txt")), new FakeCapture(0, cause));

        CaptureFailedException ex = assertThrows(CaptureFailedException.class, app::run);
        assertEquals(0, ex.packetsBeforeFailure());
        assertSame(cause, ex.getCause());
    }

    @Test
    void failureAfterPackets_partialLogIsFlushedAndClosed() throws IOException {
        Path log = dir.resolve("c.txt");
        PacketAnalyzerApp app = new PacketAnalyzerApp(config(log), new FakeCapture(3, new IOException("adapter gone")));
        assertThrows(CaptureFailedException.class, app::run);

        long blocks = Files.readAllLines(log).stream().filter("----"::equals).count();
        assertEquals(3, blocks);
        Files.delete(log);   // on Windows this fails if the writer still holds the file open
    }

    @Test
    void normalReturn_isNotAFailure() throws Exception {
        PacketAnalyzerApp app = new PacketAnalyzerApp(config(dir.resolve("d.txt")), new FakeCapture(2, null));
        assertEquals(2, app.run());
    }

    @Test
    void countIsWhatWasWritten_notWhatWasSeen() throws Exception {
        Config dnsOnly = new Config("fake", "SIMULATED", 5, Set.of("DNS"), dir.resolve("e.txt").toString());
        assertEquals(0, new PacketAnalyzerApp(dnsOnly, new FakeCapture(3, null)).run());

        PacketAnalyzerApp failing = new PacketAnalyzerApp(dnsOnly, new FakeCapture(3, new IOException("adapter gone")));
        assertEquals(0, assertThrows(CaptureFailedException.class, failing::run).packetsBeforeFailure());
    }
}
