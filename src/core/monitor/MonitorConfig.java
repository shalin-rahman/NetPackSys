package core.monitor;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * T26: network monitor settings. Each one is resolved, first non-blank wins, from the env var {@code NPS_MON_<KEY>}
 * (key upper-cased), then the optional {@code monitor.properties}, then the default. A bad value never throws: it
 * falls back to the default and adds a line to {@link #warnings()}. See {@code monitor.properties.example}.
 */
public record MonitorConfig(String gateway, List<String> targets, String regionalTarget, List<Integer> tcpPorts,
                            int intervalSeconds, int pingsPerRound, int timeoutMs,
                            List<String> dnsNames, List<String> dnsResolvers, String httpsUrl,
                            double lossPct, double jitterMs, double latencySpikeFactor, double latencySpikeMinMs,
                            double lanRttMs, int dnsTimeoutMs,
                            double subscribedDownMbps, double subscribedUpMbps, double speedMinFraction,
                            String speedDownUrl, String speedUpUrl, long speedDownBytes, long speedUpBytes,
                            int retentionDays, Path dbFile, Path reportsDir,
                            int traceCooldownMinutes, int traceMaxHops, List<String> warnings) {

    /** {@code gateway} value meaning "find it from the routing table". */
    public static final String AUTO = "auto";
    /** {@code dns_resolvers} entry meaning the operating system's own resolver. */
    public static final String SYSTEM_RESOLVER = "system";
    static final String FILE_NAME = "monitor.properties";
    static final int MIN_INTERVAL_SECONDS = 15;

    public MonitorConfig {
        targets = List.copyOf(targets);
        tcpPorts = List.copyOf(tcpPorts);
        dnsNames = List.copyOf(dnsNames);
        dnsResolvers = List.copyOf(dnsResolvers);
        warnings = List.copyOf(warnings);
    }

    /** The external targets probed each round: {@code targets} plus the regional one, when set. */
    public List<String> externalTargets() {
        List<String> all = new ArrayList<>(targets);
        if (!regionalTarget.isEmpty() && !all.contains(regionalTarget)) {
            all.add(regionalTarget);
        }
        return List.copyOf(all);
    }

    /** True when a subscribed download or upload speed is set, so speed tests are checked against it. */
    public boolean hasSpeedSla() {
        return subscribedDownMbps > 0 || subscribedUpMbps > 0;
    }

    /** Settings from the process env and the file {@link #locateFile} finds (if any). */
    public static MonitorConfig load() {
        Map<String, String> env = System.getenv();
        Path home = Path.of(System.getProperty("user.home", "."));
        Path file = locateFile(env, Path.of("").toAbsolutePath());
        Properties props = new Properties();
        List<String> warnings = new ArrayList<>();
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                props.load(reader);
            } catch (IOException | IllegalArgumentException e) {
                warnings.add("Could not read " + file.getFileName() + "; using defaults.");
            }
        }
        MonitorConfig cfg = resolve(env, props, home);
        if (warnings.isEmpty()) {
            return cfg;
        }
        warnings.addAll(cfg.warnings());
        return cfg.withWarnings(warnings);
    }

    /**
     * {@code NPS_MON_CONFIG} if set; otherwise the first existing of {@code workingDir/monitor.properties} and
     * {@code workingDir/../monitor.properties} (the repo root, when the viewer runs from {@code ui-fx}); otherwise
     * {@code workingDir/monitor.properties}. Same rule as {@code LlmConfig.locateFile}.
     */
    public static Path locateFile(Map<String, String> env, Path workingDir) {
        String explicit = env.get("NPS_MON_CONFIG");
        if (explicit != null && !explicit.isBlank()) {
            return Path.of(explicit.trim());
        }
        Path local = workingDir.resolve(FILE_NAME);
        if (Files.isRegularFile(local)) {
            return local;
        }
        Path repoRoot = workingDir.resolve("..").normalize().resolve(FILE_NAME);
        return Files.isRegularFile(repoRoot) ? repoRoot : local;
    }

    public static MonitorConfig resolve(Map<String, String> env, Properties file, Path home) {
        Settings r = new Settings(env, file);
        Path appDir = home.resolve(".netpacksys");
        return new MonitorConfig(
                r.text("gateway", AUTO),
                r.list("targets", "1.1.1.1,8.8.8.8,9.9.9.9"),
                r.text("regional_target", ""),
                r.ports("tcp_ports", "443,53"),
                r.integer("interval_seconds", 60, MIN_INTERVAL_SECONDS, 86_400),
                r.integer("pings_per_round", 5, 1, 50),
                r.integer("timeout_ms", 1000, 100, 10_000),
                r.list("dns_names", "example.com,cloudflare.com"),
                r.list("dns_resolvers", "1.1.1.1,8.8.8.8," + SYSTEM_RESOLVER),
                r.text("https_url", "https://www.cloudflare.com/cdn-cgi/trace"),
                r.decimal("loss_pct", 1.0, 0, 100),
                r.decimal("jitter_ms", 30, 0, 10_000),
                r.decimal("latency_spike_factor", 3.0, 1, 100),
                r.decimal("latency_spike_min_ms", 100, 0, 60_000),
                r.decimal("lan_rtt_ms", 20, 1, 10_000),
                r.integer("dns_timeout_ms", 2000, 100, 30_000),
                r.decimal("subscribed_down_mbps", 0, 0, 1_000_000),
                r.decimal("subscribed_up_mbps", 0, 0, 1_000_000),
                r.decimal("speed_min_fraction", 0.8, 0.01, 1),
                r.text("speed_down_url", "https://speed.cloudflare.com/__down?bytes="),
                r.text("speed_up_url", "https://speed.cloudflare.com/__up"),
                r.longValue("speed_down_bytes", 25_000_000L, 100_000L, 1_000_000_000L),
                r.longValue("speed_up_bytes", 10_000_000L, 100_000L, 1_000_000_000L),
                r.integer("retention_days", 30, 1, 3650),
                r.path("db", appDir.resolve("monitor.db"), home),
                r.path("reports_dir", appDir.resolve("reports"), home),
                r.integer("trace_cooldown_minutes", 15, 1, 1440),
                r.integer("trace_max_hops", 20, 1, 64),
                r.warnings);
    }

    MonitorConfig withWarnings(List<String> newWarnings) {
        return new MonitorConfig(gateway, targets, regionalTarget, tcpPorts, intervalSeconds, pingsPerRound, timeoutMs,
                dnsNames, dnsResolvers, httpsUrl, lossPct, jitterMs, latencySpikeFactor, latencySpikeMinMs, lanRttMs,
                dnsTimeoutMs, subscribedDownMbps, subscribedUpMbps, speedMinFraction, speedDownUrl, speedUpUrl,
                speedDownBytes, speedUpBytes, retentionDays, dbFile, reportsDir, traceCooldownMinutes, traceMaxHops,
                newWarnings);
    }

    /** Reads one key at a time from env then file, collecting a warning for each value it had to replace. */
    private static final class Settings {
        private final Map<String, String> env;
        private final Properties file;
        private final List<String> warnings = new ArrayList<>();

        Settings(Map<String, String> env, Properties file) {
            this.env = env;
            this.file = file;
        }

        private String raw(String key) {
            String fromEnv = env.get("NPS_MON_" + key.toUpperCase(Locale.ROOT));
            if (fromEnv != null && !fromEnv.isBlank()) {
                return fromEnv.trim();
            }
            String fromFile = file.getProperty(key);
            return fromFile == null || fromFile.isBlank() ? null : fromFile.trim();
        }

        String text(String key, String fallback) {
            String v = raw(key);
            return v == null ? fallback : v;
        }

        List<String> list(String key, String fallback) {
            List<String> out = split(text(key, fallback));
            if (out.isEmpty()) {
                warnings.add(key + " is empty; using " + fallback + ".");
                return split(fallback);
            }
            return out;
        }

        List<Integer> ports(String key, String fallback) {
            List<Integer> out = new ArrayList<>();
            for (String p : split(text(key, fallback))) {
                try {
                    int port = Integer.parseInt(p);
                    if (port >= 1 && port <= 65535) {
                        out.add(port);
                        continue;
                    }
                } catch (NumberFormatException e) {
                    // reported below
                }
                warnings.add(key + ": '" + p + "' is not a port number; ignored.");
            }
            if (out.isEmpty()) {
                return split(fallback).stream().map(Integer::parseInt).toList();
            }
            return out;
        }

        int integer(String key, int fallback, int min, int max) {
            return (int) longValue(key, fallback, min, max);
        }

        long longValue(String key, long fallback, long min, long max) {
            String v = raw(key);
            if (v == null) {
                return fallback;
            }
            try {
                long n = Long.parseLong(v);
                if (n >= min && n <= max) {
                    return n;
                }
            } catch (NumberFormatException e) {
                // reported below
            }
            warnings.add(key + " must be a whole number from " + min + " to " + max + "; using " + fallback + ".");
            return fallback;
        }

        double decimal(String key, double fallback, double min, double max) {
            String v = raw(key);
            if (v == null) {
                return fallback;
            }
            try {
                double d = Double.parseDouble(v);
                if (d >= min && d <= max) {
                    return d;
                }
            } catch (NumberFormatException e) {
                // reported below
            }
            warnings.add(key + " must be a number from " + fmt(min) + " to " + fmt(max) + "; using " + fmt(fallback) + ".");
            return fallback;
        }

        Path path(String key, Path fallback, Path home) {
            String v = raw(key);
            if (v == null) {
                return fallback;
            }
            if (v.startsWith("~/") || v.startsWith("~\\")) {
                return home.resolve(v.substring(2));
            }
            try {
                return Path.of(v);
            } catch (RuntimeException e) {
                warnings.add(key + " is not a valid path; using " + fallback + ".");
                return fallback;
            }
        }

        private static List<String> split(String csv) {
            List<String> out = new ArrayList<>();
            for (String s : csv.split(",")) {
                if (!s.isBlank()) {
                    out.add(s.trim());
                }
            }
            return out;
        }

        private static String fmt(double d) {
            return d == Math.rint(d) ? String.valueOf((long) d) : String.valueOf(d);
        }
    }
}
