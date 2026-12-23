package core.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import core.evidence.SqliteEvidenceStore;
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
import core.llm.query.QueryParseException;
import core.llm.query.QueryResult;
import core.llm.query.QuerySpec;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.Role;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;
import java.util.stream.Collectors;

/** Drives {@link GroundedAnswerService} over a scenario/case set across conditions A/B/C/D and reports grounded answer metrics. */
public final class GroundedAnswerEvaluator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final QueryValidator VALIDATOR = new QueryValidator();

    public static final List<String> RUN_CSV_HEADER = List.of("case_id", "scenario", "condition", "evidence_mode",
            "repetition", "role", "answerable", "rejected", "fact_claims", "supported", "unsupported", "contradicted",
            "uncheckable", "traceable", "insufficient_evidence_flagged", "input_tokens", "output_tokens",
            "query_ms", "bundle_ms", "llm_explain_ms", "llm_revise_ms", "verify_ms", "total_ms",
            "content_supported", "content_unsupported", "content_contradicted", "parse_error",
            "revised", "initial_supported", "initial_unsupported", "initial_contradicted");
    public static final List<String> SUMMARY_CSV_HEADER = List.of("condition", "evidence_mode", "metric", "value");

    /** Where each case's evidence comes from: the model's own query, or the case's hand-written gold query (T24). */
    public enum EvidenceMode { END_TO_END, ORACLE }

    /** {@code goldQueryJson} is the case's QuerySpec JSON, null when absent (unanswerable cases: empty bundle). */
    public record CaseItem(String id, String scenario, String question, Role role,
            List<String> goldFacts, boolean answerable, String goldQueryJson) {

        public CaseItem(String id, String scenario, String question, Role role,
                List<String> goldFacts, boolean answerable) {
            this(id, scenario, question, role, goldFacts, answerable, null);
        }
    }

    public record RunRow(CaseItem caseItem, Condition condition, int repetition, ExplanationOutcome outcome) {
    }

    /** {@code skippedCases} counts cases whose gold query could not run in ORACLE mode (always 0 for END_TO_END). */
    public record Summary(List<RunRow> runs, Map<Condition, Map<String, Double>> metricsByCondition,
            EvidenceMode evidenceMode, int skippedCases) {
    }

    private final Supplier<List<Long>> timeCorrections;

    public GroundedAnswerEvaluator() {
        this(List::of);
    }

    /** {@code timeCorrections} is {@link ReplayingLlmClient#drainCorrections} of the service's LLM client. */
    GroundedAnswerEvaluator(Supplier<List<Long>> timeCorrections) {
        this.timeCorrections = timeCorrections;
    }

    public Summary run(List<CaseItem> cases, Map<String, ScenarioDatasets.Scenario> scenarios,
            GroundedAnswerService service, int repeats) {
        return run(cases, scenarios, service, repeats, EvidenceMode.END_TO_END, null, null, null);
    }

    /** In ORACLE mode {@code compiler}, {@code executor} and {@code store} run each gold query once per case. */
    public Summary run(List<CaseItem> cases, Map<String, ScenarioDatasets.Scenario> scenarios,
            GroundedAnswerService service, int repeats, EvidenceMode mode,
            QueryCompiler compiler, ReadOnlyExecutor executor, SqliteEvidenceStore store) {
        List<RunRow> runs = new ArrayList<>();
        int skipped = 0;
        for (CaseItem c : cases) {
            ScenarioDatasets.Scenario scenario = scenarios.get(c.scenario());
            String captureId = scenario != null ? scenario.id() : c.scenario();
            QuerySpec goldSpec = null;
            QueryResult evidence = null;
            if (mode == EvidenceMode.ORACLE && (c.goldQueryJson() != null || c.answerable())) {
                try {
                    if (c.goldQueryJson() == null) {
                        throw new QueryParseException("missing gold query");
                    }
                    goldSpec = QuerySpec.fromJson(c.goldQueryJson());
                    if (!VALIDATOR.validate(goldSpec, c.role()).ok()) {
                        throw new QueryParseException("fails validation for " + c.role());
                    }
                    Instant anchor = store.latestTimestamp(captureId).orElse(Instant.now());
                    evidence = executor.run(compiler.compile(goldSpec, captureId, anchor, c.role()));
                } catch (QueryParseException | SQLException e) {
                    System.out.println("Skipping case " + c.id() + " in oracle mode: its gold query could not run.");
                    skipped++;
                    continue;
                }
            }
            List<ExplanationOutcome> grounded = new ArrayList<>(); // C by repetition: D starts from it
            for (Condition condition : Condition.values()) {
                for (int rep = 0; rep < repeats; rep++) {
                    timeCorrections.get();
                    ExplanationOutcome outcome;
                    if (condition == Condition.D_REVISED) {
                        ExplanationOutcome base = grounded.get(rep);
                        outcome = base.query().result() == null
                                ? withCondition(base, Condition.D_REVISED)
                                : correctTimes(service.revise(base), timeCorrections.get(), "llm_revise");
                    } else {
                        outcome = mode == EvidenceMode.ORACLE
                                ? service.explainWithEvidence(c.question(), c.role(), captureId, condition,
                                        goldSpec, evidence)
                                : service.explain(c.question(), c.role(), captureId, condition);
                        outcome = correctTimes(outcome, timeCorrections.get(),
                                outcome.bundle() == null ? "query" : "llm_explain");
                        if (condition == Condition.C_GROUNDED) {
                            grounded.add(outcome);
                        }
                    }
                    runs.add(new RunRow(c, condition, rep, outcome));
                }
            }
        }

        Map<Condition, Map<String, Double>> metricsByCondition = new LinkedHashMap<>();
        for (Condition condition : Condition.values()) {
            metricsByCondition.put(condition, automaticMetrics(runs, condition));
        }
        return new Summary(runs, metricsByCondition, mode, skipped);
    }

    /** The last call's correction belongs to {@code lastStage}; any earlier one is the query call. */
    private static ExplanationOutcome correctTimes(ExplanationOutcome o, List<Long> corrections, String lastStage) {
        if (corrections.isEmpty()) {
            return o;
        }
        Map<String, Long> timings = new LinkedHashMap<>(o.timingsMs());
        for (int i = 0; i < corrections.size(); i++) {
            String stage = i == corrections.size() - 1 ? lastStage : "query";
            for (String key : List.of(stage, "total")) {
                timings.merge(key, corrections.get(i), (measured, add) -> Math.max(0, measured + add));
            }
        }
        return new ExplanationOutcome(o.condition(), o.query(), o.bundle(), o.rawLlmOutput(), o.answer(),
                o.verified(), o.contentVerified(), timings, o.inputTokens(), o.outputTokens(), o.initialAnswer(),
                o.initialVerified(), o.revised());
    }

    private static ExplanationOutcome withCondition(ExplanationOutcome o, Condition condition) {
        return new ExplanationOutcome(condition, o.query(), o.bundle(), o.rawLlmOutput(), o.answer(), o.verified(),
                o.contentVerified(), o.timingsMs(), o.inputTokens(), o.outputTokens(), o.initialAnswer(),
                o.initialVerified(), o.revised());
    }

    /**
     * Metrics computable without manual annotation, for one condition. Every condition answers in the same
     * {@code GroundedAnswer} format, so the content_* metrics come from the citation-free
     * {@code contentVerified} labels (A/B are checked against the bundle they never saw). C also keeps the
     * citation-based supported/unsupported/contradiction metrics from {@code verified}, comparable with pre-T23 runs;
     * D (T25) gets the same metrics as C, plus {@code revision_rate}.
     */
    private Map<String, Double> automaticMetrics(List<RunRow> runs, Condition condition) {
        List<GroundedAnswerMetrics.ClaimResult> contentClaims = new ArrayList<>();
        List<GroundedAnswerMetrics.ClaimResult> citedClaims = new ArrayList<>();
        List<GroundedAnswerMetrics.CaseResult> cases = new ArrayList<>();
        int answered = 0;
        int parseErrors = 0;
        int conditionRuns = 0;
        int revisedRuns = 0;

        for (RunRow r : runs) {
            if (r.condition() != condition) {
                continue;
            }
            ExplanationOutcome o = r.outcome();
            conditionRuns++;
            if (o.revised()) {
                revisedRuns++;
            }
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
        if (condition == Condition.C_GROUNDED || condition == Condition.D_REVISED) {
            m.put("supported_claim_pct", GroundedAnswerMetrics.supportedClaimPct(citedClaims));
            m.put("unsupported_claim_pct", GroundedAnswerMetrics.unsupportedClaimPct(citedClaims));
            m.put("contradiction_rate", GroundedAnswerMetrics.contradictionRate(citedClaims));
        }
        if (condition == Condition.D_REVISED) {
            m.put("revision_rate", conditionRuns == 0 ? 0.0 : (double) revisedRuns / conditionRuns);
        }
        return m;
    }

    /** RQ2's C→D effect of one verification-driven revision (T25): each D metric minus C's, for the summary's mode. */
    public static Map<String, Double> deltaCToD(Summary summary) {
        Map<String, Double> c = summary.metricsByCondition().getOrDefault(Condition.C_GROUNDED, Map.of());
        Map<String, Double> d = summary.metricsByCondition().getOrDefault(Condition.D_REVISED, Map.of());
        Map<String, Double> delta = new LinkedHashMap<>();
        for (String metric : List.of("supported_claim_pct", "content_supported_pct", "traceability_rate",
                "contradiction_rate")) {
            if (c.containsKey(metric) && d.containsKey(metric)) {
                delta.put("delta_" + metric, d.get(metric) - c.get(metric));
            }
        }
        return delta;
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
            long initialSupported = 0, initialUnsupported = 0, initialContradicted = 0;
            if (!rejected && o.initialAnswer() != null) {
                List<Claim> initialClaims = o.initialAnswer().claims();
                for (int i = 0; i < initialClaims.size(); i++) {
                    if (initialClaims.get(i).kind() != Claim.Kind.FACT) {
                        continue;
                    }
                    switch (labelAt(o.initialVerified(), i)) {
                        case SUPPORTED -> initialSupported++;
                        case UNSUPPORTED -> initialUnsupported++;
                        case CONTRADICTED -> initialContradicted++;
                        case UNCHECKABLE -> { }
                    }
                }
            }
            sb.append(csvEscape(r.caseItem().id())).append(',')
                    .append(csvEscape(r.caseItem().scenario())).append(',')
                    .append(r.condition()).append(',')
                    .append(summary.evidenceMode()).append(',')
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
                    .append(o.timingsMs().getOrDefault("llm_revise", 0L)).append(',')
                    .append(o.timingsMs().getOrDefault("verify", 0L)).append(',')
                    .append(o.timingsMs().getOrDefault("total", 0L)).append(',')
                    .append(contentSupported).append(',')
                    .append(contentUnsupported).append(',')
                    .append(contentContradicted).append(',')
                    .append(parseError).append(',')
                    .append(o.revised()).append(',')
                    .append(initialSupported).append(',')
                    .append(initialUnsupported).append(',')
                    .append(initialContradicted).append('\n');
        }
        Files.writeString(csvFile, sb.toString(), StandardCharsets.UTF_8);
    }

    public void writeSummaryCsv(Summary summary, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", SUMMARY_CSV_HEADER)).append('\n');
        for (Map.Entry<Condition, Map<String, Double>> byCondition : summary.metricsByCondition().entrySet()) {
            for (Map.Entry<String, Double> metric : byCondition.getValue().entrySet()) {
                sb.append(byCondition.getKey()).append(',')
                        .append(summary.evidenceMode()).append(',')
                        .append(csvEscape(metric.getKey())).append(',')
                        .append(metric.getValue()).append('\n');
            }
        }
        for (Map.Entry<String, Double> delta : deltaCToD(summary).entrySet()) {
            sb.append("DELTA_C_TO_D,").append(summary.evidenceMode()).append(',')
                    .append(delta.getKey()).append(',').append(delta.getValue()).append('\n');
        }
        sb.append("ALL,").append(summary.evidenceMode()).append(",skipped_cases,").append(summary.skippedCases())
                .append('\n');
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
                    node.path("answerable").asBoolean(),
                    node.path("gold_query").isObject() ? node.get("gold_query").toString() : null));
        }
        return items;
    }

    /**
     * Real run: needs the LLM config (llm.properties / NPS_LLM_*) and cases.jsonl; user-triggered.
     * Args: [repoRoot] [repeats, default 3] [caseLimit, default all] [evidence=end_to_end|oracle, default end_to_end]
     * [seconds between calls, default 7].
     * A, B and C make up to 2 LLM calls each end_to_end (oracle: 1, the explanation), and D only the revision of C's
     * answer, so a pass needs up to ~(caseLimit*7) x repeats requests end_to_end and ~(caseLimit*4) x repeats oracle.
     * Replies are saved as they arrive: when the provider is unavailable the run stops and writes no results, and the
     * same command continues it later.
     */
    public static void main(String[] args) throws Exception {
        Path repoRoot = Path.of(args.length > 0 ? args[0] : ".");
        int repeats;
        Integer caseLimit;
        EvidenceMode mode;
        int pauseSeconds;
        try {
            repeats = args.length > 1 ? Integer.parseInt(args[1]) : 3;
            caseLimit = args.length > 2 && !"all".equals(args[2]) ? Integer.parseInt(args[2]) : null;
            mode = args.length > 3 ? EvidenceMode.valueOf(args[3].toUpperCase(Locale.ROOT)) : EvidenceMode.END_TO_END;
            pauseSeconds = args.length > 4 ? Integer.parseInt(args[4]) : 7;
        } catch (IllegalArgumentException e) {
            System.err.println("Usage: GroundedAnswerEvaluator [repoRoot] [repeats=3] [caseLimit=all]"
                    + " [evidence=end_to_end|oracle] [pauseSeconds=7]");
            System.exit(2);
            return;
        }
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
                } catch (SQLException e) {
                    throw new UncheckedIOException(new IOException(e));
                }
            }

            List<LlmConfig> llmProfiles = LlmConfig.loadProfiles(); // keys + fallback profiles fail over (T04h)
            LlmConfig llmConfig = llmProfiles.get(0);
            if (llmProfiles.stream().map(p -> p.provider() + "/" + p.model()).distinct().count() > 1) {
                System.err.println("The LLM settings list fallback models. Remove them for an evaluation run, "
                        + "so that one model answers every case.");
                return;
            }
            Path resultsDir = repoRoot.resolve("eval/grounded-answer/results");
            Files.createDirectories(resultsDir);
            String safeModel = llmConfig.model().replaceAll("[^a-zA-Z0-9._-]", "_");
            String modeName = mode.name().toLowerCase(Locale.ROOT);
            ReplayingLlmClient llm = new ReplayingLlmClient(LlmClientFactory.create(llmProfiles),
                    Math.max(0, pauseSeconds) * 1000L,
                    resultsDir.resolve("progress-" + modeName + "-" + safeModel + ".jsonl"));
            NlQueryService nlQueryService = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                    new ReadOnlyExecutor(store), store);
            GroundedAnswerService service = new GroundedAnswerService(nlQueryService, new PromptBuilder(),
                    new ClaimVerifier(), llm);

            GroundedAnswerEvaluator evaluator = new GroundedAnswerEvaluator(llm::drainCorrections);
            Summary summary;
            try {
                summary = evaluator.run(cases, scenarios, service, repeats, mode,
                        new QueryCompiler(), new ReadOnlyExecutor(store), store);
            } catch (ReplayingLlmClient.ProviderUnavailableException e) {
                System.out.println("Stopped: the LLM provider is unavailable (status " + e.status() + "). "
                        + llm.savedReplies() + " replies are saved. Run the same command again later to continue.");
                return;
            }
            if (summary.skippedCases() > 0) {
                System.out.println("Skipped cases (oracle): " + summary.skippedCases());
            }

            String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(
                    java.time.LocalDateTime.ofInstant(Instant.now(), java.time.ZoneOffset.UTC));
            for (Condition condition : Condition.values()) {
                Summary byCondition = new Summary(
                        summary.runs().stream().filter(r -> r.condition() == condition).toList(),
                        summary.metricsByCondition(), mode, summary.skippedCases());
                evaluator.writeRunCsv(byCondition,
                        resultsDir.resolve(ts + "-" + safeModel + "-" + modeName + "-" + condition + ".csv"));
            }
            evaluator.writeSummaryCsv(summary, resultsDir.resolve("summary-" + modeName + ".csv"));

            List<AnnotationExport.Row> sample = AnnotationExport.sample(summary.runs(), seed, 0.25);
            AnnotationExport.writeCsv(sample, mode, resultsDir.resolve("annotation_sample.csv"));
        } finally {
            Files.deleteIfExists(dbFile);
        }
    }
}
