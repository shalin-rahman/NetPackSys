package core.monitor;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalDouble;

/**
 * T26: an MTR-style path snapshot. One traceroute finds the hops, then each responding hop gets
 * {@link #PINGS_PER_HOP} ICMP echoes, giving per-hop loss and average RTT. Taken when a WAN event opens, so the
 * report can show where inside the ISP's network packets were dropped.
 */
public final class PathSnapshotter {

    /** One hop's echo statistics; {@code ip} null and {@code sent} 0 when the hop never answered the traceroute. */
    public record HopStat(int hop, String ip, int sent, int lost, double avgMs) {

        public double lossPct() {
            return sent == 0 ? 0 : 100.0 * lost / sent;
        }
    }

    static final int PINGS_PER_HOP = 10;
    static final int HOP_TIMEOUT_MS = 800;
    static final Duration TRACE_TIMEOUT = Duration.ofSeconds(90);

    private final CommandRunner runner;
    private final ProbeActions actions;
    private final int maxHops;

    public PathSnapshotter(CommandRunner runner, ProbeActions actions, int maxHops) {
        this.runner = runner;
        this.actions = actions;
        this.maxHops = maxHops;
    }

    /** The hops towards {@code target}; empty when traceroute is unavailable or printed nothing usable. */
    public List<HopStat> snapshot(String target) {
        List<TracerouteParser.Hop> hops =
                TracerouteParser.parse(runner.run(TracerouteParser.command(target, maxHops), TRACE_TIMEOUT));
        List<HopStat> stats = new ArrayList<>();
        for (TracerouteParser.Hop hop : hops) {
            if (Thread.currentThread().isInterrupted()) {
                break;
            }
            stats.add(hop.ip() == null ? new HopStat(hop.number(), null, 0, 0, Double.NaN) : ping(hop));
        }
        return stats;
    }

    private HopStat ping(TracerouteParser.Hop hop) {
        Optional<InetAddress> address = actions.resolve(hop.ip());
        if (address.isEmpty()) {
            return new HopStat(hop.number(), hop.ip(), 0, 0, Double.NaN);
        }
        int lost = 0;
        double sum = 0;
        for (int i = 0; i < PINGS_PER_HOP; i++) {
            OptionalDouble rtt = actions.icmpRtt(address.get(), HOP_TIMEOUT_MS);
            if (rtt.isPresent()) {
                sum += rtt.getAsDouble();
            } else {
                lost++;
            }
        }
        int replies = PINGS_PER_HOP - lost;
        return new HopStat(hop.number(), hop.ip(), PINGS_PER_HOP, lost, replies == 0 ? Double.NaN : sum / replies);
    }
}
