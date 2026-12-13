package core.security;

import core.evidence.PacketEvidence;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class SuspiciousTrafficDetector implements SecurityDetector {

    public static final Set<Integer> DEFAULT_WATCHLIST = Set.of(23, 445, 3389, 4444, 6667);

    private final Set<Integer> watchlistPorts;

    public SuspiciousTrafficDetector() {
        this(DEFAULT_WATCHLIST);
    }

    public SuspiciousTrafficDetector(Set<Integer> watchlistPorts) {
        this.watchlistPorts = watchlistPorts;
    }

    private record Key(String srcIp, String dstIp, int dstPort) {
    }

    @Override
    public List<SecurityAlert> detect(List<PacketEvidence> rows) {
        Map<Key, List<Long>> groups = new LinkedHashMap<>();
        for (PacketEvidence row : rows) {
            if (row.srcIp() == null || row.dstIp() == null || row.dstPort() == null) {
                continue;
            }
            if (!watchlistPorts.contains(row.dstPort())) {
                continue;
            }
            groups.computeIfAbsent(new Key(row.srcIp(), row.dstIp(), row.dstPort()), k -> new ArrayList<>())
                    .add(row.frameNo());
        }

        List<SecurityAlert> alerts = new ArrayList<>();
        int counter = 1;
        for (Map.Entry<Key, List<Long>> entry : groups.entrySet()) {
            Key key = entry.getKey();
            List<Long> frames = entry.getValue();
            alerts.add(new SecurityAlert("ST" + counter++, AlertType.SUSPICIOUS_TRAFFIC, Instant.now(),
                    key.srcIp(), key.dstIp(),
                    frames.size() + " packets from " + key.srcIp() + " to " + key.dstIp()
                            + " on port " + key.dstPort(),
                    "Suspicious traffic: port commonly associated with malware/remote access",
                    1.0,
                    frames));
        }
        return alerts;
    }
}
