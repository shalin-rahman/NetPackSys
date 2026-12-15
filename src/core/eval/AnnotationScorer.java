package core.eval;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Scores a filled-in {@code annotation_sample.csv} (see {@link AnnotationExport}) per condition:
 * each annotator's supported / unsupported / contradicted share of claims (the A/B counterparts of
 * condition C's automatic metrics), {@code fact_interp_accuracy} pooled over both annotators, the
 * share of claims flagged insufficient-evidence, and Cohen's kappa between the two annotators for the
 * claim label and for the fact-vs-interpretation call. Rows where either annotator label is blank are
 * skipped, so a partly annotated file can be scored as work progresses.
 *
 * <p>Args: [input, default eval/grounded-answer/results/annotation_sample.csv]
 * [output, default annotation_metrics.csv next to the input].
 */
public final class AnnotationScorer {

    private AnnotationScorer() {
    }

    public static void main(String[] args) throws IOException {
        Path in = Path.of(args.length > 0 ? args[0] : "eval/grounded-answer/results/annotation_sample.csv");
        Path out = args.length > 1 ? Path.of(args[1]) : in.resolveSibling("annotation_metrics.csv");
        Map<String, Map<String, Double>> metrics = score(parseCsv(Files.readString(in, StandardCharsets.UTF_8)));
        StringBuilder sb = new StringBuilder("condition,metric,value\n");
        metrics.forEach((cond, m) -> m.forEach((k, v) ->
                sb.append(cond).append(',').append(k).append(',')
                        .append(String.format(Locale.ROOT, "%.4f", v)).append('\n')));
        Files.writeString(out, sb.toString(), StandardCharsets.UTF_8);
        System.out.println("Wrote " + out + " (" + metrics.size() + " condition(s) with annotated claims)");
    }

    /** Metrics keyed by condition, in first-seen order; conditions with no annotated rows are omitted. */
    public static Map<String, Map<String, Double>> score(List<Map<String, String>> rows) {
        Map<String, List<Map<String, String>>> byCond = new LinkedHashMap<>();
        for (Map<String, String> r : rows) {
            String l1 = norm(r.get("annotator1_label"));
            String l2 = norm(r.get("annotator2_label"));
            if (l1.isEmpty() || l2.isEmpty()) {
                continue;
            }
            byCond.computeIfAbsent(r.get("condition"), k -> new ArrayList<>()).add(r);
        }
        Map<String, Map<String, Double>> result = new LinkedHashMap<>();
        byCond.forEach((cond, rs) -> {
            List<String> a1 = rs.stream().map(r -> norm(r.get("annotator1_label"))).toList();
            List<String> a2 = rs.stream().map(r -> norm(r.get("annotator2_label"))).toList();
            List<String> f1 = rs.stream().map(r -> norm(r.get("annotator1_fact_interp_correct"))).toList();
            List<String> f2 = rs.stream().map(r -> norm(r.get("annotator2_fact_interp_correct"))).toList();
            double n = rs.size();
            Map<String, Double> m = new LinkedHashMap<>();
            m.put("annotated_claims", n);
            m.put("a1_supported_claim_pct", share(a1, "supported"));
            m.put("a1_unsupported_claim_pct", share(a1, "unsupported"));
            m.put("a1_contradiction_rate", share(a1, "contradicted"));
            m.put("a2_supported_claim_pct", share(a2, "supported"));
            m.put("a2_unsupported_claim_pct", share(a2, "unsupported"));
            m.put("a2_contradiction_rate", share(a2, "contradicted"));
            long yes = f1.stream().filter("yes"::equals).count() + f2.stream().filter("yes"::equals).count();
            long calls = f1.stream().filter(s -> !s.isEmpty()).count() + f2.stream().filter(s -> !s.isEmpty()).count();
            m.put("fact_interp_accuracy", GroundedAnswerMetrics.factInterpAccuracy(yes, calls));
            m.put("insufficient_flag_rate",
                    rs.stream().filter(r -> "yes".equals(norm(r.get("insufficient_evidence_flag")))).count() / n);
            m.put("cohen_kappa_label", GroundedAnswerMetrics.cohenKappa(a1, a2));
            m.put("cohen_kappa_fact_interp", GroundedAnswerMetrics.cohenKappa(f1, f2));
            result.put(cond, m);
        });
        return result;
    }

    private static double share(List<String> labels, String label) {
        return labels.isEmpty() ? 0.0 : (double) labels.stream().filter(label::equals).count() / labels.size();
    }

    private static String norm(String s) {
        return s == null ? "" : s.trim().toLowerCase(Locale.ROOT);
    }

    /** Minimal RFC 4180 reader: quoted fields may contain commas, doubled quotes and newlines. */
    public static List<Map<String, String>> parseCsv(String text) {
        List<List<String>> records = new ArrayList<>();
        List<String> rec = new ArrayList<>();
        StringBuilder field = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"' && i + 1 < text.length() && text.charAt(i + 1) == '"') {
                    field.append('"');
                    i++;
                } else if (c == '"') {
                    quoted = false;
                } else {
                    field.append(c);
                }
            } else if (c == '"') {
                quoted = true;
            } else if (c == ',') {
                rec.add(field.toString());
                field.setLength(0);
            } else if (c == '\n' || c == '\r') {
                if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                    i++;
                }
                rec.add(field.toString());
                field.setLength(0);
                records.add(rec);
                rec = new ArrayList<>();
            } else {
                field.append(c);
            }
        }
        if (field.length() > 0 || !rec.isEmpty()) {
            rec.add(field.toString());
            records.add(rec);
        }
        List<Map<String, String>> rows = new ArrayList<>();
        if (records.isEmpty()) {
            return rows;
        }
        List<String> header = records.get(0);
        for (List<String> r : records.subList(1, records.size())) {
            if (r.size() == 1 && r.get(0).isEmpty()) {
                continue;
            }
            Map<String, String> row = new LinkedHashMap<>();
            for (int i = 0; i < header.size(); i++) {
                row.put(header.get(i).replace("﻿", ""), i < r.size() ? r.get(i) : "");
            }
            rows.add(row);
        }
        return rows;
    }
}
