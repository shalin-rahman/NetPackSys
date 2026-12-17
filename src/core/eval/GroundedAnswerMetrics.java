package core.eval;

import core.llm.grounding.Claim;
import core.llm.grounding.ClaimLabel;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Pure grounded answer metric functions. No I/O, no LLM, no DB. */
public final class GroundedAnswerMetrics {

    private GroundedAnswerMetrics() {
    }

    /** One FACT/INTERPRETATION claim's verifier label plus whether it cites at least one real evidence id. */
    public record ClaimResult(Claim.Kind kind, ClaimLabel label, boolean hasValidCitation) {
    }

    /** One (case, condition, repetition) run's answerability vs. whether the model flagged insufficient evidence. */
    public record CaseResult(boolean answerable, boolean flaggedInsufficient) {
    }

    public static double supportedClaimPct(List<ClaimResult> claims) {
        List<ClaimResult> checkable = factClaims(claims).stream()
                .filter(c -> c.label() != ClaimLabel.UNCHECKABLE).toList();
        return ratio(checkable, c -> true, c -> c.label() == ClaimLabel.SUPPORTED);
    }

    /** SUPPORTED / all FACT claims (UNCHECKABLE stays in the denominator), so it shares one base with the other rates. */
    public static double supportedFactPct(List<ClaimResult> claims) {
        return ratio(factClaims(claims), c -> true, c -> c.label() == ClaimLabel.SUPPORTED);
    }

    public static double unsupportedClaimPct(List<ClaimResult> claims) {
        return ratio(factClaims(claims), c -> true, c -> c.label() == ClaimLabel.UNSUPPORTED);
    }

    public static double contradictionRate(List<ClaimResult> claims) {
        return ratio(factClaims(claims), c -> true, c -> c.label() == ClaimLabel.CONTRADICTED);
    }

    public static double traceabilityRate(List<ClaimResult> claims) {
        return ratio(factClaims(claims), c -> true, ClaimResult::hasValidCitation);
    }

    public static double insufficientRecall(List<CaseResult> cases) {
        return ratio(cases, c -> !c.answerable(), CaseResult::flaggedInsufficient);
    }

    public static double insufficientPrecision(List<CaseResult> cases) {
        return ratio(cases, CaseResult::flaggedInsufficient, c -> !c.answerable());
    }

    public static double factInterpAccuracy(long correct, long total) {
        return total == 0 ? 0.0 : (double) correct / total;
    }

    /** Standard two-rater, multi-class Cohen's kappa: (po - pe) / (1 - pe). */
    public static double cohenKappa(List<String> rater1, List<String> rater2) {
        if (rater1.size() != rater2.size() || rater1.isEmpty()) {
            return 0.0;
        }
        int n = rater1.size();
        Set<String> labels = new LinkedHashSet<>();
        labels.addAll(rater1);
        labels.addAll(rater2);

        Map<String, Integer> rowTotals = new HashMap<>();
        Map<String, Integer> colTotals = new HashMap<>();
        int agree = 0;
        for (int i = 0; i < n; i++) {
            String a = rater1.get(i);
            String b = rater2.get(i);
            rowTotals.merge(a, 1, Integer::sum);
            colTotals.merge(b, 1, Integer::sum);
            if (a.equals(b)) {
                agree++;
            }
        }

        double po = (double) agree / n;
        double pe = 0.0;
        for (String label : labels) {
            double rowP = rowTotals.getOrDefault(label, 0) / (double) n;
            double colP = colTotals.getOrDefault(label, 0) / (double) n;
            pe += rowP * colP;
        }
        if (pe >= 1.0) {
            return 1.0;
        }
        return (po - pe) / (1 - pe);
    }

    /** One-vs-rest Cohen's kappa for each distinct label seen across both raters ("per label" per the Contract). */
    public static Map<String, Double> cohenKappaPerLabel(List<String> rater1, List<String> rater2) {
        Set<String> labels = new LinkedHashSet<>();
        labels.addAll(rater1);
        labels.addAll(rater2);
        Map<String, Double> result = new LinkedHashMap<>();
        for (String label : labels) {
            result.put(label, cohenKappa(binarize(rater1, label), binarize(rater2, label)));
        }
        return result;
    }

    private static List<String> binarize(List<String> values, String label) {
        List<String> out = new ArrayList<>();
        for (String v : values) {
            out.add(v.equals(label) ? label : "OTHER");
        }
        return out;
    }

    private static List<ClaimResult> factClaims(List<ClaimResult> claims) {
        return claims.stream().filter(c -> c.kind() == Claim.Kind.FACT).toList();
    }

    private static <T> double ratio(List<T> items, Predicate<T> group, Predicate<T> hit) {
        List<T> g = items.stream().filter(group).toList();
        if (g.isEmpty()) {
            return 0.0;
        }
        long hits = g.stream().filter(hit).count();
        return (double) hits / g.size();
    }
}
