package core.monitor;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * T26: parses {@code tracert -d} (Windows) and {@code traceroute -n} (Linux/macOS) output into hops. Header, footer
 * and localized "request timed out" text are ignored; a hop with no reply has a null {@code ip}.
 */
public final class TracerouteParser {

    /** One traceroute hop; {@code ip} is null when the hop did not answer. */
    public record Hop(int number, String ip) {
    }

    private static final Pattern HOP_LINE = Pattern.compile("^\\s*(\\d{1,2})\\s+(.*)$");
    private static final Pattern IPV4 = Pattern.compile("(?<![\\d.])(\\d{1,3}(?:\\.\\d{1,3}){3})(?![\\d.])");

    private TracerouteParser() {
    }

    public static List<Hop> parse(String output) {
        List<Hop> hops = new ArrayList<>();
        for (String line : output.split("\\R")) {
            Matcher hop = HOP_LINE.matcher(line);
            if (!hop.matches()) {
                continue;
            }
            int number = Integer.parseInt(hop.group(1));
            if (number < 1 || (!hops.isEmpty() && number <= hops.get(hops.size() - 1).number())) {
                continue;   // not a hop row (or a repeat): hops are strictly increasing
            }
            Matcher ip = IPV4.matcher(hop.group(2));
            String address = null;
            while (ip.find()) {
                if (GatewayLocator.validIpv4(ip.group(1))) {
                    address = ip.group(1);
                    break;
                }
            }
            hops.add(new Hop(number, address));
        }
        return hops;
    }

    /** The command for this OS: numeric output, one probe per hop where supported, short waits. */
    static List<String> command(String target, int maxHops) {
        if (CommandRunner.isWindows()) {
            return List.of("tracert", "-d", "-h", String.valueOf(maxHops), "-w", "800", target);
        }
        return List.of("traceroute", "-n", "-q", "1", "-w", "1", "-m", String.valueOf(maxHops), target);
    }
}
