package presenter;

import core.security.AlertType;
import model.PacketRecord;

import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Pure formatting and filter helpers for the viewer; no JavaFX types. */
public final class ViewFormat {

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*(-?\\d+(?:\\.\\d+)?)");
    private static final Pattern TRANSPORT_PROTO = Pattern.compile("(?m)^\\s*TRANSPORT\\t(?:.*\\t)?Proto=(TCP|UDP)\\b");
    private static final String FORMULA_START = "=+-@\t\r";
    /** Signed numbers and relative times ("+0.001200 s") are safe and stay as they are. */
    private static final Pattern PLAIN_NUMBER = Pattern.compile("[+-]?\\d+(?:\\.\\d+)?(?: s)?");

    private ViewFormat() {
    }

    public static Comparator<String> numericComparator() {
        return Comparator.comparing(ViewFormat::leadingNumberOrMax);
    }

    private static Double leadingNumberOrMax(String s) {
        Double n = leadingNumber(s);
        return n == null ? Double.MAX_VALUE : n;
    }

    private static Double leadingNumber(String s) {
        if (s == null) {
            return null;
        }
        Matcher m = LEADING_NUMBER.matcher(s);
        if (!m.find()) {
            return null;
        }
        try {
            return Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static boolean matches(PacketRecord r, String query) {
        if (query == null || query.isBlank()) {
            return true;
        }
        String haystack = (r.frameNo() + " " + safe(r.srcIp()) + " " + safe(r.dstIp())
                + " " + safePort(r.srcPort()) + " " + safePort(r.dstPort())
                + " " + safe(r.protocol()) + " " + transport(r) + " " + safe(r.info())).toLowerCase(Locale.ROOT);
        for (String term : query.trim().toLowerCase(Locale.ROOT).split("\\s+")) {
            if (!haystack.contains(term)) {
                return false;
            }
        }
        return true;
    }

    /**
     * TCP/UDP from the row's TRANSPORT line ("" if none). The Protocol column holds the application protocol, so
     * without this a Statistics drill-down on TCP or UDP would match no packet.
     */
    private static String transport(PacketRecord r) {
        Matcher m = TRANSPORT_PROTO.matcher(safe(r.rawContent()));
        return m.find() ? m.group(1) : "";
    }

    private static String safe(String s) {
        return s == null ? "" : s;
    }

    private static String safePort(Integer port) {
        return port == null ? "" : String.valueOf(port);
    }

    public static String protocolStyleClass(String protocol) {
        if (protocol == null) {
            return "proto-other";
        }
        return switch (protocol.trim().toUpperCase(Locale.ROOT)) {
            case "TCP" -> "proto-tcp";
            case "UDP" -> "proto-udp";
            case "DNS" -> "proto-dns";
            case "HTTP" -> "proto-http";
            case "TLS" -> "proto-tls";
            default -> "proto-other";
        };
    }

    public static String statusLine(String fileName, int shown, int total, String firstTs, String lastTs) {
        if (total == 0) {
            return fileName + " · no packets";
        }
        StringBuilder sb = new StringBuilder(fileName).append(" · ").append(total).append(" packets");
        if (shown < total) {
            sb.append(" (showing ").append(shown).append(")");
        }
        if (firstTs != null) {
            sb.append(" · ").append(firstTs).append(" → ").append(lastTs);
        }
        return sb.toString();
    }

    public static String humanize(AlertType t) {
        return switch (t) {
            case PORT_SCAN -> "Port scan";
            case SUSPICIOUS_TRAFFIC -> "Suspicious traffic";
        };
    }

    public static String percent(double confidence) {
        return Math.round(confidence * 100) + "%";
    }

    public static String toCsv(List<String> header, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append(csvLine(header));
        for (List<String> row : rows) {
            sb.append(csvLine(row));
        }
        return sb.toString();
    }

    private static String csvLine(List<String> fields) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(csvField(fields.get(i)));
        }
        sb.append("\r\n");
        return sb.toString();
    }

    private static String csvField(String field) {
        String f = field == null ? "" : field;
        if (!f.isEmpty() && FORMULA_START.indexOf(f.charAt(0)) >= 0 && !PLAIN_NUMBER.matcher(f).matches()) {
            // Info, Source and Observed Fact come from packet payloads; a leading quote stops a spreadsheet
            // from running them as a formula.
            f = "'" + f;
        }
        if (f.contains(",") || f.contains("\"") || f.contains("\r") || f.contains("\n")) {
            return "\"" + f.replace("\"", "\"\"") + "\"";
        }
        return f;
    }

    public static String relativeTime(String ts, String firstTs) {
        try {
            Instant t = Instant.parse(ts);
            Instant first = Instant.parse(firstTs);
            double seconds = Duration.between(first, t).toNanos() / 1_000_000_000.0;
            return String.format(Locale.ROOT, "+%.6f s", seconds);
        } catch (Exception e) {
            return ts;
        }
    }

    public static String protocolsCsv(Set<String> checked) {
        if (checked == null || checked.isEmpty() || checked.contains("ALL")) {
            return "ALL";
        }
        return String.join(",", new TreeSet<>(checked));
    }

    public static long motionMillis(long ms, boolean animationsOn) {
        return animationsOn ? Math.max(ms, 0) : 0;
    }
}
