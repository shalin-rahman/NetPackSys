package core.monitor;

import java.net.InetAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * T26: runs one monitoring round, one probe after another, so a round adds at most a handful of packets per
 * second: {@code pings_per_round} echoes to the gateway and each external target, one TCP connect per target, the
 * DNS lookups and one HTTPS request.
 */
final class RoundProber {

    /** Waits between echoes; a seam so tests run instantly. */
    interface Sleeper {
        void sleep(Duration duration) throws InterruptedException;
    }

    static final Duration ECHO_GAP = Duration.ofMillis(200);

    private final MonitorConfig cfg;
    private final ProbeActions actions;
    private final Sleeper sleeper;

    RoundProber(MonitorConfig cfg, ProbeActions actions, Sleeper sleeper) {
        this.cfg = cfg;
        this.actions = actions;
        this.sleeper = sleeper;
    }

    /** One round; {@code gateway} null skips the gateway probe. */
    ProbeRound probe(Instant ts, String gateway) throws InterruptedException {
        ProbeRound.TargetSample gatewaySample = gateway == null ? null : sample(gateway, false);
        List<ProbeRound.TargetSample> targets = new ArrayList<>();
        for (String target : cfg.externalTargets()) {
            targets.add(sample(target, true));
        }
        List<ProbeRound.DnsSample> dns = new ArrayList<>();
        for (String resolver : cfg.dnsResolvers()) {
            for (String name : cfg.dnsNames()) {
                OptionalDouble ms = actions.dnsLookup(resolver, name, cfg.dnsTimeoutMs());
                boolean ok = ms.isPresent() && ms.getAsDouble() <= cfg.dnsTimeoutMs();
                dns.add(new ProbeRound.DnsSample(resolver, name, ok, ok ? ms.getAsDouble() : Double.NaN));
            }
        }
        ProbeRound.HttpsSample https = actions.httpsTiming(cfg.httpsUrl(), Math.max(cfg.timeoutMs(), 3000));
        return new ProbeRound(ts, gatewaySample, targets, dns, https);
    }

    private ProbeRound.TargetSample sample(String target, boolean tryTcp) throws InterruptedException {
        int sent = cfg.pingsPerRound();
        Optional<InetAddress> address = actions.resolve(target);
        if (address.isEmpty()) {
            return new ProbeRound.TargetSample(target, "", sent, sent, Double.NaN, Double.NaN, Double.NaN,
                    Double.NaN, Double.NaN);
        }
        List<Double> rtts = new ArrayList<>();
        for (int i = 0; i < sent; i++) {
            if (i > 0) {
                sleeper.sleep(ECHO_GAP);
            }
            actions.icmpRtt(address.get(), cfg.timeoutMs()).ifPresent(rtts::add);
        }
        double tcp = Double.NaN;
        if (tryTcp) {
            for (int port : cfg.tcpPorts()) {
                OptionalDouble ms = actions.tcpConnectRtt(address.get(), port, cfg.timeoutMs());
                if (ms.isPresent()) {
                    tcp = ms.getAsDouble();
                    break;
                }
            }
        }
        return stats(target, address.get().getHostAddress(), sent, rtts, tcp);
    }

    /** Min/avg/max of the replies and jitter as the mean absolute difference between consecutive replies. */
    static ProbeRound.TargetSample stats(String target, String address, int sent, List<Double> rtts, double tcp) {
        if (rtts.isEmpty()) {
            return new ProbeRound.TargetSample(target, address, sent, sent, Double.NaN, Double.NaN, Double.NaN,
                    Double.NaN, tcp);
        }
        double min = Double.MAX_VALUE;
        double max = 0;
        double sum = 0;
        double diffSum = 0;
        for (int i = 0; i < rtts.size(); i++) {
            double r = rtts.get(i);
            min = Math.min(min, r);
            max = Math.max(max, r);
            sum += r;
            if (i > 0) {
                diffSum += Math.abs(r - rtts.get(i - 1));
            }
        }
        double jitter = rtts.size() > 1 ? diffSum / (rtts.size() - 1) : 0;
        return new ProbeRound.TargetSample(target, address, sent, sent - rtts.size(), min, sum / rtts.size(), max,
                jitter, tcp);
    }
}
