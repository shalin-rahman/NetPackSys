package core.eval;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnnotationScorerTest {

    private static final String HEADER = String.join(",", AnnotationExport.CSV_HEADER);

    @Test
    void readsQuotedFieldsWithCommasQuotesAndNewlines() throws Exception {
        List<Map<String, String>> rows = AnnotationScorer.parseCsv(HEADER + "\n"
                + "c1,s,C_GROUNDED,0,\"a, \"\"quoted\"\"\nclaim\",supported,supported,yes,yes,no\n");
        assertEquals(1, rows.size());
        assertEquals("a, \"quoted\"\nclaim", rows.get(0).get("claim_text"));
        assertEquals("supported", rows.get(0).get("annotator1_label"));
    }

    @Test
    void scoresPerConditionAndSkipsUnlabelledRows() {
        List<Map<String, String>> rows = AnnotationScorer.parseCsv(HEADER + "\n"
                + "c1,s,A_UNGROUNDED,0,x,supported,supported,yes,yes,no\n"
                + "c1,s,A_UNGROUNDED,0,y,unsupported,supported,no,yes,no\n"
                + "c2,s,A_UNGROUNDED,0,z,contradicted,contradicted,yes,no,yes\n"
                + "c3,s,A_UNGROUNDED,0,w,unsupported,unsupported,yes,yes,no\n"
                + "c4,s,C_GROUNDED,0,v,,,,,\n");
        Map<String, Map<String, Double>> m = AnnotationScorer.score(rows);

        assertTrue(!m.containsKey("C_GROUNDED"), "unlabelled condition has no metrics");
        Map<String, Double> a = m.get("A_UNGROUNDED");
        assertEquals(4.0, a.get("annotated_claims"));
        // annotator 1: 1 supported, 2 unsupported, 1 contradicted of 4
        assertEquals(0.25, a.get("a1_supported_claim_pct"), 1e-9);
        assertEquals(0.5, a.get("a1_unsupported_claim_pct"), 1e-9);
        assertEquals(0.25, a.get("a1_contradiction_rate"), 1e-9);
        // annotator 2: 2 supported, 1 unsupported, 1 contradicted
        assertEquals(0.5, a.get("a2_supported_claim_pct"), 1e-9);
        // fact-interp: 6 "yes" of 8 calls across both annotators
        assertEquals(0.75, a.get("fact_interp_accuracy"), 1e-9);
        // insufficient-evidence flag: 1 of 4 claims flagged
        assertEquals(0.25, a.get("insufficient_flag_rate"), 1e-9);
        assertEquals(GroundedAnswerMetrics.cohenKappa(
                List.of("supported", "unsupported", "contradicted", "unsupported"),
                List.of("supported", "supported", "contradicted", "unsupported")),
                a.get("cohen_kappa_label"), 1e-9);
    }

    @Test
    void writesMetricsCsv(@TempDir Path dir) throws Exception {
        Path in = dir.resolve("annotation_sample.csv");
        Files.writeString(in, HEADER + "\nc1,s,B_RAW_CONTEXT,0,x,SUPPORTED,Supported,YES,yes,no\n",
                StandardCharsets.UTF_8);
        Path out = dir.resolve("annotation_metrics.csv");
        AnnotationScorer.main(new String[]{in.toString(), out.toString()});
        List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
        assertEquals("condition,metric,value", lines.get(0));
        assertTrue(lines.contains("B_RAW_CONTEXT,a1_supported_claim_pct,1.0000"), lines.toString());
        assertTrue(lines.contains("B_RAW_CONTEXT,fact_interp_accuracy,1.0000"), lines.toString());
    }
}
