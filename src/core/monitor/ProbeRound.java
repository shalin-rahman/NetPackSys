package core.monitor;

import java.time.Instant;
import java.util.List;

/**
 * T26: one monitoring round. {@code gateway} is null when no gateway is known. Missing timings are
 * {@link Double#NaN}, never zero.
 */
public record ProbeRound(Instant ts, TargetSample gateway, List<TargetSample> targets, List<DnsSample> dns,
                         HttpsSample https) {

    public ProbeRound {
        targets = List.copyOf(targets);
        dns = List.copyOf(dns);
    }

    /**
     * ICMP results for one target. {@code tcpMs} is the first successful TCP connect time on the configured ports
     * (NaN when none connected or none was tried); it tells "ICMP filtered" apart from "host unreachable".
     */
    public record TargetSample(String target, String address, int sent, int lost, double minMs, double avgMs,
                               double maxMs, double jitterMs, double tcpMs) {

        public double lossPct() {
            return sent == 0 ? 0 : 100.0 * lost / sent;
        }

        public boolean icmpAllLost() {
            return sent > 0 && lost == sent;
        }

        /** No ICMP reply and no TCP connect: the target could not be reached at all. */
        public boolean unreachable() {
            return icmpAllLost() && Double.isNaN(tcpMs);
        }

        /** Every echo lost but TCP connected: ICMP is filtered on the path, not packet loss. */
        public boolean icmpFiltered() {
            return icmpAllLost() && !Double.isNaN(tcpMs);
        }
    }

    /** One DNS lookup; {@code ms} is NaN when it failed or timed out. */
    public record DnsSample(String resolver, String name, boolean ok, double ms) {
    }

    /** One HTTPS request: TCP connect, TLS handshake and time to first response byte, each in ms. */
    public record HttpsSample(String url, boolean ok, double connectMs, double tlsMs, double firstByteMs) {

        public static HttpsSample failed(String url) {
            return new HttpsSample(url, false, Double.NaN, Double.NaN, Double.NaN);
        }
    }
}
