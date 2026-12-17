package core.monitor;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Properties;

/** Shared builders and fakes for the T26 monitor tests; nothing here touches the network. */
final class MonitorFixtures {

    private MonitorFixtures() {
    }

    /** Config from {@code key=value} pairs (file keys), with the store under {@code home}. */
    static MonitorConfig cfg(Path home, String... keyValues) {
        Properties p = new Properties();
        for (int i = 0; i < keyValues.length; i += 2) {
            p.setProperty(keyValues[i], keyValues[i + 1]);
        }
        return MonitorConfig.resolve(Map.of(), p, home);
    }

    static ProbeRound.TargetSample sample(String target, int sent, int lost, double avg, double jitter, double tcp) {
        double rtt = lost == sent ? Double.NaN : avg;
        return new ProbeRound.TargetSample(target, target, sent, lost, rtt, rtt, rtt, lost == sent ? Double.NaN : jitter, tcp);
    }

    static ProbeRound.TargetSample ok(String target, double avg) {
        return sample(target, 5, 0, avg, 1, 10);
    }

    static ProbeRound round(Instant ts, ProbeRound.TargetSample gw, List<ProbeRound.TargetSample> targets,
                            List<ProbeRound.DnsSample> dns, boolean httpsOk) {
        ProbeRound.HttpsSample https = httpsOk
                ? new ProbeRound.HttpsSample("https://h/", true, 10, 20, 30) : ProbeRound.HttpsSample.failed("https://h/");
        return new ProbeRound(ts, gw, targets, dns, https);
    }

    static ProbeRound healthyRound(Instant ts) {
        return round(ts, ok("192.168.1.1", 2), List.of(ok("1.1.1.1", 20), ok("8.8.8.8", 25)),
                List.of(new ProbeRound.DnsSample("1.1.1.1", "example.com", true, 15)), true);
    }

    /** A clock that only moves when told to. */
    static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant start) {
            this.now = start;
        }

        void advanceSeconds(long seconds) {
            now = now.plusSeconds(seconds);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    /**
     * Scriptable {@link ProbeActions}. Only IP literals are used, so resolving them never does a lookup. An address
     * in {@code down} never answers ICMP or TCP; {@code rtt} sets its echo time (default 10 ms).
     */
    static final class FakeActions implements ProbeActions {
        final Map<String, Double> rtt = new HashMap<>();
        final List<String> down = new ArrayList<>();
        final List<String> icmpCalls = new ArrayList<>();
        boolean dnsOk = true;
        boolean httpsOk = true;
        RuntimeException failIcmp;

        @Override
        public Optional<InetAddress> resolve(String host) {
            try {
                return Optional.of(InetAddress.getByName(host));
            } catch (UnknownHostException e) {
                return Optional.empty();
            }
        }

        @Override
        public synchronized OptionalDouble icmpRtt(InetAddress address, int timeoutMs) {
            if (failIcmp != null) {
                throw failIcmp;
            }
            String ip = address.getHostAddress();
            icmpCalls.add(ip);
            return down.contains(ip) ? OptionalDouble.empty() : OptionalDouble.of(rtt.getOrDefault(ip, 10.0));
        }

        @Override
        public OptionalDouble tcpConnectRtt(InetAddress address, int port, int timeoutMs) {
            return down.contains(address.getHostAddress()) ? OptionalDouble.empty() : OptionalDouble.of(12);
        }

        @Override
        public OptionalDouble dnsLookup(String resolver, String name, int timeoutMs) {
            return dnsOk && !down.contains(resolver) ? OptionalDouble.of(20) : OptionalDouble.empty();
        }

        @Override
        public ProbeRound.HttpsSample httpsTiming(String url, int timeoutMs) {
            return httpsOk ? new ProbeRound.HttpsSample(url, true, 10, 30, 40) : ProbeRound.HttpsSample.failed(url);
        }
    }
}
