package core.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmClientFactory;
import core.llm.LlmConfig;
import core.llm.grounding.Claim;
import core.llm.grounding.ClaimLabel;
import core.llm.grounding.ClaimVerifier;
import core.llm.grounding.Condition;
import core.llm.grounding.EvidenceItem;
import core.llm.grounding.ExplanationOutcome;
import core.llm.grounding.GroundedAnswerService;
import core.llm.grounding.PromptBuilder;
import core.llm.grounding.VerifiedClaim;
import core.llm.query.NlQueryService;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/** Drives {@link GroundedAnswerService} over a scenario/case set across conditions A/B/C and reports grounded answer metrics. */
public final class GroundedAnswerEvaluator {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    public static final List<String> RUN_CSV_HEADER = List.of("case_id", "scenario", "condition", "repetition",
            "role", "answerable", "rejected", "fact_claims", "supported", "unsupported", "contradicted",
            "uncheckable", "traceable", "insufficient_evidence_flagged", "input_tokens", "output_tokens",
            "query_ms", "bundle_ms", "llm_explain_ms", "verify_ms", "total_ms");
    public static final List<String> SUMMARY_CSV_HEADER = List.of("condition", "metric", "value");

    public record CaseItem(String id, String scenario, String question, Role role,
            List<String> goldFacts, boolean answerable) {
    }

    public record RunRow(CaseItem caseItem, Condition condition, int repetition, ExplanationOutcome outcome) {
    }

    public record Summary(List<RunRow> runs, Map<Condition, Map<String, Double>> metricsByCondition) {
    }

    public Summary run(List<CaseItem> cases, Map<String, ScenarioDatasets.Scenario> scenarios,
            GroundedAnswerService service, int repeats) {
        List<RunRow> runs = new ArrayList<>();
        for (CaseItem c : cases) {
            ScenarioDatasets.Scenario scenario = scenarios.get(c.scenario());
            String captureId = scenario != null ? scenario.id() : c.scenario();
            for (Condition condition : Condition.values()) {
                for (int rep = 0; rep < repeats; rep++) {
                    ExplanationOutcome outcome = service.explain(c.question(), c.role(), captureId, condition);
                    runs.add(new RunRow(c, condition, rep, outcome));
                }
            }
        }

        Map<Condition, Map<String, Double>> metricsByCondition = new LinkedHashMap<>();
        metricsByCondition.put(Condition.C_GROUNDED, automaticMetrics(runs));
        return new Summary(runs, metricsByCondition);
    }

    /**
     * Metrics computable without manual annotation: only condition C produces structured
     * {@code GroundedAnswer} claims (with citations checked against the bundle) and an
     * insufficient-evidence signal. A/B's raw text answers need the annotation sample (see
     * {@link AnnotationExport}) before supported/unsupported/contradiction/traceability/insufficient
     * metrics exist for them.
     */
    private Map<String, Double> automaticMetrics(List<RunRow> runs) {
        List<GroundedAnswerMetrics.ClaimResult> claims = new ArrayList<>();
        List<GroundedAnswerMetrics.CaseResult> cases = new ArrayList<>();

        for (RunRow r : runs) {
            if (r.condition() != Condition.C_GROUNDED) {
                continue;
            }
            ExplanationOutcome o = r.outcome();
            boolean rejected = o.query().result() == null;
            boolean flagged = !rejected && o.answer() != null && !o.answer().insufficientEvidence().isEmpty();
            cases.add(new GroundedAnswerMetrics.CaseResult(r.caseItem().answerable(), flagged));

            if (rejected || o.answer() == null) {
                continue;
            }
            Set<String> validIds = o.bundle() == null ? Set.of()
                    : o.bundle().items().stream().map(EvidenceItem::id).collect(Collectors.toSet());
            List<Claim> answerClaims = o.answer().claims();
            List<VerifiedClaim> verified = o.verified();
            for (int i = 0; i < answerClaims.size(); i++) {
                Claim claim = answerClaims.get(i);
                ClaimLabel label = i < verified.size() ? verified.get(i).label() : ClaimLabel.UNCHECKABLE;
                boolean hasValidCitation = claim.evidence().stream().anyMatch(validIds::contains);
                claims.add(new GroundedAnswerMetrics.ClaimResult(claim.kind(), label, hasValidCitation));
            }
        }

        Map<String, Double> m = new LinkedHashMap<>();
        m.put("supported_claim_pct", GroundedAnswerMetrics.supportedClaimPct(claims));
        m.put("unsupported_claim_pct", GroundedAnswerMetrics.unsupportedClaimPct(claims));
        m.put("contradiction_rate", GroundedAnswerMetrics.contradictionRate(claims));
        m.put("traceability_rate", GroundedAnswerMetrics.traceabilityRate(claims));
        m.put("insufficient_recall", GroundedAnswerMetrics.insufficientRecall(cases));
        m.put("insufficient_precision", GroundedAnswerMetrics.insufficientPrecision(cases));
        return m;
    }

    public void writeRunCsv(Summary summary, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", RUN_CSV_HEADER)).append('\n');
        for (RunRow r : summary.runs()) {
            ExplanationOutcome o = r.outcome();
            boolean rejected = o.query().result() == null;
            long factClaims = 0, supported = 0, unsupported = 0, contradicted = 0, uncheckable = 0, traceable = 0;
            boolean flagged = false;
            if (!rejected && o.answer() != null) {
                flagged = !o.answer().insufficientEvidence().isEmpty();
                Set<String> validIds = o.bundle() == null ? Set.of()
                        : o.bundle().items().stream().map(EvidenceItem::id).collect(Collectors.toSet());
                List<Claim> answerClaims = o.answer().claims();
                List<VerifiedClaim> verified = o.verified();
                for (int i = 0; i < answerClaims.size(); i++) {
                    Claim claim = answerClaims.get(i);
                    if (claim.kind() != Claim.Kind.FACT) {
                        continue;
                    }
                    factClaims++;
                    ClaimLabel label = i < verified.size() ? verified.get(i).label() : ClaimLabel.UNCHECKABLE;
                    switch (label) {
                        case SUPPORTED -> supported++;
                        case UNSUPPORTED -> unsupported++;
                        case CONTRADICTED -> contradicted++;
                        case UNCHECKABLE -> uncheckable++;
                    }
                    if (claim.evidence().stream().anyMatch(validIds::contains)) {
                        traceable++;
                    }
                }
            }
            sb.append(csvEscape(r.caseItem().id())).append(',')
                    .append(csvEscape(r.caseItem().scenario())).append(',')
                    .append(r.condition()).append(',')
                    .append(r.repetition()).append(',')
                    .append(r.caseItem().role()).append(',')
                    .append(r.caseItem().answerable()).append(',')
                    .append(rejected).append(',')
                    .append(factClaims).append(',')
                    .append(supported).append(',')
                    .append(unsupported).append(',')
                    .append(contradicted).append(',')
                    .append(uncheckable).append(',')
                    .append(traceable).append(',')
                    .append(flagged).append(',')
                    .append(o.inputTokens()).append(',')
                    .append(o.outputTokens()).append(',')
                    .append(o.timingsMs().getOrDefault("query", 0L)).append(',')
                    .append(o.timingsMs().getOrDefault("bundle", 0L)).append(',')
                    .append(o.timingsMs().getOrDefault("llm_explain", 0L)).append(',')
                    .append(o.timingsMs().getOrDefault("verify", 0L)).append(',')
                    .append(o.timingsMs().getOrDefault("total", 0L)).append('\n');
        }
        Files.writeString(csvFile, sb.toString(), StandardCharsets.UTF_8);
    }

    public void writeSummaryCsv(Summary summary, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", SUMMARY_CSV_HEADER)).append('\n');
        for (Map.Entry<Condition, Map<String, Double>> byCondition : summary.metricsByCondition().entrySet()) {
            for (Map.Entry<String, Double> metric : byCondition.getValue().entrySet()) {
                sb.append(byCondition.getKey()).append(',')
                        .append(csvEscape(metric.getKey())).append(',')
                        .append(metric.getValue()).append('\n');
            }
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

    public static List<CaseItem> loadCases(Path jsonl) throws IOException {
        List<CaseItem> items = new ArrayList<>();
        for (String line : Files.readAllLines(jsonl, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode node = MAPPER.readTree(line);
            List<String> goldFacts = new ArrayList<>();
            for (JsonNode f : node.path("gold_facts")) {
                goldFacts.add(f.asText());
            }
            items.add(new CaseItem(
                    node.path("id").asText(),
                    node.path("scenario").asText(null),
                    node.path("question").asText(),
                    Role.valueOf(node.path("role").asText()),
                    goldFacts,
                    node.path("answerable").asBoolean()));
        }
        return items;
    }

    /**
     * Real run: needs the LLM config (llm.properties / NPS_LLM_*) and cases.jsonl; user-triggered.
     * Args: [repoRoot] [repeats, default 3] [caseLimit, default all]. Each run makes up to 2 LLM calls, so
     * caseLimit cases x 3 conditions x repeats needs ~(caseLimit*6) x repeats requests; lower repeats or
     * caseLimit to fit a free tier's daily request cap, or for a quick smoke run before a full pass.
     */
    public static void main(String[] args) throws Exception {
        Path repoRoot = Path.of(args.length > 0 ? args[0] : ".");
        int repeats = args.length > 1 ? Integer.parseInt(args[1]) : 3;
        Integer caseLimit = args.length > 2 ? Integer.parseInt(args[2]) : null;
        Path casesFile = repoRoot.resolve("eval/grounded-answer/cases.jsonl");
        Path dbFile = Files.createTempFile("grounded-answer-eval", ".db");

        List<CaseItem> cases = loadCases(casesFile);
        if (caseLimit != null && caseLimit < cases.size()) {
            cases = cases.subList(0, caseLimit);
        }
        long seed = 42L;
        Map<String, ScenarioDatasets.Scenario> scenarios = new LinkedHashMap<>();
        try (SqliteEvidenceStore store = new SqliteEvidenceStore(dbFile)) {
            for (ScenarioDatasets.Scenario scenario : ScenarioDatasets.all(seed)) {
                String logicalName = scenario.id().substring(0, scenario.id().lastIndexOf('-'));
                scenarios.put(logicalName, scenario);
                try {
                    store.insertAll(scenario.rows());
                } catch (java.sql.SQLException e) {
                    throw new UncheckedIOException(new IOException(e));
                }
            }

            List<LlmConfig> llmProfiles = LlmConfig.loadProfiles(); // keys + fallback profiles fail over (T04h)
            LlmConfig llmConfig = llmProfiles.get(0);
            LlmClient llm = LlmClientFactory.create(llmProfiles);
            NlQueryService nlQueryService = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                    new ReadOnlyExecutor(store), store);
            GroundedAnswerService service = new GroundedAnswerService(nlQueryService, new PromptBuilder(),
                    new ClaimVerifier(), llm);

            GroundedAnswerEvaluator evaluator = new GroundedAnswerEvaluator();
            Summary summary = evaluator.run(cases, scenarios, service, repeats);

            Path resultsDir = repoRoot.resolve("eval/grounded-answer/results");
            Files.createDirectories(resultsDir);
            String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(
                    java.time.LocalDateTime.ofInstant(Instant.now(), java.time.ZoneOffset.UTC));
            String safeModel = llmConfig.model().replaceAll("[^a-zA-Z0-9._-]", "_");
            for (Condition condition : Condition.values()) {
                Summary byCondition = new Summary(
                        summary.runs().stream().filter(r -> r.condition() == condition).toList(),
                        summary.metricsByCondition());
                evaluator.writeRunCsv(byCondition, resultsDir.resolve(ts + "-" + safeModel + "-" + condition + ".csv"));
            }
            evaluator.writeSummaryCsv(summary, resultsDir.resolve("summary.csv"));

            List<AnnotationExport.Row> sample = AnnotationExport.sample(summary.runs(), seed, 0.25);
            AnnotationExport.writeCsv(sample, resultsDir.resolve("annotation_sample.csv"));
        } finally {
            Files.deleteIfExists(dbFile);
        }
    }
}
