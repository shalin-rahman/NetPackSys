package core.security;

import java.time.Instant;
import java.util.List;

public record SecurityAlert(String alertId, AlertType type, Instant detectedAt,
        String sourceIp, String targetIp, String observedFact, String explanation,
        double confidence, List<Long> evidenceFrameNos) {
}
