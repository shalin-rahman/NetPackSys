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
            "query_ms", "bundle_ms", "llm_explain_ms", "verify_ms", "total_ms",
            "content_supported", "content_unsupported", "content_contradicted", "parse_error");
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
        for (Condition condition : Condition.values()) {
            metricsByCondition.put(condition, automaticMetrics(runs, condition));
        }
        return new Summary(runs, metricsByCondition);
    }

    /**
     * Metrics computable without manual annotation, for one condition. Every condition answers in the same
     * {@code GroundedAnswer} format, so the content_* metrics come from the citation-free
     * {@code contentVerified} labels (A/B are checked against the bundle they never saw). C also keeps the
     * citation-based supported/unsupported/contradiction metrics from {@code verified}, comparable with pre-T23 runs.
     */
    private Map<String, Double> automaticMetrics(List<RunRow> runs, Condition condition) {
        List<GroundedAnswerMetrics.ClaimResult> contentClaims = new ArrayList<>();
        List<GroundedAnswerMetrics.ClaimResult> citedClaims = new ArrayList<>();
        List<GroundedAnswerMetrics.CaseResult> cases = new ArrayList<>();
        int answered = 0;
        int parseErrors = 0;

        for (RunRow r : runs) {
            if (r.condition() != condition) {
                continue;
            }
            ExplanationOutcome o = r.outcome();
            boolean rejected = o.query().result() == null;
            boolean flagged = !rejected && o.answer() != null && !o.answer().insufficientEvidence().isEmpty();
            cases.add(new GroundedAnswerMetrics.CaseResult(r.caseItem().answerable(), flagged));

            if (rejected || o.answer() == null) {
                continue;
            }
            answered++;
            if (o.answer().parseError()) {
                parseErrors++;
            }
            Set<String> validIds = validIds(o);
            List<Claim> answerClaims = o.answer().claims();
            for (int i = 0; i < answerClaims.size(); i++) {
                Claim claim = answerClaims.get(i);
                boolean hasValidCitation = claim.evidence().stream().anyMatch(validIds::contains);
                contentClaims.add(new GroundedAnswerMetrics.ClaimResult(claim.kind(),
                        labelAt(o.contentVerified(), i), hasValidCitation));
                citedClaims.add(new GroundedAnswerMetrics.ClaimResult(claim.kind(),
                        labelAt(o.verified(), i), hasValidCitation));
            }
        }

        Map<String, Double> m = new LinkedHashMap<>();
        m.put("content_supported_pct", GroundedAnswerMetrics.supportedFactPct(contentClaims));
        m.put("content_unsupported_pct", GroundedAnswerMetrics.unsupportedClaimPct(contentClaims));
        m.put("content_contradiction_rate", GroundedAnswerMetrics.contradictionRate(contentClaims));
        m.put("traceability_rate", GroundedAnswerMetrics.traceabilityRate(contentClaims));
        m.put("insufficient_recall", GroundedAnswerMetrics.insufficientRecall(cases));
        m.put("insufficient_precision", GroundedAnswerMetrics.insufficientPrecision(cases));
        m.put("parse_error_rate", answered == 0 ? 0.0 : (double) parseErrors / answered);
        if (condition == Condition.C_GROUNDED) {
            m.put("supported_claim_pct", GroundedAnswerMetrics.supportedClaimPct(citedClaims));
            m.put("unsupported_claim_pct", GroundedAnswerMetrics.unsupportedClaimPct(citedClaims));
            m.put("contradiction_rate", GroundedAnswerMetrics.contradictionRate(citedClaims));
        }
        return m;
    }

    private static Set<String> validIds(ExplanationOutcome o) {
        return o.bundle() == null ? Set.of()
                : o.bundle().items().stream().map(EvidenceItem::id).collect(Collectors.toSet());
    }

    private static ClaimLabel labelAt(List<VerifiedClaim> labels, int i) {
        return i < labels.size() ? labels.get(i).label() : ClaimLabel.UNCHECKABLE;
    }

    public void writeRunCsv(Summary summary, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", RUN_CSV_HEADER)).append('\n');
        for (RunRow r : summary.runs()) {
            ExplanationOutcome o = r.outcome();
            boolean rejected = o.query().result() == null;
            long factClaims = 0, supported = 0, unsupported = 0, contradicted = 0, uncheckable = 0, traceable = 0;
            long contentSupported = 0, contentUnsupported = 0, contentContradicted = 0;
            boolean flagged = false;
            boolean parseError = false;
            if (!rejected && o.answer() != null) {
                flagged = !o.answer().insufficientEvidence().isEmpty();
                parseError = o.answer().parseError();
                Set<String> validIds = validIds(o);
                List<Claim> answerClaims = o.answer().claims();
                for (int i = 0; i < answerClaims.size(); i++) {
                    Claim claim = answerClaims.get(i);
                    if (claim.kind() != Claim.Kind.FACT) {
                        continue;
                    }
                    factClaims++;
                    switch (labelAt(o.verified(), i)) {
                        case SUPPORTED -> supported++;
                        case UNSUPPORTED -> unsupported++;
                        case CONTRADICTED -> contradicted++;
                        case UNCHECKABLE -> uncheckable++;
                    }
                    switch (labelAt(o.contentVerified(), i)) {
                        case SUPPORTED -> contentSupported++;
                        case UNSUPPORTED -> contentUnsupported++;
                        case CONTRADICTED -> contentContradicted++;
                        case UNCHECKABLE -> { }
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
                    .append(o.timingsMs().getOrDefault("total", 0L)).append(',')
                    .append(contentSupported).append(',')
                    .append(contentUnsupported).append(',')
                    .append(contentContradicted).append(',')
                    .append(parseError).append('\n');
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
