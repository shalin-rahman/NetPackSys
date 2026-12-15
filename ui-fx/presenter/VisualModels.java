package presenter;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Data for T13f's animated visuals: packet journey, encapsulation boxes and the answer-pipeline strip.
 * Pure and static, with no JavaFX types. The views only animate what these models say.
 */
public final class VisualModels {

    static final double MIN_WIDTH = 0.03;
    private static final List<String> ENCAPSULATION_ORDER = List.of("FRAME", "LINK", "VLAN", "NETWORK", "TRANSPORT", "APP");

    private VisualModels() {
    }

    // ---------------------------------------------------------------- packet journey

    public record Segment(String name, double ms, double widthFraction, long durationMs, boolean bottleneck) {
    }

    /** The four delay components in the order a packet meets them at a node; empty when there is no delay data. */
    public static List<Segment> journey(PacketDetailPresenter.DelayBreakdown d, long totalAnimMs) {
        if (d == null) {
            return List.of();
        }
        String[] names = {"Processing", "Queuing", "Transmission", "Propagation"};
        double[] ms = {d.processingMs(), d.queuingMs(), d.transmissionMs(), d.propagationMs()};
        double sum = 0;
        for (double v : ms) {
            sum += Math.max(0, v);
        }
        if (sum <= 0) {
            return List.of();
        }

        double[] width = new double[ms.length];
        boolean[] pinned = new boolean[ms.length];
        for (int i = 0; i < ms.length; i++) {
            width[i] = Math.max(0, ms[i]) / sum;
        }
        // Raise any visible segment below the minimum, then rescale the rest; repeat until nothing new drops below it.
        boolean changed = true;
        while (changed) {
            changed = false;
            double pinnedTotal = 0;
            double freeTotal = 0;
            for (int i = 0; i < ms.length; i++) {
                if (width[i] > 0 && !pinned[i] && width[i] < MIN_WIDTH) {
                    pinned[i] = true;
                    changed = true;
                }
                if (pinned[i]) {
                    pinnedTotal += MIN_WIDTH;
                } else {
                    freeTotal += Math.max(0, ms[i]);
                }
            }
            if (freeTotal <= 0) {
                break;
            }
            for (int i = 0; i < ms.length; i++) {
                width[i] = pinned[i] ? MIN_WIDTH : Math.max(0, ms[i]) / freeTotal * (1 - pinnedTotal);
            }
        }

        List<Segment> segments = new ArrayList<>();
        for (int i = 0; i < ms.length; i++) {
            segments.add(new Segment(names[i], ms[i], width[i], Math.round(width[i] * totalAnimMs),
                    names[i].equals(d.bottleneck())));
        }
        return segments;
    }

    // ---------------------------------------------------------------- encapsulation

    public record Box(String layer, String summary, int depth) {
    }

    /** Known layers, outermost first; any other layer (e.g. DELAY_SUMMARY) is dropped. */
    public static List<Box> encapsulation(List<PacketDetailPresenter.Layer> layers) {
        List<PacketDetailPresenter.Layer> kept = new ArrayList<>();
        if (layers != null) {
            for (PacketDetailPresenter.Layer layer : layers) {
                if (ENCAPSULATION_ORDER.contains(layer.name())) {
                    kept.add(layer);
                }
            }
        }
        kept.sort((a, b) -> Integer.compare(ENCAPSULATION_ORDER.indexOf(a.name()), ENCAPSULATION_ORDER.indexOf(b.name())));

        List<Box> boxes = new ArrayList<>();
        for (int i = 0; i < kept.size(); i++) {
            boxes.add(new Box(kept.get(i).name(), summary(kept.get(i)), i));
        }
        return boxes;
    }

    private static String summary(PacketDetailPresenter.Layer layer) {
        return switch (layer.name()) {
            case "FRAME" -> {
                String no = value(layer, "FrameNo");
                String len = value(layer, "Len");
                yield "Frame" + (no != null ? " #" + no : "") + (len != null ? " · " + len + " B" : "");
            }
            case "NETWORK" -> join(" → ", value(layer, "SrcIP"), value(layer, "DstIP"));
            case "TRANSPORT" -> join(" ", value(layer, "Proto"),
                    join(" → ", value(layer, "SrcPort"), value(layer, "DstPort")));
            case "APP" -> {
                String detail = value(layer, "Path");
                if (detail == null) {
                    detail = value(layer, "Query");
                }
                if (detail == null) {
                    detail = value(layer, "SNI");
                }
                yield join(" · ", value(layer, "AppProto"), detail);
            }
            default -> {
                List<String> parts = new ArrayList<>();
                for (Map.Entry<String, String> f : layer.fields()) {
                    if (parts.size() == 2) {
                        break;
                    }
                    if (f.getValue() != null) {
                        parts.add(f.getKey() + "=" + f.getValue());
                    }
                }
                yield String.join(", ", parts);
            }
        };
    }

    private static String value(PacketDetailPresenter.Layer layer, String key) {
        for (Map.Entry<String, String> f : layer.fields()) {
            if (f.getKey().equals(key) && f.getValue() != null && !f.getValue().isBlank()) {
                return f.getValue();
            }
        }
        return null;
    }

    /** Joins the present (non-null, non-blank) parts. */
    private static String join(String sep, String... parts) {
        List<String> present = new ArrayList<>();
        for (String p : parts) {
            if (p != null && !p.isBlank()) {
                present.add(p);
            }
        }
        return String.join(sep, present);
    }

    // ---------------------------------------------------------------- answer pipeline

    public enum StepState { DONE, FAILED, SKIPPED }

    public record Step(String name, StepState state, String detail) {
    }

    static final String EVIDENCE_DB_ERROR = "Evidence database error";

    /** The answer pipeline as it ended, built from the finished outcome (core gives no step events). */
    public static List<Step> pipeline(AskPresenter.AskViewModel vm) {
        String[] names = {"Question", "Query", "Validated", "Rows", "Evidence", "Claims checked"};
        boolean ok = "OK".equals(vm.status());
        boolean hasQuery = vm.queryJson() != null && !vm.queryJson().isBlank();
        List<String> issues = vm.validationIssues() == null ? List.of() : vm.validationIssues();
        List<String> columns = vm.resultColumns() == null ? List.of() : vm.resultColumns();
        int rowCount = vm.resultRows() == null ? 0 : vm.resultRows().size();
        boolean hasRows = !columns.isEmpty();

        boolean[] done = {true, hasQuery, issues.isEmpty(), hasRows, hasRows, ok};
        String[] doneDetail = {"", "", "", rowCount + (rowCount == 1 ? " row" : " rows"),
                vm.evidenceTruncated() ? "first rows only" : "", claimsDetail(vm)};

        List<Step> steps = new ArrayList<>();
        boolean stopped = false;
        for (int i = 0; i < names.length; i++) {
            if (stopped) {
                steps.add(new Step(names[i], StepState.SKIPPED, ""));
            } else if (done[i]) {
                steps.add(new Step(names[i], StepState.DONE, doneDetail[i]));
            } else {
                steps.add(new Step(names[i], StepState.FAILED, failureDetail(i, vm, issues.size())));
                stopped = true;
            }
        }
        return steps;
    }

    private static String failureDetail(int step, AskPresenter.AskViewModel vm, int issueCount) {
        if (step == 2) {
            return issueCount + (issueCount == 1 ? " issue" : " issues");
        }
        String text = vm.rejectionText() == null ? "" : vm.rejectionText();
        if (text.startsWith(EVIDENCE_DB_ERROR)) {
            return EVIDENCE_DB_ERROR;
        }
        if ("REJECTED".equals(vm.status())) {
            return step == 1 ? "No query produced" : "Rejected";
        }
        return "LLM error";
    }

    private static String claimsDetail(AskPresenter.AskViewModel vm) {
        List<AskPresenter.ClaimLine> facts = vm.facts() == null ? List.of() : vm.facts();
        List<AskPresenter.ClaimLine> interpretations = vm.interpretations() == null ? List.of() : vm.interpretations();
        long contradicted = facts.stream().filter(c -> "CONTRADICTED".equals(c.label())).count()
                + interpretations.stream().filter(c -> "CONTRADICTED".equals(c.label())).count();
        return facts.size() + (facts.size() == 1 ? " fact" : " facts") + " · " + contradicted + " contradicted";
    }
}
