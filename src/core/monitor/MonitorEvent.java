package core.monitor;

import java.time.Duration;
import java.time.Instant;

/**
 * T26: an anomaly that lasted one or more rounds. {@code endedAt} is null while it is still open. {@code worst} is the
 * worst value seen (loss %, RTT or jitter ms, DNS ms, Mbps shortfall %); {@code detail} describes it.
 */
public record MonitorEvent(String id, Kind kind, Scope scope, String target, Instant startedAt, Instant endedAt,
                           double worst, String detail) {

    public enum Kind { OUTAGE, PACKET_LOSS, HIGH_JITTER, LATENCY_SPIKE, DNS_TIMEOUT, HTTPS_FAILURE, SPEED_BELOW_SLA }

    /** Where the fault is: the local network, the ISP's network, or name resolution. */
    public enum Scope { LAN, WAN, DNS }

    /** Target value for an outage of every external target at once. */
    public static final String ALL_TARGETS = "*";

    public boolean open() {
        return endedAt == null;
    }

    /** How long it lasted; an open event counts up to {@code now}. */
    public Duration duration(Instant now) {
        Instant end = endedAt == null ? now : endedAt;
        return end.isBefore(startedAt) ? Duration.ZERO : Duration.between(startedAt, end);
    }

    MonitorEvent withWorst(double newWorst, String newDetail) {
        return new MonitorEvent(id, kind, scope, target, startedAt, endedAt, newWorst, newDetail);
    }

    MonitorEvent closedAt(Instant end) {
        return new MonitorEvent(id, kind, scope, target, startedAt, end, worst, detail);
    }
}
