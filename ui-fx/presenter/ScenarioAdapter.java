package presenter;

import core.eval.ScenarioDatasets;
import core.evidence.PacketEvidence;
import model.PacketRecord;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Turns core's seeded {@link ScenarioDatasets} into viewer rows, so a demo can be shown without a capture (T13d). */
public final class ScenarioAdapter {

    /** Fixed seed, so a demo always looks the same. */
    public static final long SEED = 42;

    private static final List<String> NAMES = List.of("baseline", "portScan22", "dnsBurst", "slowTls");

    private ScenarioAdapter() {
    }

    public static List<String> names() {
        return NAMES;
    }

    /** The evidence-session capture id for a demo; every row from {@link #rows} carries it. */
    public static String captureId(String name) {
        return "demo:" + name;
    }

    /**
     * The scenario's rows, re-stamped with {@link #captureId}: the dataset's own id ({@code portScan22-42}) differs,
     * and queries filter on the session's capture id, so without this every Statistics/Ask query found no rows.
     */
    public static List<PacketEvidence> rows(String name, long seed) {
        ScenarioDatasets.Scenario scenario = switch (name == null ? "" : name) {
            case "baseline" -> ScenarioDatasets.baseline(seed);
            case "portScan22" -> ScenarioDatasets.portScan22(seed);
            case "dnsBurst" -> ScenarioDatasets.dnsBurst(seed);
            case "slowTls" -> ScenarioDatasets.slowTls(seed);
            default -> throw new IllegalArgumentException("Unknown demo scenario: " + name);
        };
        String id = captureId(name);
        return scenario.rows().stream()
                .map(r -> new PacketEvidence(id, r.frameNo(), r.ts(), r.srcIp(), r.dstIp(), r.srcPort(), r.dstPort(),
                        r.transport(), r.appProto(), r.length(), r.totalDelayMs(), r.info(), r.appFields()))
                .toList();
    }

    public static PacketRecord toRecord(PacketEvidence e) {
        String protocol = e.appProto() != null && !e.appProto().equals("UNKNOWN") ? e.appProto() : e.transport();
        String totalDelay = e.totalDelayMs() == null ? "" : formatMs(e.totalDelayMs());
        return new PacketRecord(e.frameNo(), e.ts().toString(), e.srcIp(), e.dstIp(), e.srcPort(), e.dstPort(),
                protocol, String.valueOf(e.length()), e.info() == null ? "" : e.info(), totalDelay, rawBlock(e));
    }

    private static String rawBlock(PacketEvidence e) {
        StringBuilder sb = new StringBuilder();
        line(sb, "FRAME", "FrameNo", String.valueOf(e.frameNo()), "Timestamp", e.ts().toString(),
                "Len", String.valueOf(e.length()));
        line(sb, "NETWORK", "SrcIP", e.srcIp(), "DstIP", e.dstIp());
        if (e.srcPort() != null || e.dstPort() != null) {
            line(sb, "TRANSPORT", "SrcPort", str(e.srcPort()), "DstPort", str(e.dstPort()), "Proto", e.transport());
        }
        if (e.appProto() != null) {
            sb.append("APP");
            field(sb, "AppProto", e.appProto());
            Map<String, String> fields = e.appFields() == null ? Map.of() : e.appFields();
            fields.entrySet().stream()
                    .filter(f -> !f.getKey().equals("AppProto"))
                    .sorted(Map.Entry.comparingByKey())
                    .forEach(f -> field(sb, f.getKey(), f.getValue()));
            sb.append('\n');
        }
        if (e.totalDelayMs() != null) {
            line(sb, "DELAY_SUMMARY", "TotalNodalDelay", formatMs(e.totalDelayMs()));
        }
        return sb.append("----").toString();
    }

    private static void line(StringBuilder sb, String layer, String... keyValues) {
        sb.append(layer);
        for (int i = 0; i < keyValues.length; i += 2) {
            field(sb, keyValues[i], keyValues[i + 1]);
        }
        sb.append('\n');
    }

    /** Appends {@code \tkey=value}; a missing value is left out, never written as "null". */
    private static void field(StringBuilder sb, String key, String value) {
        if (value == null) {
            return;
        }
        sb.append('\t').append(key).append('=').append(value.replaceAll("[\\t\\r\\n]", " "));
    }

    private static String str(Integer i) {
        return i == null ? null : String.valueOf(i);
    }

    private static String formatMs(double ms) {
        return String.format(Locale.ROOT, "%.6f ms", ms);
    }
}
