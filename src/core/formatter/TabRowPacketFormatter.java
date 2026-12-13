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
        return name + "\t" + fields.entrySet().stream()
                .map(x -> x.getKey() + "=" + x.getValue())
                .collect(Collectors.joining("\t"));
    }
}
