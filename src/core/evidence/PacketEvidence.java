package core.evidence;

import java.time.Instant;
import java.util.Map;

public record PacketEvidence(String captureId, long frameNo, Instant ts,
        String srcIp, String dstIp, Integer srcPort, Integer dstPort,
        String transport, String appProto,
        int length, Double totalDelayMs, String info, Map<String, String> appFields) {
}
