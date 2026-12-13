package core.security;

import core.evidence.PacketEvidence;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class PortScanDetector implements SecurityDetector {

    private static final int DEFAULT_MIN_DISTINCT_PORTS = 50;
    private static final int DEFAULT_MIN_DISTINCT_HOSTS = 20;
    private static final Duration DEFAULT_WINDOW = Duration.ofMinutes(10);

    private final int minDistinctPorts;
    private final int minDistinctHosts;
    private final Duration window;

    public PortScanDetector() {
        this(DEFAULT_MIN_DISTINCT_PORTS, DEFAULT_MIN_DISTINCT_HOSTS, DEFAULT_WINDOW);
    }

    public PortScanDetector(int minDistinctPorts, int minDistinctHosts, Duration window) {
        this.minDistinctPorts = minDistinctPorts;
        this.minDistinctHosts = minDistinctHosts;
        this.window = window;
    }

    @Override
    public List<SecurityAlert> detect(List<PacketEvidence> rows) {
        // srcIp -> dstIp -> dstPort -> first frameNo seen for that port (vertical: many ports, one dst)
        Map<String, Map<String, Map<Integer, Long>>> verticalGroups = new LinkedHashMap<>();
        // srcIp -> dstPort -> dstIp -> first frameNo seen for that host (horizontal: one port, many dsts)
        Map<String, Map<Integer, Map<String, Long>>> horizontalGroups = new LinkedHashMap<>();

        for (PacketEvidence row : rows) {
            if (row.srcIp() == null || row.dstIp() == null || row.dstPort() == null) {
                continue;
            }
            verticalGroups.computeIfAbsent(row.srcIp(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(row.dstIp(), k -> new LinkedHashMap<>())
                    .putIfAbsent(row.dstPort(), row.frameNo());
            horizontalGroups.computeIfAbsent(row.srcIp(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(row.dstPort(), k -> new LinkedHashMap<>())
                    .putIfAbsent(row.dstIp(), row.frameNo());
        }

        List<SecurityAlert> alerts = new ArrayList<>();
        int[] counter = {1};

        for (Map.Entry<String, Map<String, Map<Integer, Long>>> srcEntry : verticalGroups.entrySet()) {
            String srcIp = srcEntry.getKey();
            for (Map.Entry<String, Map<Integer, Long>> dstEntry : srcEntry.getValue().entrySet()) {
                String dstIp = dstEntry.getKey();
                Map<Integer, Long> portsToFrame = dstEntry.getValue();
                if (portsToFrame.size() >= minDistinctPorts) {
                    alerts.add(new SecurityAlert("PS" + counter[0]++, AlertType.PORT_SCAN, Instant.now(),
                            srcIp, dstIp,
                            portsToFrame.size() + " distinct ports from " + srcIp + " to " + dstIp
                                    + " in " + formatWindow(window),
                            "Possible port scan (vertical sweep)",
                            confidenceFor(portsToFrame.size(), minDistinctPorts),
                            new ArrayList<>(portsToFrame.values())));
                }
            }
        }

        for (Map.Entry<String, Map<Integer, Map<String, Long>>> srcEntry : horizontalGroups.entrySet()) {
            String srcIp = srcEntry.getKey();
            for (Map.Entry<Integer, Map<String, Long>> portEntry : srcEntry.getValue().entrySet()) {
                int port = portEntry.getKey();
                Map<String, Long> hostsToFrame = portEntry.getValue();
                if (hostsToFrame.size() >= minDistinctHosts) {
                    alerts.add(new SecurityAlert("PS" + counter[0]++, AlertType.PORT_SCAN, Instant.now(),
                            srcIp, null,
                            hostsToFrame.size() + " distinct hosts contacted by " + srcIp + " on port " + port
                                    + " in " + formatWindow(window),
                            "Possible port scan (horizontal sweep)",
                            confidenceFor(hostsToFrame.size(), minDistinctHosts),
                            new ArrayList<>(hostsToFrame.values())));
                }
            }
        }

        return alerts;
    }

    private static double confidenceFor(int count, int threshold) {
        return Math.min(1.0, count / (2.0 * threshold));
    }

    private static String formatWindow(Duration d) {
        long minutes = d.toMinutes();
        if (minutes > 0 && d.minusMinutes(minutes).isZero()) {
            return minutes + "m";
        }
        return d.getSeconds() + "s";
    }
}
