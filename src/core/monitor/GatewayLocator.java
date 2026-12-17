package core.monitor;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * T26: finds the default IPv4 gateway (the local router) from the routing table: {@code route print} on Windows,
 * {@code route -n get default} on macOS, {@code ip route show default} elsewhere. An explicit {@code gateway} setting
 * wins over the lookup.
 */
public final class GatewayLocator {

    static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final String IPV4 = "(\\d{1,3}(?:\\.\\d{1,3}){3})";
    /** Windows: {@code 0.0.0.0  0.0.0.0  <gateway>  <interface>  <metric>}; "On-link" rows have no gateway. */
    private static final Pattern WINDOWS_ROW =
            Pattern.compile("^\\s*0\\.0\\.0\\.0\\s+0\\.0\\.0\\.0\\s+" + IPV4 + "\\s+\\S+\\s+(\\d+)\\s*$");
    private static final Pattern LINUX_ROW = Pattern.compile("^\\s*default\\s+via\\s+" + IPV4 + "(?:.*\\smetric\\s+(\\d+))?");
    private static final Pattern MAC_ROW = Pattern.compile("^\\s*gateway:\\s*" + IPV4);

    private final CommandRunner runner;

    public GatewayLocator(CommandRunner runner) {
        this.runner = runner;
    }

    /** The configured gateway unless it is {@code auto}; otherwise the routing table's default gateway, if any. */
    public Optional<String> locate(String configured) {
        if (configured != null && !configured.isBlank() && !MonitorConfig.AUTO.equalsIgnoreCase(configured.strip())) {
            return Optional.of(configured.strip());
        }
        if (CommandRunner.isWindows()) {
            return parseWindows(runner.run(List.of("route", "print", "-4", "0.0.0.0"), TIMEOUT));
        }
        if (CommandRunner.isMac()) {
            return parseMac(runner.run(List.of("route", "-n", "get", "default"), TIMEOUT));
        }
        return parseLinux(runner.run(List.of("ip", "route", "show", "default"), TIMEOUT));
    }

    /** The default route with the lowest metric. */
    static Optional<String> parseWindows(String output) {
        return lowestMetric(output, WINDOWS_ROW);
    }

    static Optional<String> parseLinux(String output) {
        return lowestMetric(output, LINUX_ROW);
    }

    static Optional<String> parseMac(String output) {
        for (String line : output.split("\\R")) {
            Matcher m = MAC_ROW.matcher(line);
            if (m.find() && validIpv4(m.group(1))) {
                return Optional.of(m.group(1));
            }
        }
        return Optional.empty();
    }

    private static Optional<String> lowestMetric(String output, Pattern row) {
        String best = null;
        long bestMetric = Long.MAX_VALUE;
        for (String line : output.split("\\R")) {
            Matcher m = row.matcher(line);
            if (!m.find() || !validIpv4(m.group(1)) || m.group(1).equals("0.0.0.0")) {
                continue;
            }
            long metric = m.group(2) == null ? 0 : Long.parseLong(m.group(2));
            if (metric < bestMetric) {
                best = m.group(1);
                bestMetric = metric;
            }
        }
        return Optional.ofNullable(best);
    }

    static boolean validIpv4(String s) {
        String[] parts = s.split("\\.");
        if (parts.length != 4) {
            return false;
        }
        for (String p : parts) {
            if (p.isEmpty() || p.length() > 3 || Integer.parseInt(p) > 255) {
                return false;
            }
        }
        return true;
    }
}
