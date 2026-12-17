package core.monitor;

import core.monitor.AnomalyDetector.Finding;
import core.monitor.MonitorEvent.Kind;
import core.monitor.MonitorEvent.Scope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import static core.monitor.MonitorFixtures.ok;
import static core.monitor.MonitorFixtures.round;
import static core.monitor.MonitorFixtures.sample;
import static org.junit.jupiter.api.Assertions.*;

class AnomalyDetectorTest {

    private static final Instant T = Instant.parse("2026-12-17T10:00:00Z");
    private static final double NAN = Double.NaN;
    private static final List<ProbeRound.DnsSample> DNS_OK =
            List.of(new ProbeRound.DnsSample("1.1.1.1", "example.com", true, 15));

    @TempDir
    Path home;

    private AnomalyDetector detector() {
        return new AnomalyDetector(MonitorFixtures.cfg(home));
    }

    private List<Finding> detect(ProbeRound.TargetSample gw, List<ProbeRound.TargetSample> targets) {
        return detector().detect(round(T, gw, targets, DNS_OK, true), Map.of());
    }

    @Test
    void healthyRound_hasNoFindings() {
        assertTrue(detector().detect(MonitorFixtures.healthyRound(T), Map.of()).isEmpty());
    }

    @Test
    void externalLoss_withHealthyGateway_isWan() {
        List<Finding> f = detect(ok("192.168.1.1", 2), List.of(sample("1.1.1.1", 5, 2, 20, 1, 10), ok("8.8.8.8", 20)));

        assertEquals(1, f.size());
        assertEquals(new Finding(Kind.PACKET_LOSS, Scope.WAN, "1.1.1.1", 40.0, "Packet loss 40.0%"), f.get(0));
    }

    @Test
    void lossyGateway_makesEveryFindingLan() {
        List<Finding> f = detect(sample("192.168.1.1", 5, 1, 2, 1, NAN),
                List.of(sample("1.1.1.1", 5, 2, 20, 1, 10)));

        assertTrue(f.stream().allMatch(x -> x.scope() == Scope.LAN));
        assertTrue(f.stream().anyMatch(x -> x.kind() == Kind.PACKET_LOSS && x.target().equals("192.168.1.1")));
        assertTrue(f.stream().anyMatch(x -> x.kind() == Kind.PACKET_LOSS && x.target().equals("1.1.1.1")));
    }

    @Test
    void slowOrJitteryGateway_isLan() {
        List<Finding> slow = detect(ok("192.168.1.1", 45), List.of(ok("1.1.1.1", 60)));
        assertEquals(List.of(Kind.LATENCY_SPIKE), slow.stream().map(Finding::kind).toList());
        assertEquals(Scope.LAN, slow.get(0).scope());

        List<Finding> jitter = detect(sample("192.168.1.1", 5, 0, 5, 40, NAN), List.of(ok("1.1.1.1", 20)));
        assertEquals(Kind.HIGH_JITTER, jitter.get(0).kind());
        assertEquals(Scope.LAN, jitter.get(0).scope());
    }

    @Test
    void gatewayIgnoringIcmp_whileTargetsAnswer_isNotAFault() {
        assertTrue(detect(sample("192.168.1.1", 5, 5, 0, 0, NAN), List.of(ok("1.1.1.1", 20))).isEmpty());
    }

    @Test
    void gatewayAndTargetsLost_isLanOutage() {
        List<Finding> f = detect(sample("192.168.1.1", 5, 5, 0, 0, NAN), List.of(sample("1.1.1.1", 5, 5, 0, 0, NAN)));

        assertTrue(f.stream().allMatch(x -> x.scope() == Scope.LAN && x.kind() == Kind.OUTAGE));
        assertEquals(2, f.size());
    }

    @Test
    void allTargetsUnreachable_withHealthyGateway_isOneWanOutage_andSuppressesDnsHttps() {
        ProbeRound r = round(T, ok("192.168.1.1", 2),
                List.of(sample("1.1.1.1", 5, 5, 0, 0, NAN), sample("8.8.8.8", 5, 5, 0, 0, NAN)),
                List.of(new ProbeRound.DnsSample("1.1.1.1", "example.com", false, NAN)), false);

        List<Finding> f = detector().detect(r, Map.of());

        assertEquals(1, f.size());
        assertEquals(Kind.OUTAGE, f.get(0).kind());
        assertEquals(Scope.WAN, f.get(0).scope());
        assertEquals(MonitorEvent.ALL_TARGETS, f.get(0).target());
    }

    @Test
    void icmpFilteredTarget_thatAcceptsTcp_isNotLoss() {
        assertTrue(detect(ok("192.168.1.1", 2), List.of(sample("1.1.1.1", 5, 5, 0, 0, 14), ok("8.8.8.8", 20))).isEmpty());
    }

    @Test
    void oneUnreachableTarget_isFullLoss() {
        List<Finding> f = detect(ok("192.168.1.1", 2), List.of(sample("1.1.1.1", 5, 5, 0, 0, NAN), ok("8.8.8.8", 20)));
        assertEquals(100.0, f.get(0).value());
        assertEquals(Kind.PACKET_LOSS, f.get(0).kind());
    }

    @Test
    void latencySpike_needsBothFactorAndMinimum() {
        AnomalyDetector d = detector();
        ProbeRound spike = round(T, ok("192.168.1.1", 2), List.of(ok("1.1.1.1", 150)), DNS_OK, true);
        ProbeRound small = round(T, ok("192.168.1.1", 2), List.of(ok("1.1.1.1", 90)), DNS_OK, true);

        assertEquals(Kind.LATENCY_SPIKE, d.detect(spike, Map.of("1.1.1.1", 20.0)).get(0).kind());
        assertTrue(d.detect(small, Map.of("1.1.1.1", 20.0)).isEmpty(), "90 ms is below latency_spike_min_ms");
        assertTrue(d.detect(spike, Map.of("1.1.1.1", 60.0)).isEmpty(), "150 ms is below 3 × 60 ms");
        assertTrue(d.detect(spike, Map.of()).isEmpty(), "no baseline yet");
    }

    @Test
    void highJitter_onExternalTarget() {
        List<Finding> f = detect(ok("192.168.1.1", 2), List.of(sample("1.1.1.1", 5, 0, 30, 45, 10)));
        assertEquals(Kind.HIGH_JITTER, f.get(0).kind());
        assertEquals(Scope.WAN, f.get(0).scope());
    }

    @Test
    void systemResolverFailing_whilePublicAnswers_isDnsScope() {
        ProbeRound r = round(T, ok("192.168.1.1", 2), List.of(ok("1.1.1.1", 20)), List.of(
                new ProbeRound.DnsSample("1.1.1.1", "example.com", true, 15),
                new ProbeRound.DnsSample("system", "example.com", false, NAN)), true);

        List<Finding> f = detector().detect(r, Map.of());

        assertEquals(1, f.size());
        assertEquals(Kind.DNS_TIMEOUT, f.get(0).kind());
        assertEquals(Scope.DNS, f.get(0).scope());
        assertEquals("system", f.get(0).target());
        assertTrue(f.get(0).detail().contains("ISP-assigned"));
    }

    @Test
    void httpsFailure_isWan() {
        ProbeRound r = round(T, ok("192.168.1.1", 2), List.of(ok("1.1.1.1", 20)), DNS_OK, false);
        assertEquals(Kind.HTTPS_FAILURE, detector().detect(r, Map.of()).get(0).kind());
    }

    @Test
    void noGateway_externalFindingsAreWan() {
        List<Finding> f = detect(null, List.of(sample("1.1.1.1", 5, 3, 20, 1, 10)));
        assertEquals(Scope.WAN, f.get(0).scope());
    }

    @Test
    void speedBelowSubscribed_isAFinding_onlyWithASla() {
        SpeedTester.SpeedResult r = new SpeedTester.SpeedResult(T, 50, 19, 10, 30, 1, 1);

        List<Finding> f = new AnomalyDetector(MonitorFixtures.cfg(home, "subscribed_down_mbps", "100",
                "subscribed_up_mbps", "20")).speedFindings(r);

        assertEquals(1, f.size(), "upload 19 of 20 is above 80%");
        assertEquals(Kind.SPEED_BELOW_SLA, f.get(0).kind());
        assertEquals(50.0, f.get(0).value(), 1e-9);
        assertTrue(detector().speedFindings(r).isEmpty());
    }
}
