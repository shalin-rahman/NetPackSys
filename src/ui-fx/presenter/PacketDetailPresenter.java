package presenter;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Parses a packet's raw tab-row block (as stored in {@code PacketRecord.rawContent}) into layers and delays. */
public final class PacketDetailPresenter {

    private static final Pattern LEADING_NUMBER = Pattern.compile("^\\s*(-?\\d+(?:\\.\\d+)?)");

    private PacketDetailPresenter() {
    }

    public record Layer(String name, List<Map.Entry<String, String>> fields) {
    }

    public record DelayBreakdown(double processingMs, double transmissionMs, double propagationMs,
                                  double queuingMs, double totalMs, String bottleneck) {
    }

    public static List<Layer> layers(String rawContent) {
        List<Layer> result = new ArrayList<>();
        if (rawContent == null || rawContent.isBlank()) {
            return result;
        }
        for (String line : rawContent.split("\n")) {
            String trimmed = line.trim();
            if (trimmed.isEmpty() || trimmed.equals("----")) {
                continue;
            }
            String[] parts = trimmed.split("\t");
            String name = parts[0];
            List<Map.Entry<String, String>> fields = new ArrayList<>();
            for (int i = 1; i < parts.length; i++) {
                String token = parts[i];
                if (token.isEmpty()) {
                    continue;
                }
                int eq = token.indexOf('=');
                if (eq < 0) {
                    fields.add(new AbstractMap.SimpleImmutableEntry<>(token, ""));
                } else {
                    fields.add(new AbstractMap.SimpleImmutableEntry<>(token.substring(0, eq), token.substring(eq + 1)));
                }
            }
            result.add(new Layer(name, fields));
        }
        return result;
    }

    public static DelayBreakdown delays(String rawContent) {
        double processing = 0;
        double transmission = 0;
        double propagation = 0;
        double queuing = 0;
        Double totalFromSummary = null;

        for (Layer layer : layers(rawContent)) {
            for (Map.Entry<String, String> field : layer.fields()) {
                switch (field.getKey()) {
                    case "ProcessingDelay" -> processing += parseMs(field.getValue());
                    case "TransmissionDelay" -> transmission += parseMs(field.getValue());
                    case "PropagationDelay" -> propagation += parseMs(field.getValue());
                    case "QueuingDelay" -> queuing += parseMs(field.getValue());
                    case "TotalNodalDelay" -> totalFromSummary = parseMs(field.getValue());
                    default -> {
                        // not a delay field
                    }
                }
            }
        }

        double sum = processing + transmission + propagation + queuing;
        double total = totalFromSummary != null ? totalFromSummary : sum;
        String bottleneck = bottleneckOf(processing, transmission, propagation, queuing);
        return new DelayBreakdown(processing, transmission, propagation, queuing, total, bottleneck);
    }

    private static String bottleneckOf(double processing, double transmission, double propagation, double queuing) {
        double max = Math.max(Math.max(processing, transmission), Math.max(propagation, queuing));
        if (max <= 0) {
            return "none";
        }
        if (max == processing) {
            return "Processing";
        }
        if (max == transmission) {
            return "Transmission";
        }
        if (max == propagation) {
            return "Propagation";
        }
        return "Queuing";
    }

    private static double parseMs(String raw) {
        if (raw == null) {
            return 0;
        }
        String normalized = raw.trim().replace(',', '.');
        Matcher m = LEADING_NUMBER.matcher(normalized);
        if (!m.find()) {
            return 0;
        }
        try {
            return Double.parseDouble(m.group(1));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
