package core;

import core.formatter.TabRowPacketFormatter;
import core.output.OutputWriter;
import core.parser.FrameParser;
import core.parser.LinkParser;
import core.parser.NetworkParser;
import core.parser.TransportParser;
import core.util.SyntheticPacketFactory;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class PacketAnalyzerAppTest {

    @Test
    void simulationProducesPackets() throws Exception {
        Path tempLog = Files.createTempFile("packet-log", ".txt");
        Config cfg = new Config("sim", "SIMULATED", 1, Set.of("ALL"), tempLog.toString());
        PacketAnalyzerApp app = new PacketAnalyzerApp(cfg);
        long count = app.run();
        assertTrue(count > 0, "Simulation should produce packets");
        assertTrue(Files.size(tempLog) > 0, "Log file should contain output");
    }

    @Test
    void processorFiltersRequestedProtocol() {
        CaptureListWriter consoleWriter = new CaptureListWriter();
        CaptureListWriter fileWriter = new CaptureListWriter();
        PacketProcessor processor = new PacketProcessor(
                List.of(new FrameParser("SIM"), new LinkParser(), new NetworkParser(), new TransportParser()),
                new TabRowPacketFormatter(),
                consoleWriter,
                fileWriter,
                Set.of("HTTP")
        );

        PcapPacketStub stub = SyntheticPacketFactory.httpRequestStub(1);
        processor.process(stub, 1);

        assertEquals(1, processor.getFilteredPacketCount(), "HTTP packet should be counted");
        assertFalse(consoleWriter.rows.isEmpty(), "Console writer should receive rows");
        assertFalse(fileWriter.rows.isEmpty(), "File writer should receive rows");
    }

    @Test
    void unwritableLogClosesTheCapture(@org.junit.jupiter.api.io.TempDir Path dir) {
        boolean[] closed = {false};
        core.capture.CaptureService capture = new core.capture.CaptureService() {
            @Override
            public void startCapture(core.capture.PacketHandler handler, int maxSeconds) {
                fail("never started");
            }

            @Override
            public void close() {
                closed[0] = true;
            }
        };
        Config cfg = new Config("eth0", "test", 1, Set.of("ALL"), dir.resolve("missing").resolve("log.txt").toString());

        assertThrows(RuntimeException.class, () -> new PacketAnalyzerApp(cfg, capture));
        assertTrue(closed[0], "the adapter handle is released");
    }

    // ---- T21: the traffic generator runs around a live capture, never in simulation

    private static final core.capture.GeneratorOptions GENERATE = new core.capture.GeneratorOptions(true, null,
            List.of("example.com"), null, java.time.Duration.ofMillis(200), Set.of("ALL"), null);

    @Test
    void liveCaptureStartsAndStopsTheGenerator(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        CountingActions actions = new CountingActions();
        Config cfg = new Config("eth0", "Test adapter", 1, Set.of("ALL"), dir.resolve("live.txt").toString());
        PacketAnalyzerApp app = new PacketAnalyzerApp(cfg, new IdleCapture(1200, null), GENERATE, actions);
        app.run();

        core.capture.GeneratorReport report = app.lastGeneratorReport();
        assertTrue(report.sent() >= 2, "generator ran during the capture: " + report);
        assertEquals(actions.calls.get(), report.sent());
        int atStop = actions.calls.get();
        Thread.sleep(400);
        assertEquals(atStop, actions.calls.get(), "stopped with the capture");
    }

    @Test
    void reportIsAvailableWhenTheCaptureFails(@org.junit.jupiter.api.io.TempDir Path dir) {
        CountingActions actions = new CountingActions();
        Config cfg = new Config("eth0", "Test adapter", 1, Set.of("ALL"), dir.resolve("fail.txt").toString());
        PacketAnalyzerApp app = new PacketAnalyzerApp(cfg, new IdleCapture(700, new IOException("adapter gone")),
                GENERATE, actions);
        assertThrows(core.capture.CaptureFailedException.class, app::run);
        assertTrue(app.lastGeneratorReport().sent() >= 1);
    }

    @Test
    void simulationNeverStartsTheGenerator(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        CountingActions actions = new CountingActions();
        Config cfg = new Config("sim", "SIMULATED", 1, Set.of("ALL"), dir.resolve("sim.txt").toString());
        PacketAnalyzerApp app = new PacketAnalyzerApp(cfg, new IdleCapture(700, null), GENERATE, actions);
        app.run();
        assertEquals(0, actions.calls.get());
        assertEquals(new core.capture.GeneratorReport(0, 0, 0, 0, 0, 0), app.lastGeneratorReport());
    }

    @Test
    void disabledGeneratorReportsZeros(@org.junit.jupiter.api.io.TempDir Path dir) throws Exception {
        Config cfg = new Config("eth0", "Test adapter", 1, Set.of("ALL"), dir.resolve("off.txt").toString());
        PacketAnalyzerApp app = new PacketAnalyzerApp(cfg, new IdleCapture(300, null));
        app.run();
        assertEquals(0, app.lastGeneratorReport().sent());
    }

    /** Sees no packets; runs for {@code millis}, then returns or throws {@code failure}. */
    private record IdleCapture(long millis, Exception failure) implements core.capture.CaptureService {
        @Override
        public void startCapture(core.capture.PacketHandler handler, int maxSeconds) throws Exception {
            Thread.sleep(millis);
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public void close() {
            // nothing to release
        }
    }

    private static final class CountingActions implements core.capture.TrafficActions {
        final java.util.concurrent.atomic.AtomicInteger calls = new java.util.concurrent.atomic.AtomicInteger();

        @Override
        public void dnsQuery(String name) {
            calls.incrementAndGet();
        }

        @Override
        public void httpGet(String host) {
            calls.incrementAndGet();
        }

        @Override
        public void httpsGet(String host) {
            calls.incrementAndGet();
        }

        @Override
        public boolean tcpConnect(java.net.InetAddress host, int port) {
            return false;
        }
    }

    @Test
    void delayInfoTotalsAccumulate() {
        DelayInfo info = new DelayInfo(1.0, 2.0, 3.0, 4.0, "test");
        assertEquals(10.0, info.totalDelay(), 0.0001);
    }

    private static final class CaptureListWriter implements OutputWriter {
        private final List<String> rows = new ArrayList<>();

        @Override
        public void writeRows(List<String> newRows) {
            rows.addAll(newRows);
        }

        @Override
        public void close() throws IOException {
            // no-op
        }
    }
}


