package core.eval;

import core.eval.GroundedAnswerEvaluator.EvidenceMode;
import core.eval.GroundedAnswerEvaluator.RunRow;
import core.llm.grounding.Claim;
import core.llm.grounding.Condition;
import core.llm.grounding.GroundedAnswer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Picks a fixed-seed random sample of (case, condition) answers and splits each into claims for
 * manual annotation: every condition's parsed {@code GroundedAnswer} claims are used as-is; an answer
 * that failed to parse falls back to its raw text split into sentences. Only the first repetition of each
 * sampled (case, condition) pair is used, since annotation judges answer quality, not the repeated-run variance.
 */
public final class AnnotationExport {

    private AnnotationExport() {
    }

    public static final List<String> CSV_HEADER = List.of("case_id", "scenario", "condition", "repetition",
            "claim_text", "annotator1_label", "annotator2_label", "annotator1_fact_interp_correct",
            "annotator2_fact_interp_correct", "insufficient_evidence_flag", "evidence_mode");

    public record Row(String caseId, String scenario, Condition condition, int repetition, String claimText) {
    }

    public static List<Row> sample(List<RunRow> runs, long seed, double fraction) {
        Map<String, RunRow> firstRepByKey = new LinkedHashMap<>();
        for (RunRow r : runs) {
            if (r.repetition() != 0) {
                continue;
            }
            firstRepByKey.put(r.caseItem().id() + "|" + r.condition(), r);
        }

        List<String> keys = new ArrayList<>(firstRepByKey.keySet());
        Collections.shuffle(keys, new Random(seed));
        int sampleSize = (int) Math.round(fraction * keys.size());
        Set<String> selected = new LinkedHashSet<>(keys.subList(0, Math.min(sampleSize, keys.size())));

        List<Row> rows = new ArrayList<>();
        for (RunRow r : runs) {
            if (r.repetition() != 0 || !selected.contains(r.caseItem().id() + "|" + r.condition())) {
                continue;
            }
            for (String claimText : splitClaims(r)) {
                rows.add(new Row(r.caseItem().id(), r.caseItem().scenario(), r.condition(), r.repetition(), claimText));
            }
        }
        return rows;
    }

    private static List<String> splitClaims(RunRow r) {
        GroundedAnswer answer = r.outcome().answer();
        if (answer != null && !answer.parseError() && !answer.claims().isEmpty()) {
            return answer.claims().stream().map(Claim::text).toList();
        }
        String text = r.outcome().rawLlmOutput();
        if (text == null || text.isBlank()) {
            return List.of();
        }
        List<String> sentences = new ArrayList<>();
        for (String s : text.strip().split("(?<=[.!?])\\s+")) {
            if (!s.isBlank()) {
                sentences.add(s.strip());
            }
        }
        return sentences;
    }

    public static void writeCsv(List<Row> rows, EvidenceMode mode, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", CSV_HEADER)).append('\n');
        for (Row r : rows) {
            sb.append(csvEscape(r.caseId())).append(',')
                    .append(csvEscape(r.scenario())).append(',')
                    .append(r.condition()).append(',')
                    .append(r.repetition()).append(',')
                    .append(csvEscape(r.claimText())).append(',')
                    .append(",,,,,").append(mode).append('\n');
        }
        Files.writeString(csvFile, sb.toString(), StandardCharsets.UTF_8);
    }

    private static String csvEscape(String s) {
        if (s == null) {
            return "";
        }
        if (s.contains(",") || s.contains("\"") || s.contains("\n")) {
            return "\"" + s.replace("\"", "\"\"") + "\"";
        }
        return s;
    }
}
