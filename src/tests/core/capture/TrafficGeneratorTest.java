package core.capture;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetAddress;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import static org.junit.jupiter.api.Assertions.*;

class TrafficGeneratorTest {

    private static final List<String> HOSTS = List.of("example.com", "example.org", "example.net");

    private static GeneratorOptions options(Set<String> protocols, ProbeTarget probe) {
        return new GeneratorOptions(true, null, HOSTS, null, Duration.ofMillis(200), protocols, probe);
    }

    // ---- 1. round-robin and DNS names

    @Test
    void cyclesKindsAcrossHosts() {
        Recorder rec = new Recorder();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ALL"), null), rec, new MutableClock());
        for (int i = 0; i < 9; i++) {
            gen.tick();
        }
        assertEquals(List.of("DNS", "HTTP", "HTTPS", "DNS", "HTTP", "HTTPS", "DNS", "HTTP", "HTTPS"), rec.kinds());
        List<String> targets = rec.targets();
        for (int i = 0; i < 9; i++) {
            String host = HOSTS.get(i / 3);
            if (i % 3 == 0) {
                assertTrue(targets.get(i).matches("nps-[0-9a-f]{8}\\." + host.replace(".", "\\.")), targets.get(i));
            } else {
                assertEquals(host, targets.get(i));
            }
        }
        assertNotEquals(targets.get(0), targets.get(3), "DNS names are random per query");
        GeneratorReport report = gen.stopAndReport();
        assertEquals(new GeneratorReport(3, 3, 3, 0, 0, 0), report);
        assertEquals(9, report.sent());
    }

    @Test
    void defaultsApply() {
        GeneratorOptions o = new GeneratorOptions(true, null, null, null, Duration.ofMillis(10), null, null);
        assertEquals(List.of("example.com", "example.org", "example.net"), o.hosts());
        assertEquals("1.1.1.1", o.dnsResolver().getHostAddress());
        assertEquals(Duration.ofMillis(200), o.interval(), "minimum interval");
        assertEquals(Set.of("ALL"), o.protocols());
        assertEquals(Duration.ofMillis(500), new GeneratorOptions(true, null, null, null, null, null, null).interval());
    }

    @Test
    void liveOptionsReadResolverOverrideAsLiteralOnly() {
        assertEquals("192.168.1.1",
                GeneratorOptions.live(Set.of("ALL"), null, null, "192.168.1.1").dnsResolver().getHostAddress());
        assertEquals("1.1.1.1", GeneratorOptions.live(Set.of("ALL"), null, null, "router.local").dnsResolver().getHostAddress());
        assertEquals("1.1.1.1", GeneratorOptions.live(Set.of("ALL"), null, null, null).dnsResolver().getHostAddress());
        assertTrue(GeneratorOptions.live(Set.of("ALL"), null, null, null).enabled());
    }

    @Test
    void firstIpv4SkipsIpv6AndNulls() throws Exception {
        InetAddress v6 = InetAddress.getByName("::1");
        InetAddress v4 = ProbeTargetTest.ip(192, 168, 1, 20);
        assertEquals(v4, GeneratorOptions.firstIpv4(java.util.Arrays.asList(null, v6, v4)));
        assertNull(GeneratorOptions.firstIpv4(List.of(v6)));
        assertNull(GeneratorOptions.firstIpv4(null));
    }

    // ---- 2. kinds follow the protocol filter

    @Test
    void dnsOnly() {
        assertEquals(Set.of("DNS"), Set.copyOf(runTicks(Set.of("DNS"), 6).kinds()));
        assertEquals(Set.of("DNS"), Set.copyOf(runTicks(Set.of("UDP"), 6).kinds()));
    }

    @Test
    void tcpGivesHttpAndHttps() {
        assertEquals(List.of("HTTP", "HTTPS", "HTTP", "HTTPS"), runTicks(Set.of("TCP"), 4).kinds());
        assertEquals(List.of("HTTP", "HTTP"), runTicks(Set.of("HTTP"), 2).kinds());
        assertEquals(List.of("HTTPS", "HTTPS"), runTicks(Set.of("TLS"), 2).kinds());
    }

    @Test
    void noMatchingKindDoesNothing() {
        Recorder rec = new Recorder();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ICMP"), null), rec, new MutableClock());
        gen.tick();
        gen.start();
        assertFalse(gen.started());
        assertEquals(new GeneratorReport(0, 0, 0, 0, 0, 0), gen.stopAndReport());
        assertTrue(rec.calls.isEmpty());
    }

    private Recorder runTicks(Set<String> protocols, int ticks) {
        Recorder rec = new Recorder();
        TrafficGenerator gen = new TrafficGenerator(options(protocols, null), rec, new MutableClock());
        for (int i = 0; i < ticks; i++) {
            gen.tick();
        }
        return rec;
    }

    // ---- 3. failures and back-off

    @Test
    void failingKindIsCountedAndOthersContinue() {
        Recorder rec = new Recorder(call -> call.startsWith("HTTP "));
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ALL"), null), rec, new MutableClock());
        for (int i = 0; i < 9; i++) {
            gen.tick();
        }
        assertEquals(9, rec.calls.size());
        assertEquals(new GeneratorReport(3, 0, 3, 3, 0, 0), gen.stopAndReport());
    }

    @Test
    void fiveConsecutiveFailuresBackOffToFiveSeconds() {
        Recorder rec = new Recorder(call -> true);
        MutableClock clock = new MutableClock();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ALL"), null), rec, clock);
        for (int i = 0; i < 5; i++) {
            gen.tick();
            clock.advance(Duration.ofMillis(200));
        }
        assertEquals(5, rec.calls.size());
        for (int i = 0; i < 10; i++) {          // 2 s of ticks: all skipped
            gen.tick();
            clock.advance(Duration.ofMillis(200));
        }
        assertEquals(5, rec.calls.size());
        clock.advance(Duration.ofMillis(3000));  // 5 s since the last attempt
        gen.tick();
        assertEquals(6, rec.calls.size());
        gen.tick();
        assertEquals(6, rec.calls.size(), "still backing off");

        rec.fail = call -> false;                // recovery ends the back-off
        clock.advance(Duration.ofSeconds(5));
        gen.tick();
        gen.tick();
        assertEquals(8, rec.calls.size());
        assertEquals(6, gen.stopAndReport().failed());
    }

    // ---- 4 + 5. stopping, idempotence, disabled

    @Test
    void stopReturnsWithinOneIntervalAndIsIdempotent() {
        Recorder rec = new Recorder();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ALL"), null), rec, Clock.systemUTC());
        gen.start();
        assertTrue(gen.started());
        sleep(450);
        long start = System.nanoTime();
        GeneratorReport first = gen.stopAndReport();
        long tookMs = (System.nanoTime() - start) / 1_000_000;
        assertTrue(tookMs <= 300, "stopped in " + tookMs + " ms");
        assertTrue(first.sent() >= 1, "at least one tick ran");
        int callsAtStop = rec.calls.size();
        sleep(250);
        assertEquals(callsAtStop, rec.calls.size(), "no calls after stop");
        assertEquals(first, gen.stopAndReport());
        gen.close();
    }

    @Test
    void disabledStartsNothing() {
        Recorder rec = new Recorder();
        TrafficGenerator gen = new TrafficGenerator(GeneratorOptions.disabled(), rec, Clock.systemUTC());
        gen.start();
        assertFalse(gen.started());
        assertFalse(GeneratorOptions.disabled().enabled());
        assertEquals(new GeneratorReport(0, 0, 0, 0, 0, 0), gen.stopAndReport());
        assertTrue(rec.calls.isEmpty());
    }

    // ---- 11. port probe

    @Test
    void probeConnectsOncePerPortInOrderAtMostTwentyPerSecond() throws Exception {
        MutableClock clock = new MutableClock();
        Recorder rec = new Recorder();
        rec.open = port -> port == 22 || port == 80 || port == 445;
        rec.clock = clock;
        ProbeTarget target = ProbeTarget.parse("192.168.1.1", null).orElseThrow();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ICMP"), target), rec, clock, clock::advance);
        gen.start();
        assertTrue(gen.awaitProbe(Duration.ofSeconds(5)));

        assertEquals(ProbeTarget.PORTS, rec.probedPorts);
        assertTrue(rec.probeTimes.get(0).compareTo(Instant.EPOCH.plusSeconds(2)) >= 0, "starts ~2 s in");
        for (int i = 1; i < rec.probeTimes.size(); i++) {
            Duration gap = Duration.between(rec.probeTimes.get(i - 1), rec.probeTimes.get(i));
            assertTrue(gap.toMillis() >= 50, "≤ 20 connects/s, gap " + gap);
        }
        GeneratorReport report = gen.stopAndReport();
        assertEquals(new GeneratorReport(0, 0, 0, 0, 62, 2), report, "port 80 is not in PORTS; 22 and 445 are");
        assertEquals(0, report.sent());
    }

    @Test
    void refusedOrFailedConnectCountsAsProbedNotFailed() throws Exception {
        MutableClock clock = new MutableClock();
        Recorder rec = new Recorder(call -> call.matches("TCP 1\\d"));   // ports 10-19 throw
        ProbeTarget target = ProbeTarget.parse("10.0.0.1", null).orElseThrow();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ICMP"), target), rec, clock, clock::advance);
        gen.start();
        assertTrue(gen.awaitProbe(Duration.ofSeconds(5)));
        assertEquals(new GeneratorReport(0, 0, 0, 0, 62, 0), gen.stopAndReport());
    }

    @Test
    void stoppingMidProbeEndsIt() throws Exception {
        MutableClock clock = new MutableClock();
        Recorder rec = new Recorder();
        ProbeTarget target = ProbeTarget.parse("192.168.1.1", null).orElseThrow();
        TrafficGenerator[] holder = new TrafficGenerator[1];
        rec.onProbe = port -> {
            if (port == 10) {
                holder[0].requestStop();
            }
        };
        holder[0] = new TrafficGenerator(options(Set.of("ICMP"), target), rec, clock, clock::advance);
        holder[0].start();
        assertTrue(holder[0].awaitProbe(Duration.ofSeconds(5)));
        assertEquals(10, rec.probedPorts.size());
        assertEquals(10, holder[0].stopAndReport().probed());
    }

    @Test
    void noProbeWithoutTarget() {
        MutableClock clock = new MutableClock();
        Recorder rec = new Recorder();
        TrafficGenerator gen = new TrafficGenerator(options(Set.of("ICMP"), null), rec, clock, clock::advance);
        gen.start();
        assertFalse(gen.started());
        assertEquals(0, gen.stopAndReport().probed());
        assertTrue(rec.probedPorts.isEmpty());
    }

    // ---- helpers

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    static final class MutableClock extends Clock {
        private volatile Instant now = Instant.EPOCH;

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public Instant instant() {
            return now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }
    }

    static final class Recorder implements TrafficActions {
        final List<String> calls = Collections.synchronizedList(new ArrayList<>());
        final List<Integer> probedPorts = Collections.synchronizedList(new ArrayList<>());
        final List<Instant> probeTimes = Collections.synchronizedList(new ArrayList<>());
        volatile Predicate<String> fail;
        volatile Predicate<Integer> open = port -> false;
        volatile java.util.function.IntConsumer onProbe = port -> { };
        volatile Clock clock;

        Recorder() {
            this(call -> false);
        }

        Recorder(Predicate<String> fail) {
            this.fail = fail;
        }

        private void record(String call) throws IOException {
            calls.add(call);
            if (fail.test(call)) {
                throw new IOException("scripted failure");
            }
        }

        @Override
        public void dnsQuery(String name) throws IOException {
            record("DNS " + name);
        }

        @Override
        public void httpGet(String host) throws IOException {
            record("HTTP " + host);
        }

        @Override
        public void httpsGet(String host) throws IOException {
            record("HTTPS " + host);
        }

        @Override
        public boolean tcpConnect(InetAddress host, int port) throws IOException {
            probedPorts.add(port);
            if (clock != null) {
                probeTimes.add(clock.instant());
            }
            onProbe.accept(port);
            record("TCP " + port);
            return open.test(port);
        }

        List<String> kinds() {
            return calls.stream().map(c -> c.substring(0, c.indexOf(' '))).toList();
        }

        List<String> targets() {
            return calls.stream().map(c -> c.substring(c.indexOf(' ') + 1)).toList();
        }
    }
}
