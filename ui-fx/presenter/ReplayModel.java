package presenter;

import core.evidence.PacketEvidence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/** T13g: the timeline of an alert's (or a demo scenario's) packets, for the evidence replay. Pure, static. */
public final class ReplayModel {

    /** At 1×, a replay never takes longer than this. */
    static final long MAX_REPLAY_MS = 20_000;
    private static final Set<Double> SPEEDS = Set.of(0.5, 1.0, 2.0, 4.0);

    private ReplayModel() {
    }

    public record Event(long frameNo, long offsetMs, String src, String target, int targetIndex) {
    }

    public record Replay(String hub, List<String> targets, List<Event> events, long spanMs, boolean truncated) {
    }

    public static Replay build(Collection<Long> frameNos, List<PacketEvidence> rows, int maxEvents) {
        Set<Long> wanted = frameNos == null || frameNos.isEmpty() ? null : new HashSet<>(frameNos);
        List<PacketEvidence> kept = new ArrayList<>();
        if (rows != null) {
            for (PacketEvidence row : rows) {
                if (row.ts() != null && (wanted == null || wanted.contains(row.frameNo()))) {
                    kept.add(row);
                }
            }
        }
        kept.sort(Comparator.comparing(PacketEvidence::ts).thenComparingLong(PacketEvidence::frameNo));
        boolean truncated = kept.size() > maxEvents;
        if (truncated) {
            kept = kept.subList(0, maxEvents);
        }
        if (kept.isEmpty()) {
            return new Replay("", List.of(), List.of(), 0, false);
        }

        long firstMs = kept.get(0).ts().toEpochMilli();
        Map<String, Integer> targetIndex = new LinkedHashMap<>();
        Map<String, Integer> srcCounts = new LinkedHashMap<>();
        List<Event> events = new ArrayList<>();
        for (PacketEvidence row : kept) {
            String target = (row.dstIp() == null ? "" : row.dstIp()) + (row.dstPort() != null ? ":" + row.dstPort() : "");
            int index = targetIndex.computeIfAbsent(target, t -> targetIndex.size());
            String src = row.srcIp() == null ? "" : row.srcIp();
            srcCounts.merge(src, 1, Integer::sum);
            events.add(new Event(row.frameNo(), row.ts().toEpochMilli() - firstMs, src, target, index));
        }

        String hub = "";
        int best = 0;
        for (Map.Entry<String, Integer> e : srcCounts.entrySet()) {
            if (e.getValue() > best) {   // strictly greater, so a tie keeps the first seen
                hub = e.getKey();
                best = e.getValue();
            }
        }
        long spanMs = events.get(events.size() - 1).offsetMs();
        return new Replay(hub, List.copyOf(targetIndex.keySet()), List.copyOf(events), spanMs, truncated);
    }

    /** Wall-clock ms after Play at which {@code e} fires; a replay never runs longer than 20 s at 1×. */
    public static long playAt(Event e, Replay r, double speed) {
        if (!SPEEDS.contains(speed)) {
            throw new IllegalArgumentException("Replay speed must be 0.5, 1, 2 or 4, not " + speed);
        }
        double scale = Math.min(1.0, (double) MAX_REPLAY_MS / Math.max(r.spanMs(), 1));
        return Math.round(e.offsetMs() * scale / speed);
    }

    /** Wall-clock length of the whole replay at {@code speed}. */
    public static long durationMs(Replay r, double speed) {
        if (r.events().isEmpty()) {
            return 0;
        }
        return playAt(r.events().get(r.events().size() - 1), r, speed);
    }

    /**
     * The nodes drawn around the hub: one per target, or one per host (with its port count) past {@code maxNodes};
     * with more hosts than that, the busiest ones plus one node for all the others.
     */
    public record Grouping(List<String> labels, List<Integer> nodeOfTarget) {
    }

    public static Grouping group(Replay r, int maxNodes) {
        if (r.targets().size() <= maxNodes) {
            List<Integer> identity = new ArrayList<>();
            for (int i = 0; i < r.targets().size(); i++) {
                identity.add(i);
            }
            return new Grouping(r.targets(), List.copyOf(identity));
        }
        Map<String, Integer> hostIndex = new LinkedHashMap<>();
        Map<String, Integer> portCounts = new LinkedHashMap<>();
        List<Integer> nodeOfTarget = new ArrayList<>();
        for (String target : r.targets()) {
            int colon = target.lastIndexOf(':');
            String host = colon < 0 ? target : target.substring(0, colon);
            nodeOfTarget.add(hostIndex.computeIfAbsent(host, h -> hostIndex.size()));
            if (colon >= 0) {
                portCounts.merge(host, 1, Integer::sum);
            }
        }
        List<String> labels = new ArrayList<>();
        for (String host : hostIndex.keySet()) {
            int ports = portCounts.getOrDefault(host, 0);
            labels.add(ports == 0 ? host : host + " (" + ports + (ports == 1 ? " port)" : " ports)"));
        }
        if (labels.size() > maxNodes) {
            return keepBusiest(r, labels, nodeOfTarget, maxNodes);
        }
        return new Grouping(List.copyOf(labels), List.copyOf(nodeOfTarget));
    }

    /** Keeps the {@code maxNodes - 1} hosts with the most packets, in first-seen order, and merges the rest. */
    private static Grouping keepBusiest(Replay r, List<String> labels, List<Integer> nodeOfTarget, int maxNodes) {
        int[] packets = new int[labels.size()];
        for (Event e : r.events()) {
            packets[nodeOfTarget.get(e.targetIndex())]++;
        }
        Set<Integer> kept = IntStream.range(0, labels.size()).boxed()
                .sorted(Comparator.comparingInt((Integer i) -> packets[i]).reversed()) // stable: ties stay first seen
                .limit(maxNodes - 1L)
                .collect(Collectors.toSet());
        int others = maxNodes - 1;
        int[] newIndex = new int[labels.size()];
        List<String> shown = new ArrayList<>();
        for (int i = 0; i < labels.size(); i++) {
            if (kept.contains(i)) {
                newIndex[i] = shown.size();
                shown.add(labels.get(i));
            } else {
                newIndex[i] = others;
            }
        }
        shown.add(labels.size() - kept.size() + " other hosts");
        return new Grouping(List.copyOf(shown), nodeOfTarget.stream().map(i -> newIndex[i]).toList());
    }

    /** "+3.2 s of 12.0 s · 41/120 packets", in capture time; " (first 500)" when truncated. */
    public static String progressText(int shown, Replay r, long atMs) {
        return String.format(Locale.ROOT, "+%.1f s of %.1f s · %d/%d packets", atMs / 1000.0, r.spanMs() / 1000.0,
                shown, r.events().size()) + (r.truncated() ? " (first " + r.events().size() + ")" : "");
    }
}
