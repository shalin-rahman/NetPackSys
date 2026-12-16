package core.security;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.IntStream;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class PortScanDetectorTest {

    @Test
    public void portScan22ProducesVerticalAndHorizontalAlertsFromScanner() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.portScan22(42L);
        @SuppressWarnings("unchecked")
        Set<String> hostsContactingPort22 = (Set<String>) scenario.truth().get("hostsContactingPort22");
        assertEquals(1, hostsContactingPort22.size());
        String scannerIp = hostsContactingPort22.iterator().next();

        List<SecurityAlert> alerts = new PortScanDetector().detect(scenario.rows());

        List<SecurityAlert> vertical = alerts.stream().filter(a -> a.targetIp() != null).toList();
        List<SecurityAlert> horizontal = alerts.stream().filter(a -> a.targetIp() == null).toList();

        assertFalse(vertical.isEmpty());
        assertFalse(horizontal.isEmpty());
        vertical.forEach(a -> assertEquals(scannerIp, a.sourceIp()));
        horizontal.forEach(a -> assertEquals(scannerIp, a.sourceIp()));
    }

    @Test
    public void baselineAloneProducesNoPortScanAlerts() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.baseline(42L);
        List<SecurityAlert> alerts = new PortScanDetector().detect(scenario.rows());
        assertTrue(alerts.isEmpty());
    }

    @Test
    public void fiveDistinctPortsBelowDefaultThresholdProducesNoAlert() {
        List<PacketEvidence> rows = new ArrayList<>();
        for (int port = 1; port <= 5; port++) {
            rows.add(row(port, port, "10.0.0.5", "10.0.0.9"));
        }
        List<SecurityAlert> alerts = new PortScanDetector().detect(rows);
        assertTrue(alerts.isEmpty());
    }

    @Test
    public void verticalAlertEvidenceFrameCountEqualsDistinctPortCount() {
        List<PacketEvidence> rows = new ArrayList<>();
        for (int port = 1; port <= 60; port++) {
            rows.add(row(port, port, "10.0.0.5", "10.0.0.9"));
            rows.add(row(port, 1000 + port, "10.0.0.5", "10.0.0.9")); // duplicate port, different frame
        }
        List<SecurityAlert> alerts = new PortScanDetector().detect(rows);
        assertEquals(1, alerts.size());
        assertEquals(60, alerts.get(0).evidenceFrameNos().size());
    }

    @Test
    public void observedFactHasNoInterpretiveWordAndExplanationHasOne() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.portScan22(42L);
        List<SecurityAlert> alerts = new PortScanDetector().detect(scenario.rows());
        assertFalse(alerts.isEmpty());
        for (SecurityAlert alert : alerts) {
            String fact = alert.observedFact().toLowerCase();
            assertFalse(fact.contains("scan"));
            assertFalse(fact.contains("attack"));
            assertFalse(fact.contains("malicious"));
            assertFalse(fact.contains("suspicious"));

            String explanation = alert.explanation().toLowerCase();
            assertTrue(explanation.contains("scan") || explanation.contains("attack")
                    || explanation.contains("malicious") || explanation.contains("suspicious"));
        }
    }

    @Test
    public void portsInsideWindowAlertWithFullCount() {
        List<SecurityAlert> alerts = tenMinuteDetector().detect(ports(1, 60, T0, Duration.ofSeconds(2)));
        assertEquals(1, alerts.size());
        assertEquals("60 distinct ports from 10.0.0.5 to 10.0.0.9 in 10m", alerts.get(0).observedFact());
    }

    @Test
    public void portsSpreadBeyondWindowProduceNoAlert() {
        assertTrue(tenMinuteDetector().detect(ports(1, 60, T0, Duration.ofMinutes(3))).isEmpty());
    }

    @Test
    public void widerWindowCatchesTheSlowSweep() {
        List<SecurityAlert> alerts = new PortScanDetector(50, 20, Duration.ofHours(4))
                .detect(ports(1, 60, T0, Duration.ofMinutes(3)));
        assertEquals(1, alerts.size());
    }

    @Test
    public void alertCountsAndCitesOnlyTheBusiestWindow() {
        // The slow ports come first in the input, to prove rows are ordered by time and not by position.
        List<PacketEvidence> rows = new ArrayList<>(
                ports(56, 30, T0.plus(Duration.ofMinutes(20)), Duration.ofMinutes(2)));
        rows.addAll(ports(1, 55, T0, Duration.ofSeconds(5)));

        List<SecurityAlert> alerts = tenMinuteDetector().detect(rows);

        assertEquals(1, alerts.size());
        assertTrue(alerts.get(0).observedFact().startsWith("55 distinct ports"));
        assertEquals(LongStream.rangeClosed(1, 55).boxed().toList(), alerts.get(0).evidenceFrameNos());
    }

    @Test
    public void horizontalSweepAlertsOnlyWithinWindow() {
        List<SecurityAlert> fast = tenMinuteDetector().detect(hosts(25, Duration.ofSeconds(2)));
        assertEquals(1, fast.size());
        assertEquals(25, fast.get(0).evidenceFrameNos().size());
        assertTrue(tenMinuteDetector().detect(hosts(25, Duration.ofMinutes(7))).isEmpty());
    }

    @Test
    public void rowsWithoutTimestampsAreCountedOverTheWholeCapture() {
        List<SecurityAlert> alerts = tenMinuteDetector().detect(ports(1, 60, Instant.EPOCH, Duration.ZERO));
        assertEquals(1, alerts.size());
        assertEquals(60, alerts.get(0).evidenceFrameNos().size());
    }

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    private static PortScanDetector tenMinuteDetector() {
        return new PortScanDetector(50, 20, Duration.ofMinutes(10));
    }

    /** One src→dst row per port, {@code step} apart; the frame number equals the port. */
    private static List<PacketEvidence> ports(int firstPort, int count, Instant start, Duration step) {
        return IntStream.range(0, count)
                .mapToObj(i -> row(firstPort + i, firstPort + i, start.plus(step.multipliedBy(i)),
                        "10.0.0.5", "10.0.0.9"))
                .toList();
    }

    /** One row per destination host on port 22, {@code step} apart. */
    private static List<PacketEvidence> hosts(int count, Duration step) {
        return IntStream.rangeClosed(1, count)
                .mapToObj(i -> row(22, i, T0.plus(step.multipliedBy(i)), "10.0.0.5", "10.0.1." + i))
                .toList();
    }

    private static PacketEvidence row(int port, long frameNo, String srcIp, String dstIp) {
        return row(port, frameNo, Instant.ofEpochMilli(frameNo), srcIp, dstIp);
    }

    private static PacketEvidence row(int port, long frameNo, Instant ts, String srcIp, String dstIp) {
        return new PacketEvidence("cap", frameNo, ts, srcIp, dstIp,
                40000 + port, port, "TCP", null, 60, 0.1, "SYN", Map.of());
    }

    @Test
    public void serverRepliesToManyEphemeralPortsAreNotAScan() {
        List<PacketEvidence> rows = IntStream.range(0, 60)
                .mapToObj(i -> new PacketEvidence("cap", i + 1, T0.plusMillis(i), "8.8.8.8", "10.0.0.5",
                        53, 49152 + i, "UDP", "DNS", 80, 0.1, "", Map.of()))
                .toList();
        assertTrue(new PortScanDetector().detect(rows).isEmpty());
    }

    @Test
    public void clientProbingManyLowPortsIsStillAVerticalScan() {
        List<PacketEvidence> rows = IntStream.rangeClosed(1, 60)
                .mapToObj(port -> new PacketEvidence("cap", port, T0.plusMillis(port), "10.0.0.9", "10.0.0.5",
                        50000 + port, port, "TCP", null, 60, 0.1, "SYN", Map.of()))
                .toList();
        List<SecurityAlert> alerts = new PortScanDetector().detect(rows);
        assertEquals(1, alerts.size());
        assertEquals("10.0.0.9", alerts.get(0).sourceIp());
        assertEquals("10.0.0.5", alerts.get(0).targetIp());
    }
}
