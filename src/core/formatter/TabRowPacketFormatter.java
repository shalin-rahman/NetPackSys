package core.formatter;

import core.PacketContext;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Writes one block per packet: one tab-separated row per layer, then DELAY_SUMMARY, then "----".
 * The ui-fx TableLogProcessor parses this format; keep the two in step.
 */
public final class TabRowPacketFormatter implements PacketFormatter {
    private static final String DELAY_SUMMARY = "DELAY_SUMMARY";

    @Override
    public List<String> format(PacketContext ctx) {
        List<String> rows = new ArrayList<>();

        for (Map.Entry<String, Map<String, String>> e : ctx.layers().entrySet()) {
            if (DELAY_SUMMARY.equals(e.getKey())) continue;
            rows.add(row(e.getKey(), e.getValue()));
        }

        Map<String, String> delaySummary = ctx.layers().get(DELAY_SUMMARY);
        if (delaySummary != null) {
            rows.add(row(DELAY_SUMMARY, delaySummary));
        }

        rows.add("----");
        return rows;
    }

    private static String row(String name, Map<String, String> fields) {
        return clean(name) + "\t" + fields.entrySet().stream()
                .map(x -> clean(x.getKey()) + "=" + clean(x.getValue()))
                .collect(Collectors.joining("\t"));
    }

    /**
     * Replaces control characters (tab, CR, LF and the rest) with '?'. Values such as DNS names, SNI and HTTP
     * lines come from packet payloads; unescaped, a crafted packet could add fields or forge whole blocks.
     */
    static String clean(String s) {
        if (s == null) {
            return "null";
        }
        StringBuilder sb = null;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < 0x20 || c == 0x7f) {
                if (sb == null) {
                    sb = new StringBuilder(s);
                }
                sb.setCharAt(i, '?');
            }
        }
        return sb == null ? s : sb.toString();
    }
}
