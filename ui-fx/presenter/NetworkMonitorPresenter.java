package presenter;

import core.monitor.IspReportGenerator;
import core.monitor.MonitorConfig;
import core.monitor.MonitorEvent;
import core.monitor.MonitorControl;
import core.monitor.ProbeRound;
import core.monitor.SpeedTester;
import presenter.UserMessages.Level;
import presenter.UserMessages.UserMessage;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * T26: logic for Tools → Network Monitor. Turns {@link MonitorControl} state into display lines, a LAN-vs-ISP
 * verdict and user messages (never raw exception text). The window ({@code NetworkMonitorWindow}) stays thin.
 * Deterministic only; no LLM.
 */
public final class NetworkMonitorPresenter {

    public enum Health { OK, DEGRADED, DOWN, UNKNOWN }

    public enum ReportWindow {
        LAST_24H("Last 24 hours", Duration.ofHours(24)),
        LAST_7D("Last 7 days", Duration.ofDays(7)),
        LAST_30D("Last 30 days", Duration.ofDays(30));

        private final String label;
        private final Duration duration;

        ReportWindow(String label, Duration duration) {
            this.label = label;
            this.duration = duration;
        }

        public Duration duration() {
            return duration;
        }

        @Override
        public String toString() {
            return label;
        }
    }

    /** One row of the status grid: what was probed, its latest result, and a health colour. */
    public record StatusLine(String label, String value, Health health) {
    }

    /** A report attempt: the message to show, and the file (null when it failed). */
    public record ReportOutcome(UserMessage message, Path file) {
    }

    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.ROOT);

    private final MonitorControl monitor;
    private final Clock clock;
    private volatile String lastSpeed = "Not run yet";

    public NetworkMonitorPresenter(MonitorControl monitor, Clock clock) {
        this.monitor = monitor;
        this.clock = clock;
    }

    public boolean running() {
        return monitor.isRunning();
    }

    public List<String> configWarnings() {
        return monitor.config().warnings();
    }

    public UserMessage start() {
        MonitorConfig cfg = monitor.config();
        try {
            monitor.start();
            return new UserMessage(Level.SUCCESS, "Network monitor started",
                    "Probing every " + cfg.intervalSeconds() + " s; results are saved to " + cfg.dbFile() + ".",
                    "Closing this window keeps monitoring; closing the viewer stops it.", "");
        } catch (SQLException e) {
            return databaseError(e);
        } catch (RuntimeException e) {
            return UserMessages.fromException(UserMessages.Operation.STARTUP, e);
        }
    }

    public UserMessage stop() {
        monitor.stop();
        return new UserMessage(Level.INFO, "Network monitor stopped", "Open events were closed at the stop time.",
                "", "");
    }

    /** One line under the buttons: running state and round counts. */
    public String statusText() {
        if (!monitor.isRunning()) {
            return "Stopped";
        }
        int failed = monitor.failedRounds();
        return "Running, every " + monitor.config().intervalSeconds() + " s; " + monitor.completedRounds()
                + " rounds" + (failed > 0 ? " (" + failed + " skipped)" : "");
    }

    /** The overall fault side, from the open events. */
    public String verdict() {
        if (!monitor.isRunning()) {
            return "Monitor stopped";
        }
        if (monitor.latestRound() == null) {
            return "Waiting for the first round…";
        }
        List<MonitorEvent> open = monitor.openEvents();
        if (open.stream().anyMatch(e -> e.scope() == MonitorEvent.Scope.LAN)) {
            return "Local network problem (gateway / Wi-Fi / LAN), not the ISP";
        }
        if (open.stream().anyMatch(e -> e.scope() == MonitorEvent.Scope.WAN)) {
            return "ISP (WAN) problem: the local gateway is healthy";
        }
        if (open.stream().anyMatch(e -> e.scope() == MonitorEvent.Scope.DNS)) {
            return "DNS problem: a resolver is failing";
        }
        return "All healthy";
    }

    public Health verdictHealth() {
        String v = verdict();
        if (v.equals("All healthy")) {
            return Health.OK;
        }
        if (v.startsWith("Local") || v.startsWith("ISP")) {
            return Health.DOWN;
        }
        return v.startsWith("DNS") ? Health.DEGRADED : Health.UNKNOWN;
    }

    public List<StatusLine> statusLines() {
        ProbeRound round = monitor.latestRound();
        if (round == null) {
            return List.of(new StatusLine("Status", monitor.isRunning() ? "Waiting for the first round…"
                    : "Press Start to begin monitoring", Health.UNKNOWN));
        }
        MonitorConfig cfg = monitor.config();
        List<StatusLine> lines = new ArrayList<>();
        ProbeRound.TargetSample gw = round.gateway();
        if (gw == null) {
            lines.add(new StatusLine("Local gateway", "Not detected (set gateway= in monitor.properties)", Health.UNKNOWN));
        } else {
            lines.add(targetLine("Local gateway " + gw.target(), gw, cfg, true));
        }
        for (ProbeRound.TargetSample t : round.targets()) {
            lines.add(targetLine(t.target(), t, cfg, false));
        }
        Map<String, List<ProbeRound.DnsSample>> byResolver = new LinkedHashMap<>();
        for (ProbeRound.DnsSample d : round.dns()) {
            byResolver.computeIfAbsent(d.resolver(), k -> new ArrayList<>()).add(d);
        }
        byResolver.forEach((resolver, samples) -> {
            List<ProbeRound.DnsSample> ok = samples.stream().filter(ProbeRound.DnsSample::ok).toList();
            String name = "DNS " + (MonitorConfig.SYSTEM_RESOLVER.equalsIgnoreCase(resolver) ? "system resolver" : resolver);
            if (ok.isEmpty()) {
                lines.add(new StatusLine(name, "No answer", Health.DOWN));
            } else {
                double avg = ok.stream().mapToDouble(ProbeRound.DnsSample::ms).average().orElse(Double.NaN);
                lines.add(new StatusLine(name, ms(avg) + (ok.size() < samples.size() ? ", some lookups failed" : ""),
                        ok.size() < samples.size() ? Health.DEGRADED : Health.OK));
            }
        });
        ProbeRound.HttpsSample https = round.https();
        if (https != null) {
            lines.add(https.ok()
                    ? new StatusLine("HTTPS", "connect " + ms(https.connectMs()) + ", TLS " + ms(https.tlsMs())
                            + ", first byte " + ms(https.firstByteMs()), Health.OK)
                    : new StatusLine("HTTPS", "Failed", Health.DOWN));
        }
        return lines;
    }

    private static StatusLine targetLine(String label, ProbeRound.TargetSample t, MonitorConfig cfg, boolean gateway) {
        if (t.icmpAllLost()) {
            if (!Double.isNaN(t.tcpMs())) {
                return new StatusLine(label, "ICMP filtered; TCP connect " + ms(t.tcpMs()), Health.OK);
            }
            return new StatusLine(label, "No reply", Health.DOWN);
        }
        String value = ms(t.avgMs()) + ", " + String.format(Locale.ROOT, "%.0f%% loss", t.lossPct())
                + ", jitter " + ms(t.jitterMs());
        boolean degraded = t.lossPct() > cfg.lossPct() || t.jitterMs() > cfg.jitterMs()
                || (gateway && t.avgMs() > cfg.lanRttMs());
        return new StatusLine(label, value, degraded ? Health.DEGRADED : Health.OK);
    }

    /** The open events, newest last, one line each. */
    public List<String> eventRows() {
        List<String> rows = new ArrayList<>();
        for (MonitorEvent e : monitor.openEvents()) {
            rows.add("Since " + TIME.format(e.startedAt().atZone(clock.getZone())) + " ("
                    + IspReportGenerator.dur(e.duration(clock.instant())) + "): "
                    + IspReportGenerator.label(e.kind()) + ", " + IspReportGenerator.side(e.scope()) + ", "
                    + e.target() + ": " + e.detail());
        }
        return rows;
    }

    /** Runs the speed test on the calling thread (tens of seconds): call it off the UI thread. */
    public UserMessage runSpeedTest() {
        MonitorConfig cfg = monitor.config();
        try {
            SpeedTester.SpeedResult r = monitor.runSpeedTest();
            String summary = String.format(Locale.ROOT, "Download %.1f Mbps, upload %.1f Mbps; latency %s idle, %s loaded",
                    r.downMbps(), r.upMbps(), ms(r.unloadedMs()), ms(r.loadedMs()));
            lastSpeed = TIME.format(r.ts().atZone(clock.getZone())) + ": " + summary;
            boolean below = (cfg.subscribedDownMbps() > 0 && r.downMbps() < cfg.subscribedDownMbps() * cfg.speedMinFraction())
                    || (cfg.subscribedUpMbps() > 0 && r.upMbps() < cfg.subscribedUpMbps() * cfg.speedMinFraction());
            return new UserMessage(below ? Level.WARNING : Level.SUCCESS, "Speed test complete", summary + ".",
                    below ? "Below the subscribed speed; recorded for the ISP report."
                            : cfg.hasSpeedSla() ? "Within the subscribed speed." : "Set subscribed_down_mbps / "
                            + "subscribed_up_mbps in monitor.properties to check against your plan.", "");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new UserMessage(Level.INFO, "Speed test cancelled", "The speed test was cancelled.", "", "");
        } catch (IOException e) {
            return new UserMessage(Level.WARNING, "Speed test couldn't finish",
                    "The test server could not be reached, or the transfer stopped.",
                    "Check the internet connection and try again.", e.getClass().getSimpleName());
        } catch (SQLException e) {
            return databaseError(e);
        } catch (RuntimeException e) {
            return UserMessages.fromException(UserMessages.Operation.EXPORT, e);
        }
    }

    public String lastSpeedText() {
        return lastSpeed;
    }

    /** Writes the ISP evidence report for {@code window}; call it off the UI thread. */
    public ReportOutcome generateReport(ReportWindow window) {
        try {
            Path file = monitor.generateReport(window.duration());
            return new ReportOutcome(new UserMessage(Level.SUCCESS, "Report saved", file.toString(),
                    "Markdown: open it in any text or Markdown viewer.", ""), file);
        } catch (SQLException e) {
            return new ReportOutcome(databaseError(e), null);
        } catch (IOException e) {
            return new ReportOutcome(new UserMessage(Level.ERROR, "Couldn't write the report",
                    "The report file could not be written.",
                    "Check that " + monitor.config().reportsDir() + " is writable and has free space.",
                    e.getClass().getSimpleName()), null);
        } catch (RuntimeException e) {
            return new ReportOutcome(UserMessages.fromException(UserMessages.Operation.EXPORT, e), null);
        }
    }

    private UserMessage databaseError(SQLException e) {
        return new UserMessage(Level.ERROR, "Monitor database error", "The monitor's database could not be used.",
                "Check that " + monitor.config().dbFile().toAbsolutePath().getParent() + " is writable and has free space.",
                e.getClass().getSimpleName());
    }

    private static String ms(double v) {
        return Double.isNaN(v) ? "–" : String.format(Locale.ROOT, "%.1f ms", v);
    }
}
