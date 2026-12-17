package core.monitor;

import core.monitor.MonitorEvent.Kind;
import core.monitor.MonitorEvent.Scope;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * T26: the ISP evidence report for a time window, as Markdown (readable as plain text). Built only from stored
 * measurements with a fixed template; no LLM. Sections: summary of SLA violations, timeline of outages and
 * degradations with exact timestamps, hop-by-hop path snapshots, local gateway health during each ISP event, DNS,
 * HTTPS, speed tests, methodology.
 */
public final class IspReportGenerator {

    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT);

    private final SqliteMonitorStore store;
    private final MonitorConfig cfg;
    private final ZoneId zone;

    public IspReportGenerator(SqliteMonitorStore store, MonitorConfig cfg, ZoneId zone) {
        this.store = store;
        this.cfg = cfg;
        this.zone = zone;
    }

    /** Writes the report for {@code [from, to)} to {@code dir} and returns the file. */
    public Path writeTo(Path dir, Instant from, Instant to, Instant now) throws SQLException, IOException {
        Files.createDirectories(dir);
        String name = "isp-report-" + FILE_STAMP.format(from.atZone(zone)) + "_to_" + FILE_STAMP.format(to.atZone(zone)) + ".md";
        Path file = dir.resolve(name);
        Files.writeString(file, generate(from, to, now), StandardCharsets.UTF_8);
        return file;
    }

    /** Per-target ICMP summary over the window. */
    record TargetStats(String target, int rounds, long sent, long lost, double avgMs, double p95Ms, double peakMs) {

        double lossPct() {
            return sent == 0 ? 0 : 100.0 * lost / sent;
        }
    }

    public String generate(Instant from, Instant to, Instant now) throws SQLException {
        Instant end = to.isAfter(now) ? now : to;
        List<SqliteMonitorStore.SampleRow> samples = store.samples(from, to);
        List<MonitorEvent> events = store.events(from, to);
        List<SqliteMonitorStore.PathSnapshot> snapshots = store.snapshots(from, to);
        List<SpeedTester.SpeedResult> speeds = store.speedTests(from, to);
        long rounds = store.roundCount(from, to);
        String gateway = store.gateway(from, to);

        List<SqliteMonitorStore.SampleRow> gwRows = samples.stream().filter(SqliteMonitorStore.SampleRow::gateway).toList();
        Map<String, List<SqliteMonitorStore.SampleRow>> byTarget = new LinkedHashMap<>();
        for (String t : cfg.externalTargets()) {
            byTarget.put(t, new ArrayList<>());
        }
        for (SqliteMonitorStore.SampleRow r : samples) {
            if (!r.gateway()) {
                byTarget.computeIfAbsent(r.target(), k -> new ArrayList<>()).add(r);
            }
        }
        List<TargetStats> targetStats = new ArrayList<>();
        byTarget.forEach((t, rows) -> targetStats.add(stats(t, rows)));
        List<SqliteMonitorStore.SampleRow> allExternal = byTarget.values().stream().flatMap(List::stream).toList();
        TargetStats external = stats("all external targets", allExternal);
        TargetStats gw = stats(gateway == null ? "gateway" : gateway, gwRows);

        StringBuilder md = new StringBuilder();
        header(md, from, to, now, rounds, gateway);
        summary(md, from, end, rounds, events, external, gw, speeds);
        violationTable(md, from, end, events);
        targetTable(md, targetStats, gw);
        timeline(md, from, end, events);
        pathSnapshots(md, snapshots, events, gateway);
        gatewayDuringEvents(md, events, gwRows, end);
        dns(md, from, to);
        https(md, from, to);
        speedTests(md, speeds);
        methodology(md);
        return md.toString();
    }

    // ---------------------------------------------------------------- sections

    private void header(StringBuilder md, Instant from, Instant to, Instant now, long rounds, String gateway) {
        md.append("# ISP Service Evidence Report\n\n");
        md.append("| | |\n|---|---|\n");
        md.append("| Window | ").append(ts(from)).append(" → ").append(ts(to)).append(" |\n");
        md.append("| Generated | ").append(ts(now)).append(" |\n");
        md.append("| Local gateway | ").append(gateway == null ? "not detected" : cell(gateway)).append(" |\n");
        md.append("| External targets | ").append(cell(String.join(", ", cfg.externalTargets()))).append(" |\n");
        md.append("| Probe interval | ").append(cfg.intervalSeconds()).append(" s, ").append(cfg.pingsPerRound())
                .append(" ICMP echoes per target per round (").append(rounds).append(" rounds recorded) |\n\n");
    }

    private void summary(StringBuilder md, Instant from, Instant end, long rounds, List<MonitorEvent> events,
                         TargetStats external, TargetStats gw, List<SpeedTester.SpeedResult> speeds) {
        Duration window = positive(Duration.between(from, end));
        Duration wanDown = downtime(events, Scope.WAN, from, end);
        Duration lanDown = downtime(events, Scope.LAN, from, end);
        double coverage = Math.min(1.0, rounds * (double) cfg.intervalSeconds() / Math.max(1, window.toSeconds()));
        double availability = 100.0 * (1 - (double) wanDown.toSeconds() / Math.max(1, window.toSeconds()));
        long wanEvents = events.stream().filter(e -> e.scope() == Scope.WAN).count();
        long dnsEvents = events.stream().filter(e -> e.scope() == Scope.DNS).count();
        long lanEvents = events.stream().filter(e -> e.scope() == Scope.LAN).count();

        md.append("## Executive summary\n\n");
        md.append("- **Monitoring coverage:** ").append(pct(100 * coverage)).append(" of the window (")
                .append(rounds).append(" rounds).\n");
        md.append("- **ISP (WAN) outages:** total downtime **").append(dur(wanDown)).append("**, availability **")
                .append(String.format(Locale.ROOT, "%.3f%%", availability)).append("**.\n");
        md.append("- **ISP-side events (WAN):** ").append(wanEvents).append("; **DNS events:** ").append(dnsEvents)
                .append(".\n");
        md.append("- **External packet loss:** ").append(pct(external.lossPct())).append(" (")
                .append(external.lost()).append(" of ").append(external.sent()).append(" echoes lost; threshold ")
                .append(pct(cfg.lossPct())).append(").\n");
        md.append("- **External latency:** average ").append(ms(external.avgMs())).append(", 95th percentile ")
                .append(ms(external.p95Ms())).append(", peak ").append(ms(external.peakMs())).append(".\n");
        md.append("- **Local gateway over the whole window:** loss ").append(pct(gw.lossPct())).append(", average ")
                .append(ms(gw.avgMs())).append(", peak ").append(ms(gw.peakMs())).append(" — ")
                .append(gwVerdict(gw)).append(".\n");
        md.append("- **Local (LAN) events:** ").append(lanEvents).append(" (downtime ").append(dur(lanDown))
                .append("); these are excluded from the ISP figures above.\n");
        if (speeds.isEmpty()) {
            md.append("- **Speed tests:** none run in this window.\n\n");
        } else {
            long below = events.stream().filter(e -> e.kind() == Kind.SPEED_BELOW_SLA).count();
            md.append("- **Speed tests:** ").append(speeds.size()).append(" run; median download ")
                    .append(mbps(median(speeds.stream().map(SpeedTester.SpeedResult::downMbps).toList())))
                    .append(", upload ").append(mbps(median(speeds.stream().map(SpeedTester.SpeedResult::upMbps).toList())));
            if (cfg.hasSpeedSla()) {
                md.append(" (subscribed ").append(subscribed(cfg.subscribedDownMbps())).append(" down / ")
                        .append(subscribed(cfg.subscribedUpMbps())).append(" up); ").append(below).append(" below ")
                        .append(pct(100 * cfg.speedMinFraction())).append(" of the subscribed speed");
            }
            md.append(".\n\n");
        }
    }

    private void violationTable(StringBuilder md, Instant from, Instant end, List<MonitorEvent> events) {
        md.append("### SLA violations by type (ISP side: WAN and DNS)\n\n");
        Map<Kind, List<MonitorEvent>> byKind = new EnumMap<>(Kind.class);
        for (MonitorEvent e : events) {
            if (e.scope() != Scope.LAN) {
                byKind.computeIfAbsent(e.kind(), k -> new ArrayList<>()).add(e);
            }
        }
        if (byKind.isEmpty()) {
            md.append("No ISP-side violations were recorded in this window.\n\n");
            return;
        }
        md.append("| Violation | Events | Total duration | Worst |\n|---|---:|---:|---|\n");
        byKind.forEach((kind, list) -> {
            Duration total = Duration.ZERO;
            MonitorEvent worst = list.get(0);
            for (MonitorEvent e : list) {
                total = total.plus(clipped(e, from, end));
                if (e.worst() > worst.worst()) {
                    worst = e;
                }
            }
            md.append("| ").append(label(kind)).append(" | ").append(list.size()).append(" | ").append(dur(total))
                    .append(" | ").append(cell(worst.detail())).append(" |\n");
        });
        md.append('\n');
    }

    private void targetTable(StringBuilder md, List<TargetStats> targets, TargetStats gw) {
        md.append("## Per-target measurements\n\n");
        md.append("| Target | Rounds | Echoes | Lost | Loss | Avg RTT | p95 RTT | Peak RTT |\n")
                .append("|---|---:|---:|---:|---:|---:|---:|---:|\n");
        if (gw.rounds() > 0) {
            row(md, gw, " (local gateway)");
        }
        for (TargetStats t : targets) {
            row(md, t, "");
        }
        md.append('\n');
    }

    private void row(StringBuilder md, TargetStats t, String suffix) {
        md.append("| ").append(cell(t.target())).append(suffix).append(" | ").append(t.rounds()).append(" | ")
                .append(t.sent()).append(" | ").append(t.lost()).append(" | ").append(pct(t.lossPct())).append(" | ")
                .append(ms(t.avgMs())).append(" | ").append(ms(t.p95Ms())).append(" | ").append(ms(t.peakMs()))
                .append(" |\n");
    }

    private void timeline(StringBuilder md, Instant from, Instant end, List<MonitorEvent> events) {
        md.append("## Outage and degradation timeline\n\n");
        if (events.isEmpty()) {
            md.append("No anomalies were recorded in this window.\n\n");
            return;
        }
        md.append("| Start | End | Duration | Type | Fault side | Target | Worst observed |\n")
                .append("|---|---|---:|---|---|---|---|\n");
        for (MonitorEvent e : events) {
            md.append("| ").append(ts(e.startedAt())).append(" | ")
                    .append(e.endedAt() == null ? "ongoing" : ts(e.endedAt())).append(" | ")
                    .append(dur(e.duration(end))).append(" | ").append(label(e.kind())).append(" | ")
                    .append(side(e.scope())).append(" | ").append(cell(e.target())).append(" | ")
                    .append(cell(e.detail())).append(" |\n");
        }
        md.append('\n');
    }

    private void pathSnapshots(StringBuilder md, List<SqliteMonitorStore.PathSnapshot> snapshots,
                               List<MonitorEvent> events, String gateway) {
        md.append("## Hop-by-hop path snapshots (taken during ISP events)\n\n");
        if (snapshots.isEmpty()) {
            md.append("No path snapshots were taken in this window (they are taken when an ISP-side event starts, "
                    + "at most every ").append(cfg.traceCooldownMinutes()).append(" minutes per target).\n\n");
            return;
        }
        Map<String, MonitorEvent> byId = new LinkedHashMap<>();
        events.forEach(e -> byId.put(e.id(), e));
        for (SqliteMonitorStore.PathSnapshot s : snapshots) {
            MonitorEvent e = byId.get(s.eventId());
            md.append("### ").append(ts(s.ts())).append(" — path to ").append(cell(s.target()));
            if (e != null) {
                md.append(" (").append(label(e.kind())).append(")");
            }
            md.append("\n\n| Hop | Address | Sent | Lost | Loss | Avg RTT |\n|---:|---|---:|---:|---:|---:|\n");
            for (PathSnapshotter.HopStat h : s.hops()) {
                md.append("| ").append(h.hop()).append(" | ").append(h.ip() == null ? "* (no reply)" : h.ip())
                        .append(" | ").append(h.sent()).append(" | ").append(h.lost()).append(" | ")
                        .append(h.sent() == 0 ? "–" : pct(h.lossPct())).append(" | ").append(ms(h.avgMs())).append(" |\n");
            }
            md.append("\n**Reading:** ").append(analysePath(s.hops(), gateway)).append("\n\n");
        }
    }

    /**
     * Where loss starts: the first answering hop from which every later answering hop also loses more than
     * {@code loss_pct} (loss that does not carry on to later hops is usually ICMP rate-limiting, not real loss).
     */
    String analysePath(List<PathSnapshotter.HopStat> hops, String gateway) {
        List<PathSnapshotter.HopStat> answering = hops.stream().filter(h -> h.sent() > 0).toList();
        if (answering.isEmpty()) {
            return "No hop answered; the path could not be measured.";
        }
        int start = -1;
        for (int i = answering.size() - 1; i >= 0; i--) {
            if (answering.get(i).lossPct() > cfg.lossPct()) {
                start = i;
            } else {
                break;
            }
        }
        PathSnapshotter.HopStat lastAnswer = answering.get(answering.size() - 1);
        boolean tailSilent = hops.get(hops.size() - 1).sent() == 0;
        if (start < 0) {
            String base = "No sustained loss along the path";
            return tailSilent
                    ? base + "; hops after " + lastAnswer.hop() + " (" + lastAnswer.ip()
                            + ") stopped answering, so traffic did not get further than that hop."
                    : base + " at the time of the snapshot.";
        }
        PathSnapshotter.HopStat first = answering.get(start);
        boolean firstIsGateway = first.hop() == 1 || (gateway != null && gateway.equals(first.ip()));
        String where = firstIsGateway
                ? "at the local gateway (local network)"
                : "beyond the local gateway, inside the ISP / upstream network";
        return "Loss begins at hop " + first.hop() + " (" + first.ip() + ", " + pct(first.lossPct())
                + ") and continues to the last answering hop: the drop is " + where + ".";
    }

    private void gatewayDuringEvents(StringBuilder md, List<MonitorEvent> events,
                                     List<SqliteMonitorStore.SampleRow> gwRows, Instant end) {
        md.append("## Local gateway health during ISP events\n\n");
        List<MonitorEvent> ispEvents = events.stream().filter(e -> e.scope() != Scope.LAN).toList();
        if (ispEvents.isEmpty()) {
            md.append("No ISP-side events to compare against.\n\n");
            return;
        }
        md.append("| Event start | Type | Gateway rounds | Gateway loss | Gateway avg RTT | Gateway peak RTT | Local network |\n")
                .append("|---|---|---:|---:|---:|---:|---|\n");
        for (MonitorEvent e : ispEvents) {
            Instant eventEnd = e.endedAt() == null ? end : e.endedAt();
            List<SqliteMonitorStore.SampleRow> during = gwRows.stream()
                    .filter(r -> !r.ts().isBefore(e.startedAt()) && !r.ts().isAfter(eventEnd)).toList();
            TargetStats g = stats("gateway", during);
            md.append("| ").append(ts(e.startedAt())).append(" | ").append(label(e.kind())).append(" | ")
                    .append(g.rounds()).append(" | ").append(pct(g.lossPct())).append(" | ").append(ms(g.avgMs()))
                    .append(" | ").append(ms(g.peakMs())).append(" | ").append(gwVerdict(g)).append(" |\n");
        }
        md.append("\nDuring each event above, the monitor's echoes to the local gateway were measured in the same rounds "
                + "as the external targets. A healthy gateway shows the local network (Wi-Fi/LAN and router) was "
                + "working while the external path failed.\n\n");
    }

    private void dns(StringBuilder md, Instant from, Instant to) throws SQLException {
        List<SqliteMonitorStore.DnsStat> stats = store.dnsStats(from, to);
        md.append("## DNS resolution\n\n");
        if (stats.isEmpty()) {
            md.append("No DNS measurements in this window.\n\n");
            return;
        }
        md.append("| Resolver | Lookups | Failed | Failure rate | Avg time |\n|---|---:|---:|---:|---:|\n");
        for (SqliteMonitorStore.DnsStat d : stats) {
            md.append("| ").append(MonitorConfig.SYSTEM_RESOLVER.equalsIgnoreCase(d.resolver())
                            ? "system (ISP-assigned)" : cell(d.resolver())).append(" | ").append(d.queries())
                    .append(" | ").append(d.failures()).append(" | ")
                    .append(pct(d.queries() == 0 ? 0 : 100.0 * d.failures() / d.queries())).append(" | ")
                    .append(ms(d.avgMs())).append(" |\n");
        }
        md.append('\n');
    }

    private void https(StringBuilder md, Instant from, Instant to) throws SQLException {
        SqliteMonitorStore.HttpsStat h = store.httpsStat(from, to);
        md.append("## HTTPS handshake (").append(cell(cfg.httpsUrl())).append(")\n\n");
        if (h.requests() == 0) {
            md.append("No HTTPS measurements in this window.\n\n");
            return;
        }
        md.append("| Requests | Failed | Avg TCP connect | Avg TLS handshake | Avg first byte |\n|---:|---:|---:|---:|---:|\n");
        md.append("| ").append(h.requests()).append(" | ").append(h.failures()).append(" | ").append(ms(h.avgConnectMs()))
                .append(" | ").append(ms(h.avgTlsMs())).append(" | ").append(ms(h.avgFirstByteMs())).append(" |\n\n");
    }

    private void speedTests(StringBuilder md, List<SpeedTester.SpeedResult> speeds) {
        md.append("## Speed tests\n\n");
        if (speeds.isEmpty()) {
            md.append("No speed tests were run in this window.\n\n");
            return;
        }
        md.append("| Time | Download | Upload | Idle latency | Loaded latency |\n|---|---:|---:|---:|---:|\n");
        for (SpeedTester.SpeedResult s : speeds) {
            md.append("| ").append(ts(s.ts())).append(" | ").append(mbps(s.downMbps())).append(" | ")
                    .append(mbps(s.upMbps())).append(" | ").append(ms(s.unloadedMs())).append(" | ")
                    .append(ms(s.loadedMs())).append(" |\n");
        }
        md.append('\n');
    }

    private void methodology(StringBuilder md) {
        md.append("## Methodology\n\n");
        md.append("- Every ").append(cfg.intervalSeconds()).append(" s the monitor sends ").append(cfg.pingsPerRound())
                .append(" ICMP echoes (timeout ").append(cfg.timeoutMs()).append(" ms) to the local gateway and each "
                        + "external target, one TCP connect to ports ").append(cfg.tcpPorts())
                .append(", DNS lookups of ").append(cfg.dnsNames()).append(" through ").append(cfg.dnsResolvers())
                .append(", and one HTTPS request.\n");
        md.append("- Thresholds: packet loss > ").append(pct(cfg.lossPct())).append("; jitter > ").append(ms(cfg.jitterMs()))
                .append("; latency spike > ").append(cfg.latencySpikeFactor()).append("× the target's normal RTT and > ")
                .append(ms(cfg.latencySpikeMinMs())).append("; DNS failure = no answer within ").append(cfg.dnsTimeoutMs())
                .append(" ms; local gateway slow > ").append(ms(cfg.lanRttMs())).append(".\n");
        md.append("- Fault side: when the gateway is lost, lossy, slow or jittery the round is attributed to the local "
                + "network (LAN). Otherwise external failures are attributed to the ISP (WAN), and resolver-only "
                + "failures to DNS. A target that drops ICMP but accepts TCP is treated as ICMP-filtered, not lossy.\n");
        md.append("- An event starts at the first failing round and ends at the first of two consecutive healthy rounds.\n");
        md.append("- Path snapshots: one traceroute, then ").append(PathSnapshotter.PINGS_PER_HOP)
                .append(" echoes to each answering hop. Loss at a single middle hop that does not continue to later "
                        + "hops is normally ICMP rate-limiting by that router and is not treated as loss.\n");
        md.append("- Generated by NetPackSys from locally stored measurements; all times are ").append(zone.getId())
                .append(".\n");
    }

    // ---------------------------------------------------------------- helpers

    static TargetStats stats(String target, List<SqliteMonitorStore.SampleRow> rows) {
        long sent = 0;
        long lost = 0;
        double sum = 0;
        int n = 0;
        double peak = Double.NaN;
        List<Double> avgs = new ArrayList<>();
        for (SqliteMonitorStore.SampleRow r : rows) {
            sent += r.sent();
            lost += r.lost();
            if (!Double.isNaN(r.avgMs())) {
                sum += r.avgMs();
                n++;
                avgs.add(r.avgMs());
            }
            if (!Double.isNaN(r.maxMs()) && (Double.isNaN(peak) || r.maxMs() > peak)) {
                peak = r.maxMs();
            }
        }
        return new TargetStats(target, rows.size(), sent, lost, n == 0 ? Double.NaN : sum / n, percentile(avgs, 95), peak);
    }

    static double percentile(List<Double> values, int p) {
        if (values.isEmpty()) {
            return Double.NaN;
        }
        List<Double> sorted = new ArrayList<>(values);
        Collections.sort(sorted);
        int index = (int) Math.ceil(p / 100.0 * sorted.size()) - 1;
        return sorted.get(Math.max(0, Math.min(index, sorted.size() - 1)));
    }

    private static double median(List<Double> values) {
        return SpeedTester.median(values.stream().filter(v -> !Double.isNaN(v)).toList());
    }

    private String gwVerdict(TargetStats gw) {
        if (gw.rounds() == 0) {
            return "no gateway measurements";
        }
        boolean healthy = gw.lossPct() <= cfg.lossPct() && !(gw.avgMs() > cfg.lanRttMs());
        return healthy ? "healthy" : "degraded";
    }

    private static Duration downtime(List<MonitorEvent> events, Scope scope, Instant from, Instant end) {
        Duration total = Duration.ZERO;
        for (MonitorEvent e : events) {
            if (e.kind() == Kind.OUTAGE && e.scope() == scope) {
                total = total.plus(clipped(e, from, end));
            }
        }
        return total;
    }

    /** The part of {@code e} inside {@code [from, end]}. */
    private static Duration clipped(MonitorEvent e, Instant from, Instant end) {
        Instant s = e.startedAt().isBefore(from) ? from : e.startedAt();
        Instant f = Optional.ofNullable(e.endedAt()).orElse(end);
        if (f.isAfter(end)) {
            f = end;
        }
        return f.isAfter(s) ? Duration.between(s, f) : Duration.ZERO;
    }

    private static Duration positive(Duration d) {
        return d.isNegative() ? Duration.ZERO : d;
    }

    private String ts(Instant i) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(i.truncatedTo(ChronoUnit.SECONDS).atZone(zone));
    }

    public static String dur(Duration d) {
        long s = d.toSeconds();
        if (s < 60) {
            return s + "s";
        }
        if (s < 3600) {
            return String.format(Locale.ROOT, "%dm %02ds", s / 60, s % 60);
        }
        return String.format(Locale.ROOT, "%dh %02dm %02ds", s / 3600, (s % 3600) / 60, s % 60);
    }

    private static String ms(double v) {
        return Double.isNaN(v) ? "–" : String.format(Locale.ROOT, "%.1f ms", v);
    }

    private static String pct(double v) {
        return Double.isNaN(v) ? "–" : String.format(Locale.ROOT, "%.2f%%", v);
    }

    /** A subscribed speed of 0 means "not set" in monitor.properties. */
    private static String subscribed(double v) {
        return v > 0 ? mbps(v) : "not set";
    }

    private static String mbps(double v) {
        return Double.isNaN(v) ? "–" : String.format(Locale.ROOT, "%.1f Mbps", v);
    }

    public static String label(Kind kind) {
        return switch (kind) {
            case OUTAGE -> "Outage";
            case PACKET_LOSS -> "Packet loss";
            case HIGH_JITTER -> "High jitter";
            case LATENCY_SPIKE -> "Latency spike";
            case DNS_TIMEOUT -> "DNS failure";
            case HTTPS_FAILURE -> "HTTPS failure";
            case SPEED_BELOW_SLA -> "Speed below subscribed";
        };
    }

    public static String side(Scope scope) {
        return switch (scope) {
            case LAN -> "Local network";
            case WAN -> "ISP (WAN)";
            case DNS -> "DNS";
        };
    }

    /** Keeps a value inside one Markdown table cell. */
    private static String cell(String s) {
        return s == null ? "" : s.replace("|", "\\|").replace("\r", " ").replace("\n", " ");
    }
}
