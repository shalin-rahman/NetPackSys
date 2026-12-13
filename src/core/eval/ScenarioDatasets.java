package core.eval;

import core.evidence.PacketEvidence;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;

public final class ScenarioDatasets {

    public static final Instant BASE_TIME = Instant.parse("2026-01-01T00:00:00Z");
    public static final Duration SPAN = Duration.ofHours(1);

    private static final int BASELINE_ROWS = 500;

    private ScenarioDatasets() {
    }

    public record Scenario(String id, List<PacketEvidence> rows, Map<String, Object> truth) {
    }

    public static Scenario baseline(long seed) {
        Random rng = new Random(seed);
        String id = "baseline-" + seed;
        long[] frameNo = {1};

        List<PacketEvidence> rows = new ArrayList<>();
        for (int i = 0; i < BASELINE_ROWS; i++) {
            rows.add(randomBackgroundRow(rng, frameNo, id));
        }

        Map<String, Object> truth = new LinkedHashMap<>();
        truth.put("windowStart", BASE_TIME);
        truth.put("windowEnd", BASE_TIME.plus(SPAN));
        return new Scenario(id, rows, truth);
    }

    public static Scenario portScan22(long seed) {
        Random rng = new Random(seed);
        String id = "portScan22-" + seed;
        long[] frameNo = {1};

        List<PacketEvidence> rows = new ArrayList<>();
        for (int i = 0; i < BASELINE_ROWS; i++) {
            rows.add(randomBackgroundRow(rng, frameNo, id));
        }

        Instant windowEnd = BASE_TIME.plus(SPAN);
        Instant windowStart = windowEnd.minus(Duration.ofMinutes(10));

        String scannerIp = randomPrivateIp(rng);

        int targetHostCount = 30 + rng.nextInt(20);
        for (int i = 0; i < targetHostCount; i++) {
            String victim = randomPrivateIp(rng);
            Instant ts = windowStart.plusSeconds(rng.nextInt(600));
            rows.add(synFlowRow(id, frameNo, ts, scannerIp, victim, 22));
        }

        String sweepVictim = randomPrivateIp(rng);
        List<Integer> targetPorts = new ArrayList<>();
        for (int port = 1; port <= 1024; port++) {
            targetPorts.add(port);
            Instant ts = windowStart.plusSeconds(rng.nextInt(600));
            rows.add(synFlowRow(id, frameNo, ts, scannerIp, sweepVictim, port));
        }

        Set<String> hostsContactingPort22 = new LinkedHashSet<>();
        hostsContactingPort22.add(scannerIp);

        Map<String, Object> truth = new LinkedHashMap<>();
        truth.put("scannerIp", scannerIp);
        truth.put("targetPorts", targetPorts);
        truth.put("hostsContactingPort22", hostsContactingPort22);
        truth.put("windowStart", windowStart);
        truth.put("windowEnd", windowEnd);
        truth.put("topTalkers", countDesc(rows, PacketEvidence::srcIp));
        truth.put("portActivity", countDesc(rows, PacketEvidence::dstPort));
        return new Scenario(id, rows, truth);
    }

    public static Scenario dnsBurst(long seed) {
        Random rng = new Random(seed);
        String id = "dnsBurst-" + seed;
        long[] frameNo = {1};

        List<PacketEvidence> rows = new ArrayList<>();
        for (int i = 0; i < BASELINE_ROWS; i++) {
            rows.add(randomBackgroundRow(rng, frameNo, id));
        }

        Instant windowStart = BASE_TIME.plus(SPAN.dividedBy(2));
        Instant windowEnd = windowStart.plusSeconds(30);

        String burstHost = randomPrivateIp(rng);
        int burstCount = 200;
        for (int i = 0; i < burstCount; i++) {
            Instant ts = windowStart.plusMillis(rng.nextInt(30_000));
            String dstIp = randomPrivateIp(rng);
            String host = "burst" + i + ".example.com";
            Map<String, String> appFields = new LinkedHashMap<>();
            appFields.put("Query", host);
            rows.add(new PacketEvidence(id, frameNo[0]++, ts, burstHost, dstIp,
                    1024 + rng.nextInt(60000), 53, "UDP", "DNS", 70,
                    0.2 + rng.nextDouble(), host, appFields));
        }

        Map<String, Object> truth = new LinkedHashMap<>();
        truth.put("burstHost", burstHost);
        truth.put("windowStart", windowStart);
        truth.put("windowEnd", windowEnd);
        return new Scenario(id, rows, truth);
    }

    public static Scenario slowTls(long seed) {
        Random rng = new Random(seed);
        String id = "slowTls-" + seed;
        long[] frameNo = {1};

        List<PacketEvidence> rows = new ArrayList<>();
        for (int i = 0; i < BASELINE_ROWS; i++) {
            rows.add(randomBackgroundRow(rng, frameNo, id));
        }

        double median = median(rows.stream()
                .map(PacketEvidence::totalDelayMs)
                .filter(Objects::nonNull)
                .toList());
        double slowDelay = median * 15.0 + 1.0;

        String srcIp = randomPrivateIp(rng);
        String dstIp = randomPrivateIp(rng);
        Instant ts = BASE_TIME.plus(SPAN.dividedBy(2));
        Map<String, String> appFields = new LinkedHashMap<>();
        appFields.put("SNI", "slow.example.net");

        long slowFrameNo = frameNo[0]++;
        rows.add(new PacketEvidence(id, slowFrameNo, ts, srcIp, dstIp,
                1024 + rng.nextInt(60000), 443, "TCP", "TLS", 500,
                slowDelay, "slow.example.net", appFields));

        Map<String, Object> truth = new LinkedHashMap<>();
        truth.put("slowFlow", slowFrameNo);
        truth.put("windowStart", BASE_TIME);
        truth.put("windowEnd", BASE_TIME.plus(SPAN));
        return new Scenario(id, rows, truth);
    }

    public static List<Scenario> all(long seed) {
        return List.of(baseline(seed), portScan22(seed), dnsBurst(seed), slowTls(seed));
    }

    private static PacketEvidence synFlowRow(String id, long[] frameNo, Instant ts,
            String scannerIp, String victim, int port) {
        return new PacketEvidence(id, frameNo[0]++, ts, scannerIp, victim,
                40000 + port, port, "TCP", null, 60, 0.1 + port * 0.0001, "SYN", Map.of());
    }

    private static PacketEvidence randomBackgroundRow(Random rng, long[] frameNo, String captureId) {
        Instant ts = BASE_TIME.plusMillis((long) (rng.nextDouble() * SPAN.toMillis()));
        String srcIp = randomPrivateIp(rng);
        String dstIp = randomPrivateIp(rng);
        int srcPort = 1024 + rng.nextInt(60000);

        String transport;
        String appProto;
        int dstPort;
        String info;
        Map<String, String> appFields = new LinkedHashMap<>();

        switch (rng.nextInt(3)) {
            case 0 -> {
                transport = "TCP";
                appProto = "HTTP";
                dstPort = 80;
                String path = "/" + rng.nextInt(1000);
                info = "GET " + path + " HTTP/1.1";
                appFields.put("Path", path);
            }
            case 1 -> {
                transport = "UDP";
                appProto = "DNS";
                dstPort = 53;
                String host = "host" + rng.nextInt(50) + ".example.com";
                info = host;
                appFields.put("Query", host);
            }
            default -> {
                transport = "TCP";
                appProto = "TLS";
                dstPort = 443;
                String sni = "svc" + rng.nextInt(50) + ".example.net";
                info = sni;
                appFields.put("SNI", sni);
            }
        }

        int length = 60 + rng.nextInt(1400);
        double delay = 0.05 + rng.nextDouble() * 4.95;

        return new PacketEvidence(captureId, frameNo[0]++, ts, srcIp, dstIp, srcPort, dstPort,
                transport, appProto, length, delay, info, appFields);
    }

    private static String randomPrivateIp(Random rng) {
        return switch (rng.nextInt(4)) {
            case 0 -> "10." + rng.nextInt(256) + "." + rng.nextInt(256) + "." + (1 + rng.nextInt(254));
            case 1 -> "172." + (16 + rng.nextInt(16)) + "." + rng.nextInt(256) + "." + (1 + rng.nextInt(254));
            case 2 -> "192.168." + rng.nextInt(256) + "." + (1 + rng.nextInt(254));
            default -> "192.0.2." + (1 + rng.nextInt(254));
        };
    }

    /** Groups rows by key and counts them, matching QueryCompiler's "GROUP BY ... ORDER BY count DESC". */
    private static <K> Map<K, Long> countDesc(List<PacketEvidence> rows, Function<PacketEvidence, K> key) {
        Map<K, Long> counts = new LinkedHashMap<>();
        for (PacketEvidence row : rows) {
            counts.merge(key.apply(row), 1L, Long::sum);
        }
        return counts.entrySet().stream()
                .sorted(Map.Entry.<K, Long>comparingByValue().reversed())
                .collect(Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue, (a, b) -> a, LinkedHashMap::new));
    }

    private static double median(List<Double> values) {
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int n = sorted.size();
        if (n == 0) {
            return 0;
        }
        if (n % 2 == 1) {
            return sorted.get(n / 2);
        }
        return (sorted.get(n / 2 - 1) + sorted.get(n / 2)) / 2.0;
    }
}
