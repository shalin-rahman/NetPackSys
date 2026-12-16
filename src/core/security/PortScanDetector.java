package core.security;

import core.evidence.PacketEvidence;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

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
        // srcIp -> dstIp -> rows (vertical: many ports, one dst)
        Map<String, Map<String, List<PacketEvidence>>> verticalGroups = new LinkedHashMap<>();
        // srcIp -> dstPort -> rows (horizontal: one port, many dsts)
        Map<String, Map<Integer, List<PacketEvidence>>> horizontalGroups = new LinkedHashMap<>();

        for (PacketEvidence row : rows) {
            if (row.srcIp() == null || row.dstIp() == null || row.dstPort() == null) {
                continue;
            }
            if (isReply(row)) {
                continue;
            }
            verticalGroups.computeIfAbsent(row.srcIp(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(row.dstIp(), k -> new ArrayList<>())
                    .add(row);
            horizontalGroups.computeIfAbsent(row.srcIp(), k -> new LinkedHashMap<>())
                    .computeIfAbsent(row.dstPort(), k -> new ArrayList<>())
                    .add(row);
        }

        List<SecurityAlert> alerts = new ArrayList<>();
        int[] counter = {1};

        for (Map.Entry<String, Map<String, List<PacketEvidence>>> srcEntry : verticalGroups.entrySet()) {
            String srcIp = srcEntry.getKey();
            for (Map.Entry<String, List<PacketEvidence>> dstEntry : srcEntry.getValue().entrySet()) {
                String dstIp = dstEntry.getKey();
                Map<Integer, Long> portsToFrame = busiestWindow(dstEntry.getValue(), PacketEvidence::dstPort);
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

        for (Map.Entry<String, Map<Integer, List<PacketEvidence>>> srcEntry : horizontalGroups.entrySet()) {
            String srcIp = srcEntry.getKey();
            for (Map.Entry<Integer, List<PacketEvidence>> portEntry : srcEntry.getValue().entrySet()) {
                int port = portEntry.getKey();
                Map<String, Long> hostsToFrame = busiestWindow(portEntry.getValue(), PacketEvidence::dstIp);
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

    /**
     * The window of length {@code window} holding the most distinct keys (the earliest on a tie), as
     * key -> first frameNo inside that window. Rows without a timestamp all share {@link Instant#EPOCH},
     * so a group made only of them is counted as a whole.
     */
    private <K> Map<K, Long> busiestWindow(List<PacketEvidence> group, Function<PacketEvidence, K> key) {
        List<PacketEvidence> sorted = group.stream().sorted(Comparator.comparing(PacketEvidence::ts)).toList();
        Map<K, Integer> inWindow = new HashMap<>();
        int start = 0;
        int bestStart = 0;
        int bestEnd = 0;
        int bestCount = 0;
        for (int end = 0; end < sorted.size(); end++) {
            inWindow.merge(key.apply(sorted.get(end)), 1, Integer::sum);
            while (Duration.between(sorted.get(start).ts(), sorted.get(end).ts()).compareTo(window) > 0) {
                inWindow.computeIfPresent(key.apply(sorted.get(start++)), (k, n) -> n == 1 ? null : n - 1);
            }
            if (inWindow.size() > bestCount) {
                bestCount = inWindow.size();
                bestStart = start;
                bestEnd = end + 1;
            }
        }

        Map<K, Long> firstFrames = new LinkedHashMap<>();
        for (PacketEvidence row : sorted.subList(bestStart, bestEnd)) {
            firstFrames.putIfAbsent(key.apply(row), row.frameNo());
        }
        return firstFrames;
    }

    /**
     * A service port answering a client's ephemeral port (a DNS resolver or web server replying to many lookups).
     * Without TCP flags in the log this port heuristic is how a reply is told apart from a probe.
     */
    private static boolean isReply(PacketEvidence row) {
        return row.srcPort() != null && row.srcPort() < 1024 && row.dstPort() >= 1024;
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
