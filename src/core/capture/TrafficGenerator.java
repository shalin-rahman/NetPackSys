package core.capture;

import java.io.IOException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * T21: sends a small, rate-limited mix of DNS lookups, HTTP GETs and HTTPS handshakes while a live capture runs,
 * so the capture always holds DNS/HTTP/TLS rows. With a {@link ProbeTarget} it also runs one TCP connect probe
 * against that private host. Failures are counted, never thrown or printed.
 */
public final class TrafficGenerator implements AutoCloseable {

    /** Waits; a seam so tests can run the probe on a fake clock. */
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    enum Kind { DNS, HTTP, HTTPS }

    static final int BACKOFF_AFTER = 5;
    static final Duration BACKOFF_INTERVAL = Duration.ofSeconds(5);
    static final Duration PROBE_DELAY = Duration.ofSeconds(2);
    static final Duration PROBE_GAP = Duration.ofMillis(50);   // at most 20 connects/s
    private static final Duration JOIN_SLACK = Duration.ofSeconds(3);

    private final GeneratorOptions opts;
    private final TrafficActions actions;
    private final Clock clock;
    private final Sleeper sleeper;
    private final List<Kind> kinds;
    private final SecureRandom random = new SecureRandom();

    private final AtomicInteger dns = new AtomicInteger();
    private final AtomicInteger http = new AtomicInteger();
    private final AtomicInteger https = new AtomicInteger();
    private final AtomicInteger failed = new AtomicInteger();
    private final AtomicInteger probed = new AtomicInteger();
    private final AtomicInteger openPorts = new AtomicInteger();

    private volatile boolean running;
    private int tickCount;
    private int consecutiveFailures;
    private Instant lastAttempt = Instant.MIN;
    private Thread trafficThread;
    private Thread probeThread;
    private GeneratorReport finalReport;

    public TrafficGenerator(GeneratorOptions opts, TrafficActions actions, Clock clock) {
        this(opts, actions, clock, duration -> Thread.sleep(duration.toMillis()));
    }

    TrafficGenerator(GeneratorOptions opts, TrafficActions actions, Clock clock, Sleeper sleeper) {
        this.opts = opts;
        this.actions = actions;
        this.clock = clock;
        this.sleeper = sleeper;
        this.kinds = kindsFor(opts.protocols());
    }

    /** DNS if ALL|DNS|UDP, HTTP if ALL|HTTP|TCP, HTTPS if ALL|TLS|TCP. */
    static List<Kind> kindsFor(Set<String> protocols) {
        boolean all = protocols.contains("ALL");
        List<Kind> result = new ArrayList<>();
        if (all || protocols.contains("DNS") || protocols.contains("UDP")) {
            result.add(Kind.DNS);
        }
        if (all || protocols.contains("HTTP") || protocols.contains("TCP")) {
            result.add(Kind.HTTP);
        }
        if (all || protocols.contains("TLS") || protocols.contains("TCP")) {
            result.add(Kind.HTTPS);
        }
        return List.copyOf(result);
    }

    /** Starts one virtual thread for the traffic (and one for the probe); no-op when disabled or nothing to send. */
    public synchronized void start() {
        if (!opts.enabled() || running || finalReport != null) {
            return;
        }
        running = true;
        if (!kinds.isEmpty()) {
            trafficThread = Thread.ofVirtual().name("nps-traffic-generator").start(this::trafficLoop);
        }
        if (opts.probe() != null) {
            probeThread = Thread.ofVirtual().name("nps-port-probe").start(this::probeLoop);
        }
    }

    /** Stops within one interval plus one action timeout and returns the totals. Idempotent. */
    public synchronized GeneratorReport stopAndReport() {
        if (finalReport != null) {
            return finalReport;
        }
        requestStop();
        Duration wait = opts.interval().plus(JOIN_SLACK);
        for (Thread t : new Thread[]{trafficThread, probeThread}) {
            if (t != null) {
                t.interrupt();
                join(t, wait);
            }
        }
        finalReport = snapshot();
        return finalReport;
    }

    @Override
    public void close() {
        stopAndReport();
    }

    /** Asks both loops to end after their current action, without waiting. */
    void requestStop() {
        running = false;
    }

    boolean started() {
        return trafficThread != null || probeThread != null;
    }

    /** Waits for the probe to finish; true when it has (or never ran). */
    boolean awaitProbe(Duration timeout) {
        Thread t = probeThread;
        return t == null || join(t, timeout);
    }

    /** One step of the round robin over kinds × hosts; skipped while backing off after repeated failures. */
    void tick() {
        if (kinds.isEmpty()) {
            return;
        }
        Instant now = clock.instant();
        if (consecutiveFailures >= BACKOFF_AFTER && now.isBefore(lastAttempt.plus(BACKOFF_INTERVAL))) {
            return;
        }
        lastAttempt = now;
        Kind kind = kinds.get(tickCount % kinds.size());
        String host = opts.hosts().get((tickCount / kinds.size()) % opts.hosts().size());
        tickCount++;
        try {
            switch (kind) {
                case DNS -> {
                    actions.dnsQuery(String.format("nps-%08x.%s", random.nextInt(), host));
                    dns.incrementAndGet();
                }
                case HTTP -> {
                    actions.httpGet(host);
                    http.incrementAndGet();
                }
                case HTTPS -> {
                    actions.httpsGet(host);
                    https.incrementAndGet();
                }
            }
            consecutiveFailures = 0;
        } catch (IOException | RuntimeException e) {
            // Unreachable hosts and blocked ports are expected on some networks: count them, keep going.
            // An exchange cut off by stopAndReport() (it interrupts the thread) is not a failure.
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            failed.incrementAndGet();
            consecutiveFailures++;
        }
    }

    private void trafficLoop() {
        while (running) {
            tick();
            try {
                sleeper.sleep(opts.interval());
            } catch (InterruptedException e) {
                return;   // stopAndReport() interrupts the wait
            }
        }
    }

    private void probeLoop() {
        try {
            sleeper.sleep(PROBE_DELAY);
            Instant start = clock.instant();
            List<Integer> ports = ProbeTarget.PORTS;
            for (int i = 0; i < ports.size() && running; i++) {
                Duration wait = Duration.between(clock.instant(), start.plus(PROBE_GAP.multipliedBy(i)));
                if (!wait.isNegative() && !wait.isZero()) {
                    sleeper.sleep(wait);
                }
                if (!running) {
                    return;
                }
                probeOne(ports.get(i));
            }
        } catch (InterruptedException e) {
            // stopAndReport() interrupts the wait: the probe ends early with what it has.
            Thread.currentThread().interrupt();
        }
    }

    private void probeOne(int port) {
        boolean open;
        try {
            open = actions.tcpConnect(opts.probe().host(), port);
        } catch (IOException | RuntimeException e) {
            open = false;   // no answer is a normal probe result, not a failure
        }
        probed.incrementAndGet();
        if (open) {
            openPorts.incrementAndGet();
        }
    }

    private GeneratorReport snapshot() {
        return new GeneratorReport(dns.get(), http.get(), https.get(), failed.get(), probed.get(), openPorts.get());
    }

    private static boolean join(Thread t, Duration timeout) {
        try {
            return t.join(timeout);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return !t.isAlive();
        }
    }
}
