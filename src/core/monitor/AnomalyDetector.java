package core.monitor;

import core.monitor.MonitorEvent.Kind;
import core.monitor.MonitorEvent.Scope;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * T26: turns one {@link ProbeRound} into findings, and decides whose fault each one is.
 * <ul>
 *   <li>Gateway lost, lossy, slow (above {@code lan_rtt_ms}) or jittery ⇒ every finding of the round is {@code LAN}.
 *       A gateway that ignores ICMP while external targets answer is treated as ICMP-filtered, not as a fault.</li>
 *   <li>Otherwise external findings are {@code WAN} (the ISP), and resolver-only failures are {@code DNS}.</li>
 *   <li>All external targets unreachable (ICMP and TCP) ⇒ one {@code OUTAGE} on {@link MonitorEvent#ALL_TARGETS}.</li>
 *   <li>A target whose echoes are all lost but which accepts TCP is ICMP-filtered: no loss finding.</li>
 * </ul>
 * Deterministic thresholds only; no LLM.
 */
public final class AnomalyDetector {

    /** One anomaly in one round; {@code value} grows with severity. */
    public record Finding(Kind kind, Scope scope, String target, double value, String detail) {
    }

    private final MonitorConfig cfg;

    public AnomalyDetector(MonitorConfig cfg) {
        this.cfg = cfg;
    }

    /** @param baseline each external target's normal average RTT (ms); a missing target is not checked for spikes */
    public List<Finding> detect(ProbeRound round, Map<String, Double> baseline) {
        List<Finding> findings = new ArrayList<>();
        List<ProbeRound.TargetSample> ext = round.targets();
        boolean anyExternalEcho = ext.stream().anyMatch(t -> !t.icmpAllLost());

        boolean lanFault = gatewayFindings(round.gateway(), anyExternalEcho, findings);
        Scope externalScope = lanFault ? Scope.LAN : Scope.WAN;

        boolean outage = !ext.isEmpty() && ext.stream().allMatch(ProbeRound.TargetSample::unreachable);
        if (outage) {
            findings.add(new Finding(Kind.OUTAGE, externalScope, MonitorEvent.ALL_TARGETS, 100,
                    "All " + ext.size() + " external targets unreachable (no ICMP reply, no TCP connect)"));
            return findings;   // DNS and HTTPS failures are a consequence of the outage
        }
        for (ProbeRound.TargetSample t : ext) {
            targetFindings(t, externalScope, baseline.get(t.target()), findings);
        }
        dnsFindings(round.dns(), lanFault ? Scope.LAN : Scope.DNS, findings);
        ProbeRound.HttpsSample https = round.https();
        if (https != null && !https.ok()) {
            findings.add(new Finding(Kind.HTTPS_FAILURE, externalScope, https.url(), 100,
                    "HTTPS request (TCP connect + TLS handshake) failed"));
        }
        return findings;
    }

    /** Adds the gateway's findings; true when the gateway (the LAN) is at fault this round. */
    private boolean gatewayFindings(ProbeRound.TargetSample gw, boolean anyExternalEcho, List<Finding> out) {
        if (gw == null) {
            return false;
        }
        if (gw.icmpAllLost()) {
            if (anyExternalEcho) {
                return false;   // the router ignores echo requests, yet traffic passes through it
            }
            out.add(new Finding(Kind.OUTAGE, Scope.LAN, gw.target(), 100, "Local gateway did not answer"));
            return true;
        }
        boolean fault = false;
        if (gw.lossPct() > cfg.lossPct()) {
            out.add(new Finding(Kind.PACKET_LOSS, Scope.LAN, gw.target(), gw.lossPct(),
                    "Gateway packet loss " + pct(gw.lossPct())));
            fault = true;
        }
        if (gw.avgMs() > cfg.lanRttMs()) {
            out.add(new Finding(Kind.LATENCY_SPIKE, Scope.LAN, gw.target(), gw.avgMs(),
                    "Gateway RTT " + ms(gw.avgMs()) + " (limit " + ms(cfg.lanRttMs()) + ")"));
            fault = true;
        }
        if (gw.jitterMs() > cfg.jitterMs()) {
            out.add(new Finding(Kind.HIGH_JITTER, Scope.LAN, gw.target(), gw.jitterMs(),
                    "Gateway jitter " + ms(gw.jitterMs())));
            fault = true;
        }
        return fault;
    }

    private void targetFindings(ProbeRound.TargetSample t, Scope scope, Double base, List<Finding> out) {
        if (t.unreachable()) {
            out.add(new Finding(Kind.PACKET_LOSS, scope, t.target(), 100, "No ICMP reply and no TCP connect"));
            return;
        }
        if (t.icmpFiltered()) {
            return;
        }
        if (t.lossPct() > cfg.lossPct()) {
            out.add(new Finding(Kind.PACKET_LOSS, scope, t.target(), t.lossPct(), "Packet loss " + pct(t.lossPct())));
        }
        if (t.jitterMs() > cfg.jitterMs()) {
            out.add(new Finding(Kind.HIGH_JITTER, scope, t.target(), t.jitterMs(), "Jitter " + ms(t.jitterMs())));
        }
        if (base != null && t.avgMs() > Math.max(cfg.latencySpikeMinMs(), cfg.latencySpikeFactor() * base)) {
            out.add(new Finding(Kind.LATENCY_SPIKE, scope, t.target(), t.avgMs(),
                    "Average RTT " + ms(t.avgMs()) + " vs normal " + ms(base)));
        }
    }

    /** A resolver fails when every lookup through it failed or exceeded {@code dns_timeout_ms}. */
    private void dnsFindings(List<ProbeRound.DnsSample> dns, Scope scope, List<Finding> out) {
        Map<String, boolean[]> byResolver = new LinkedHashMap<>();   // resolver -> {anyOk}
        for (ProbeRound.DnsSample d : dns) {
            boolean[] ok = byResolver.computeIfAbsent(d.resolver(), k -> new boolean[1]);
            ok[0] |= d.ok();
        }
        boolean anyResolverOk = byResolver.values().stream().anyMatch(ok -> ok[0]);
        for (Map.Entry<String, boolean[]> e : byResolver.entrySet()) {
            if (e.getValue()[0]) {
                continue;
            }
            String detail = MonitorConfig.SYSTEM_RESOLVER.equalsIgnoreCase(e.getKey()) && anyResolverOk
                    ? "System (ISP-assigned) resolver failed while public resolvers answered"
                    : "Every lookup timed out or failed (limit " + ms(cfg.dnsTimeoutMs()) + ")";
            out.add(new Finding(Kind.DNS_TIMEOUT, scope, e.getKey(), cfg.dnsTimeoutMs(), detail));
        }
    }

    /**
     * A speed test below {@code subscribed × speed_min_fraction}, as findings (none without a subscribed speed).
     * {@code value} is the shortfall in percent of the subscribed speed.
     */
    public List<Finding> speedFindings(SpeedTester.SpeedResult r) {
        List<Finding> out = new ArrayList<>();
        check(out, "download", r.downMbps(), cfg.subscribedDownMbps());
        check(out, "upload", r.upMbps(), cfg.subscribedUpMbps());
        return out;
    }

    private void check(List<Finding> out, String direction, double measured, double subscribed) {
        if (subscribed <= 0 || Double.isNaN(measured) || measured >= subscribed * cfg.speedMinFraction()) {
            return;
        }
        double shortfall = 100.0 * (1 - measured / subscribed);
        out.add(new Finding(Kind.SPEED_BELOW_SLA, Scope.WAN, direction, shortfall,
                String.format(Locale.ROOT, "%s %.1f Mbps vs subscribed %.1f Mbps (%.0f%% below)",
                        direction, measured, subscribed, shortfall)));
    }

    static String ms(double v) {
        return String.format(Locale.ROOT, "%.1f ms", v);
    }

    static String pct(double v) {
        return String.format(Locale.ROOT, "%.1f%%", v);
    }
}
