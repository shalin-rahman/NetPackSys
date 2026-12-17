package core;

import core.capture.CaptureFailedException;
import core.capture.CaptureService;
import core.capture.GeneratorOptions;
import core.capture.GeneratorReport;
import core.capture.PcapCaptureService;
import core.capture.SimulatedCaptureService;
import core.capture.SocketTrafficActions;
import core.capture.TrafficActions;
import core.capture.TrafficGenerator;
import core.formatter.TabRowPacketFormatter;
import core.output.ConsoleOutputAccumulator;
import core.output.FileOutputWriter;
import core.parser.FrameParser;
import core.parser.LayerParser;
import core.parser.LinkParser;
import core.parser.NetworkParser;
import core.parser.TransportParser;

import java.time.Clock;
import java.util.List;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;

public final class PacketAnalyzerApp {
    private final Config cfg;
    private final CaptureService capture;
    private final PacketProcessor processor;
    private final StructuredBatchExecutor executor;
    private final ConsoleOutputAccumulator consoleAccumulator;
    private final FileOutputWriter fileWriter;
    private final GeneratorOptions generatorOptions;
    private final TrafficActions trafficActions;
    private volatile GeneratorReport lastGeneratorReport = GeneratorReport.NONE;

    public PacketAnalyzerApp(Config cfg) throws org.pcap4j.core.PcapNativeException {
        this(cfg, GeneratorOptions.disabled());
    }

    /** T21: {@code generator} sends test traffic during a live capture; ignored in Simulation Mode. */
    public PacketAnalyzerApp(Config cfg, GeneratorOptions generator) throws org.pcap4j.core.PcapNativeException {
        this(cfg, captureFor(cfg), generator, new SocketTrafficActions(generator));
    }

    private static CaptureService captureFor(Config cfg) throws org.pcap4j.core.PcapNativeException {
        if ("sim".equalsIgnoreCase(cfg.iface())) {
            return new SimulatedCaptureService();
        }
        CaptureService cs = new PcapCaptureService(cfg.iface());
        System.out.println(" Live capture initialized on: " + cfg.usedNetwork());
        return cs;
    }

    /** Test seam (T16): runs {@code capture} instead of opening an interface. */
    PacketAnalyzerApp(Config cfg, CaptureService capture) {
        this(cfg, capture, GeneratorOptions.disabled(), null);
    }

    /** Test seam (T21): {@code actions} stands in for the real sockets. */
    PacketAnalyzerApp(Config cfg, CaptureService capture, GeneratorOptions generator, TrafficActions actions) {
        this.cfg = cfg;
        this.capture = capture;
        this.generatorOptions = generator;
        this.trafficActions = actions;
        this.consoleAccumulator = new ConsoleOutputAccumulator();
        this.fileWriter = openLogOrCloseCapture(cfg.outFile(), capture);

        List<LayerParser> parsers = List.of(
                new FrameParser(cfg.usedNetwork()),
                new LinkParser(),
                new NetworkParser(),
                new TransportParser()
        );

        this.processor = new PacketProcessor(parsers, new TabRowPacketFormatter(), consoleAccumulator, fileWriter, cfg.protocols());
        this.executor = new StructuredBatchExecutor(Executors.newVirtualThreadPerTaskExecutor());
    }

    /** run() closes the capture; if the log can't be opened run() never happens, so release the adapter here. */
    private static FileOutputWriter openLogOrCloseCapture(String outFile, CaptureService capture) {
        try {
            return new FileOutputWriter(outFile);
        } catch (RuntimeException e) {
            try {
                capture.close();
            } catch (Exception closeFailure) {
                e.addSuppressed(closeFailure);
            }
            throw e;
        }
    }

    /** Captures and returns the number of packets written to the log: those that passed the protocol filter. */
    public long run() throws Exception {
        System.out.printf(" Capturing for %ds, protocols=%s%n", cfg.durationSec(), cfg.protocols());
        final AtomicLong count = new AtomicLong(0);
        long start = System.currentTimeMillis();
        final long deadline = start + cfg.durationSec() * 1000L;

        final ExecutorService captureExecutor = Executors.newSingleThreadExecutor();

        final StructuredBatchExecutor finalExecutor = this.executor;
        final PacketProcessor finalProcessor = this.processor;

        // T16: a capture failure is kept here and rethrown after the finally block, so the executor drains,
        // the partial log is flushed and closed, and the final report prints first.
        Throwable captureFailure = null;
        TrafficGenerator generator = createGenerator();

        try (CaptureService cap = capture) {
            Future<Void> captureFuture = captureExecutor.submit(() -> {
                capture.startCapture(packet -> {
                    if (System.currentTimeMillis() > deadline) {
                        return false;
                    }

                    final long n = count.incrementAndGet();
                    finalExecutor.submitBatchTask(() -> finalProcessor.process(packet, n));
                    return true;
                }, cfg.durationSec());
                return null;
            });

            if (generator != null) {
                // Give the adapter a moment to open, so the first generated packets are captured.
                try {
                    Thread.sleep(GENERATOR_START_DELAY_MS);
                    generator.start();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }

            while (!captureFuture.isDone()) {
               // ...
                long remainingSec = (deadline - System.currentTimeMillis() + 999) / 1000;
                if (remainingSec < 0) remainingSec = 0;

                System.out.printf("\r Time Remaining: %d seconds. Packets processed: %d", remainingSec, count.get());

                if (remainingSec == 0) break;

                try {
                    Thread.sleep(1000);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }

            System.out.println();

            try {
                captureFuture.get(cfg.durationSec() + 2, TimeUnit.SECONDS);
            } catch (TimeoutException e) {
                System.err.println(" Capture thread timed out during termination, forcing shutdown.");
                captureFuture.cancel(true);
            } catch (ExecutionException e) {
                captureFailure = e.getCause() != null ? e.getCause() : e;
            }

        } finally {
            if (generator != null) {
                lastGeneratorReport = generator.stopAndReport();
            }
            captureExecutor.shutdownNow();
            executor.shutdownAndAwait();
            
            // Close file writer AFTER tasks complete
            try {
                fileWriter.close();
            } catch (Exception e) {
                System.err.println(" Could not finish writing the log file; it may be incomplete.");
            }

            long totalPackets = count.get();
            long filteredPackets = processor.getFilteredPacketCount();
            consoleAccumulator.printFinalReport(filteredPackets, totalPackets);
            long skipped = executor.failedTaskCount();
            if (skipped > 0) {
                System.out.printf(" Skipped %d packet(s) that could not be decoded; they are not in the log.%n", skipped);
            }
            if (generator != null) {
                printGeneratorSummary(lastGeneratorReport);
            }
        }
        if (captureFailure != null) {
            throw new CaptureFailedException(processor.getFilteredPacketCount(), captureFailure);
        }
        return processor.getFilteredPacketCount();
    }

    /** T21: what the traffic generator did in the last {@link #run()}; all zeros when it did not run. */
    public GeneratorReport lastGeneratorReport() {
        return lastGeneratorReport;
    }

    private static final long GENERATOR_START_DELAY_MS = 300;

    /** Null in Simulation Mode or when the generator is off. */
    private TrafficGenerator createGenerator() {
        if (generatorOptions == null || !generatorOptions.enabled() || "sim".equalsIgnoreCase(cfg.iface())) {
            return null;
        }
        GeneratorOptions opts = generatorOptions;
        if (opts.localAddress() == null) {
            System.out.println(" Generated traffic may not leave through " + cfg.usedNetwork());
        }
        if (opts.probe() != null && opts.probe().host().equals(opts.localAddress())) {
            // Windows keeps traffic to its own address off the wire, so the capture would not see the probe.
            System.out.println(" " + opts.probe().host().getHostAddress()
                    + " is this adapter's own address; skipping the probe.");
            opts = opts.withoutProbe();
        }
        return new TrafficGenerator(opts, trafficActions, Clock.systemUTC());
    }

    private void printGeneratorSummary(GeneratorReport r) {
        System.out.printf(" Generated traffic: %d DNS, %d HTTP, %d HTTPS (%d failed)%n", r.dns(), r.http(), r.https(),
                r.failed());
        if (r.sent() == 0 && r.failed() > 0) {
            System.out.println(" No generated request got through: check the network connection or firewall"
                    + " (or set " + GeneratorOptions.DNS_ENV + " to your router).");
        }
        if (generatorOptions.probe() != null && r.probed() > 0) {
            System.out.printf(" Probed %d ports on %s: %d open%n", r.probed(),
                    generatorOptions.probe().host().getHostAddress(), r.openPorts());
        }
    }
}


