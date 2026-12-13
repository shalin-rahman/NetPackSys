package core.security;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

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

    private static PacketEvidence row(int port, long frameNo, String srcIp, String dstIp) {
        return new PacketEvidence("cap", frameNo, Instant.ofEpochMilli(frameNo), srcIp, dstIp,
                40000 + port, port, "TCP", null, 60, 0.1, "SYN", Map.of());
    }
}
