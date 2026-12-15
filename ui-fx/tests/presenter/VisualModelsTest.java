package presenter;

import core.llm.grounding.ClaimLabel;
import core.llm.query.RejectReason;
import org.junit.jupiter.api.Test;

import java.util.AbstractMap;
import java.util.Arrays;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class VisualModelsTest {

    private static PacketDetailPresenter.DelayBreakdown delays(double proc, double queue, double trans, double prop) {
        double max = Math.max(Math.max(proc, queue), Math.max(trans, prop));
        String bottleneck = max <= 0 ? "none" : max == proc ? "Processing" : max == trans ? "Transmission"
                : max == prop ? "Propagation" : "Queuing";
        return new PacketDetailPresenter.DelayBreakdown(proc, trans, prop, queue, proc + queue + trans + prop, bottleneck);
    }

    private static double widthSum(List<VisualModels.Segment> segments) {
        return segments.stream().mapToDouble(VisualModels.Segment::widthFraction).sum();
    }

    @Test
    void journey_fourSegmentsInOrder_widthsSumToOne_queuingIsBottleneck() {
        List<VisualModels.Segment> s = VisualModels.journey(delays(0.2, 0.6, 0.1, 0.1), 1500);

        assertEquals(List.of("Processing", "Queuing", "Transmission", "Propagation"),
                s.stream().map(VisualModels.Segment::name).toList());
        assertEquals(1.0, widthSum(s), 1e-9);
        assertTrue(s.get(1).bottleneck());
        assertEquals(1, s.stream().filter(VisualModels.Segment::bottleneck).count());
        assertEquals(0.6, s.get(1).ms(), 1e-12);
        assertEquals(1500, s.stream().mapToLong(VisualModels.Segment::durationMs).sum(), 4);
    }

    @Test
    void journey_tinySegmentRaisedToMinimum_zeroSegmentHasNoWidthOrDuration() {
        List<VisualModels.Segment> s = VisualModels.journey(delays(0.001, 0.499, 0.5, 0), 1500);

        assertEquals(0.03, s.get(0).widthFraction(), 1e-9);
        assertEquals(1.0, widthSum(s), 1e-9);
        assertEquals(0.0, s.get(3).widthFraction(), 0.0);
        assertEquals(0, s.get(3).durationMs());
    }

    @Test
    void journey_allZerosOrNull_isEmpty() {
        assertTrue(VisualModels.journey(delays(0, 0, 0, 0), 1500).isEmpty());
        assertTrue(VisualModels.journey(null, 1500).isEmpty());
    }

    private static PacketDetailPresenter.Layer layer(String name, String... kv) {
        List<Map.Entry<String, String>> fields = new java.util.ArrayList<>();
        for (int i = 0; i < kv.length; i += 2) {
            fields.add(new AbstractMap.SimpleImmutableEntry<>(kv[i], kv[i + 1]));
        }
        return new PacketDetailPresenter.Layer(name, fields);
    }

    @Test
    void encapsulation_keepsKnownLayersInOrder_dropsDelaySummary() {
        List<VisualModels.Box> boxes = VisualModels.encapsulation(List.of(
                layer("FRAME", "FrameNo", "42", "Len", "60"),
                layer("LINK", "SrcMAC", "aa", "DstMAC", "bb", "Type", "IPv4"),
                layer("NETWORK", "SrcIP", "10.0.0.5", "DstIP", "10.0.0.9"),
                layer("TRANSPORT", "SrcPort", "51000", "DstPort", "22", "Proto", "TCP"),
                layer("APP", "AppProto", "HTTP", "Path", "/a"),
                layer("DELAY_SUMMARY", "TotalNodalDelay", "1 ms")));

        assertEquals(List.of("FRAME", "LINK", "NETWORK", "TRANSPORT", "APP"),
                boxes.stream().map(VisualModels.Box::layer).toList());
        for (int i = 0; i < boxes.size(); i++) {
            assertEquals(i, boxes.get(i).depth());
        }
        assertEquals("SrcMAC=aa, DstMAC=bb", boxes.get(1).summary());
        assertEquals("10.0.0.5 → 10.0.0.9", boxes.get(2).summary());
        assertEquals("HTTP · /a", boxes.get(4).summary());
    }

    @Test
    void encapsulation_summaries_missingKeysNeverPrintNull() {
        List<VisualModels.Box> boxes = VisualModels.encapsulation(List.of(
                layer("FRAME", "FrameNo", "42", "Len", "60"),
                layer("TRANSPORT", "SrcPort", "51000", "DstPort", "22", "Proto", "TCP"),
                layer("APP", "AppProto", "UNKNOWN")));
        assertEquals("Frame #42 · 60 B", boxes.get(0).summary());
        assertEquals("TCP 51000 → 22", boxes.get(1).summary());
        assertEquals("UNKNOWN", boxes.get(2).summary());

        List<VisualModels.Box> sparse = VisualModels.encapsulation(List.of(
                layer("FRAME", "Len", "60"),
                layer("NETWORK", "SrcIP", "10.0.0.5"),
                layer("TRANSPORT", "Proto", "UDP"),
                layer("APP", "Query", "example.com")));
        sparse.forEach(b -> assertFalse(b.summary().contains("null"), b.summary()));
        assertEquals("Frame · 60 B", sparse.get(0).summary());
        assertEquals("10.0.0.5", sparse.get(1).summary());
        assertEquals("UDP", sparse.get(2).summary());
        assertEquals("example.com", sparse.get(3).summary());
    }

    private static AskPresenter.AskViewModel vm(String status, String rejection, String queryJson, List<String> issues,
                                                List<String> columns, List<AskPresenter.ClaimLine> facts,
                                                List<AskPresenter.ClaimLine> interpretations) {
        List<List<String>> rows = columns.isEmpty() ? List.of() : List.of(List.of("a"), List.of("b"), List.of("c"));
        return new AskPresenter.AskViewModel(status, rejection, facts, interpretations, List.of(), "",
                queryJson, issues, columns, rows, "", false, "");
    }

    private static List<VisualModels.StepState> states(List<VisualModels.Step> steps) {
        return steps.stream().map(VisualModels.Step::state).toList();
    }

    private static final List<String> NAMES = List.of("Question", "Query", "Validated", "Rows", "Evidence", "Claims checked");

    @Test
    void pipeline_ok_allDone_claimsDetailCountsContradicted() {
        List<VisualModels.Step> steps = VisualModels.pipeline(vm("OK", "", "{\"intent\":\"x\"}", List.of(),
                List.of("src_ip"),
                List.of(new AskPresenter.ClaimLine("f1", "SUPPORTED", List.of("E1")),
                        new AskPresenter.ClaimLine("f2", "CONTRADICTED", List.of("E2"))),
                List.of(new AskPresenter.ClaimLine("i1", "CONTRADICTED", List.of()))));

        assertEquals(NAMES, steps.stream().map(VisualModels.Step::name).toList());
        assertEquals(List.of(VisualModels.StepState.DONE, VisualModels.StepState.DONE, VisualModels.StepState.DONE,
                VisualModels.StepState.DONE, VisualModels.StepState.DONE, VisualModels.StepState.DONE), states(steps));
        assertEquals("3 rows", steps.get(3).detail());
        assertEquals("2 facts · 2 contradicted", steps.get(5).detail());
        assertNoEnumNames(steps);
    }

    @Test
    void pipeline_rejectedWithTwoIssues_stopsAtValidated() {
        List<VisualModels.Step> steps = VisualModels.pipeline(vm("REJECTED", "Unknown field.", "{\"bad\":1}",
                List.of("Unknown field: foo", "Limit too high"), List.of(), List.of(), List.of()));

        assertEquals(List.of(VisualModels.StepState.DONE, VisualModels.StepState.DONE, VisualModels.StepState.FAILED,
                VisualModels.StepState.SKIPPED, VisualModels.StepState.SKIPPED, VisualModels.StepState.SKIPPED),
                states(steps));
        assertEquals("2 issues", steps.get(2).detail());
        assertNoEnumNames(steps);
    }

    @Test
    void pipeline_errors_failAtTheRightStep() {
        List<VisualModels.Step> llm = VisualModels.pipeline(vm("ERROR", "The language model could not be reached.", "",
                List.of(), List.of(), List.of(), List.of()));
        assertEquals(VisualModels.StepState.FAILED, llm.get(1).state());
        assertEquals("LLM error", llm.get(1).detail());
        assertEquals(VisualModels.StepState.SKIPPED, llm.get(2).state());

        List<VisualModels.Step> db = VisualModels.pipeline(vm("ERROR",
                "Evidence database error. Reload the log; check free space in the temp folder.",
                "{\"intent\":\"x\"}", List.of(), List.of(), List.of(), List.of()));
        assertEquals(List.of(VisualModels.StepState.DONE, VisualModels.StepState.DONE, VisualModels.StepState.DONE,
                VisualModels.StepState.FAILED, VisualModels.StepState.SKIPPED, VisualModels.StepState.SKIPPED),
                states(db));
        assertEquals("Evidence database error", db.get(3).detail());
        assertNoEnumNames(llm);
        assertNoEnumNames(db);
    }

    @Test
    void pipeline_detailsNeverContainEnumNames_includingLlmErrorAfterRows() {
        List<VisualModels.Step> late = VisualModels.pipeline(vm("ERROR", "The language model returned an error.",
                "{\"intent\":\"x\"}", List.of(), List.of("src_ip"), List.of(), List.of()));
        assertEquals(VisualModels.StepState.DONE, late.get(4).state());
        assertEquals(VisualModels.StepState.FAILED, late.get(5).state());
        assertEquals("LLM error", late.get(5).detail());
        assertNoEnumNames(late);

        List<VisualModels.Step> oneIssue = VisualModels.pipeline(vm("REJECTED", "x", "{}",
                List.of("UNKNOWN_FIELD"), List.of(), List.of(), List.of()));
        assertEquals("1 issue", oneIssue.get(2).detail());
        assertNoEnumNames(oneIssue);
    }

    private static void assertNoEnumNames(List<VisualModels.Step> steps) {
        List<String> names = new java.util.ArrayList<>();
        Arrays.stream(RejectReason.values()).forEach(r -> names.add(r.name()));
        Arrays.stream(ClaimLabel.values()).forEach(l -> names.add(l.name()));
        for (VisualModels.Step step : steps) {
            for (String name : names) {
                assertFalse(step.detail().contains(name), step.name() + ": " + step.detail());
            }
        }
    }
}
