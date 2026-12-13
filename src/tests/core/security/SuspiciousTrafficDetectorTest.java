package core.security;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

public class SuspiciousTrafficDetectorTest {

    @Test
    public void watchlistPortGroupsMatchingRowsIntoOneAlert() {
        List<PacketEvidence> rows = List.of(
                row(1, "10.0.0.5", "10.0.0.9", 4444),
                row(2, "10.0.0.5", "10.0.0.9", 4444),
                row(3, "10.0.0.5", "10.0.0.9", 4444));

        List<SecurityAlert> alerts = new SuspiciousTrafficDetector().detect(rows);

        assertEquals(1, alerts.size());
        assertEquals(List.of(1L, 2L, 3L), alerts.get(0).evidenceFrameNos());
    }

    @Test
    public void nonWatchlistPortProducesNoAlert() {
        List<PacketEvidence> rows = List.of(
                row(1, "10.0.0.5", "10.0.0.9", 443),
                row(2, "10.0.0.5", "10.0.0.9", 443));

        List<SecurityAlert> alerts = new SuspiciousTrafficDetector().detect(rows);

        assertTrue(alerts.isEmpty());
    }

    @Test
    public void baselineAloneProducesNoSuspiciousTrafficAlerts() {
        ScenarioDatasets.Scenario scenario = ScenarioDatasets.baseline(42L);
        List<SecurityAlert> alerts = new SuspiciousTrafficDetector().detect(scenario.rows());
        assertTrue(alerts.isEmpty());
    }

    private static PacketEvidence row(long frameNo, String srcIp, String dstIp, int dstPort) {
        return new PacketEvidence("cap", frameNo, Instant.ofEpochMilli(frameNo), srcIp, dstIp,
                40000, dstPort, "TCP", null, 60, 0.1, "SYN", Map.of());
    }
}
