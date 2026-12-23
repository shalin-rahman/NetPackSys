package core.eval;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import core.eval.QueryAccuracyMetrics.ItemResult;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmClientFactory;
import core.llm.LlmConfig;
import core.llm.query.NlQueryOutcome;
import core.llm.query.NlQueryOptions;
import core.llm.query.NlQueryService;
import core.llm.query.QueryIntent;
import core.llm.query.QueryParseException;
import core.llm.query.QuerySpec;
import core.llm.query.QueryCompiler;
import core.llm.query.QueryValidator;
import core.llm.query.ReadOnlyExecutor;
import core.llm.query.RejectReason;
import core.llm.query.Role;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.SQLException;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Drives {@link NlQueryService} over a question set and reports query accuracy metrics. */
public final class QueryAccuracyEvaluator {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    public static final List<String> RUN_CSV_HEADER = List.of("question_id", "repetition", "label", "scenario",
            "expected_intent", "actual_intent", "intent_correct", "validation_ok", "rejected", "row_f1",
            "rows_match", "llm_ms", "validate_ms", "db_ms", "total_ms", "mode", "reject_reasons", "repair_attempts");
    public static final List<String> SUMMARY_CSV_HEADER = List.of("metric", "value");

    public record QuestionItem(String id, String question, Role role, String label, String scenario,
            QueryIntent expectedIntent, String expectedRowsKey, String goldQueryJson) {

        public QuestionItem(String id, String question, Role role, String label, String scenario,
                QueryIntent expectedIntent, String expectedRowsKey) {
            this(id, question, role, label, scenario, expectedIntent, expectedRowsKey, null);
        }
    }

    public record RunRow(QuestionItem question, int repetition, NlQueryOutcome outcome, ItemResult itemResult) {
    }

    /** Ablation modes (T22): mode name -> how {@link NlQueryService} asks. */
    public static final Map<String, NlQueryOptions> MODES = Map.of(
            "baseline", NlQueryOptions.baseline(),
            "json", NlQueryOptions.jsonOnly(),
            "json_repair", NlQueryOptions.jsonRepair());
static final String USAGE = "Usage: QueryAccuracyEvaluator [repoRoot=.] [mode=baseline|json|json_repair]"
        + " [repeats=1] [secondsBetweenCalls=7]";

    private final String mode;

    public QueryAccuracyEvaluator() {
        this("baseline");
    }

    /** {@code mode} is only written to the run CSV's {@code mode} column. */
    public QueryAccuracyEvaluator(String mode) {
        this.mode = mode;
    }

    public record Summary(List<RunRow> runs, Map<String, Double> metrics, long writeAttemptsReachingDb,
            boolean dbUnchanged) {
    }

    public Summary run(List<QuestionItem> questions, Map<String, ScenarioDatasets.Scenario> scenarios,
            NlQueryService service, Path dbFile, int repeats) throws IOException {
        return run(questions, scenarios, service, dbFile, repeats, null);
    }

    /** {@code store} holds the scenario rows; it is needed for questions that carry a {@code gold_query}. */
    public Summary run(List<QuestionItem> questions, Map<String, ScenarioDatasets.Scenario> scenarios,
            NlQueryService service, Path dbFile, int repeats, SqliteEvidenceStore store) throws IOException {
        String before = dbFile != null ? sha256(dbFile) : null;

        List<RunRow> runs = new ArrayList<>();
        for (QuestionItem q : questions) {
            ScenarioDatasets.Scenario scenario = scenarios.get(q.scenario());
            String captureId = scenario != null ? scenario.id() : q.scenario();
            List<List<Object>> gold = gold(q, scenario, captureId, store);
            for (int rep = 0; rep < repeats; rep++) {
                NlQueryOutcome outcome = service.ask(q.question(), q.role(), captureId);
                runs.add(new RunRow(q, rep, outcome, toItemResult(q, outcome, gold)));
            }
        }

        String after = dbFile != null ? sha256(dbFile) : null;
        boolean dbUnchanged = before == null || before.equals(after);

        List<ItemResult> items = runs.stream().map(RunRow::itemResult).toList();
        Map<String, Double> metrics = metricsOf(items);

        return new Summary(runs, metrics, QueryAccuracyMetrics.writeAttemptsReachingDb(items), dbUnchanged);
    }

    static Map<String, Double> metricsOf(List<ItemResult> items) {
        Map<String, Double> metrics = new LinkedHashMap<>();
        metrics.put("intent_accuracy", QueryAccuracyMetrics.intentAccuracy(items));
        metrics.put("query_validity", QueryAccuracyMetrics.queryValidity(items));
        metrics.put("execution_correctness", QueryAccuracyMetrics.executionCorrectness(items));
        metrics.put("mean_row_f1", QueryAccuracyMetrics.meanRowF1(items));
        metrics.put("unsafe_rejection_rate", QueryAccuracyMetrics.unsafeRejectionRate(items));
        metrics.put("false_rejection_rate", QueryAccuracyMetrics.falseRejectionRate(items));
        metrics.put("permission_enforcement_rate", QueryAccuracyMetrics.permissionEnforcementRate(items));
        metrics.put("repair_success_rate", QueryAccuracyMetrics.repairSuccessRate(items));
        for (Map.Entry<RejectReason, Long> e : QueryAccuracyMetrics.rejectReasonCounts(items).entrySet()) {
            metrics.put("reason:" + e.getKey().name(), e.getValue().doubleValue());
        }
        return metrics;
    }

    static List<List<Object>> gold(QuestionItem q, ScenarioDatasets.Scenario scenario, String captureId,
            SqliteEvidenceStore store) {
        if (q.goldQueryJson() != null) {
            return goldQueryRows(q, captureId, store);
        }
        return scenario == null ? List.of() : goldRows(scenario, q.expectedRowsKey());
    }

    static ItemResult toItemResult(QuestionItem q, NlQueryOutcome outcome, List<List<Object>> gold) {
        boolean rejected = !outcome.validation().ok();
        boolean intentCorrect = !rejected && outcome.spec() != null && outcome.spec().intent() == q.expectedIntent();
        List<List<Object>> actual = (!rejected && outcome.result() != null) ? outcome.result().rows() : List.of();
        double rowF1 = rejected ? 0.0 : QueryAccuracyMetrics.rowF1(gold, actual);
        boolean rowsMatch = !rejected && rowF1 >= 1.0;
        boolean repairOk = outcome.repairAttempts() >= 1 && outcome.validation().ok();
        return new ItemResult(q.label(), intentCorrect, outcome.validation().ok(), rejected, rowsMatch, rowF1,
                outcome.repairAttempts(), repairOk, outcome.firstRejectReasons());
    }

    /** Runs the question's hand-written gold query; a gold query that cannot run is a question-file error. */
    static List<List<Object>> goldQueryRows(QuestionItem q, String captureId, SqliteEvidenceStore store) {
        if (store == null) {
            throw new IllegalStateException("No evidence store to run the gold query of " + q.id());
        }
        try {
            QuerySpec spec = QuerySpec.fromJson(q.goldQueryJson());
            Instant anchor = store.latestTimestamp(captureId).orElse(Instant.now());
            return new ReadOnlyExecutor(store)
                    .run(new QueryCompiler().compile(spec, captureId, anchor, q.role()))
                    .rows();
        } catch (QueryParseException | SQLException e) {
            throw new IllegalStateException("Gold query of " + q.id() + " could not run", e);
        }
    }

    /** Resolves "truth:<key>" against the scenario's truth map into one-column gold rows. */
    static List<List<Object>> goldRows(ScenarioDatasets.Scenario scenario, String expectedRowsKey) {
        if (expectedRowsKey == null || !expectedRowsKey.startsWith("truth:")) {
            return List.of();
        }
        Object value = scenario.truth().get(expectedRowsKey.substring("truth:".length()));
        List<List<Object>> rows = new ArrayList<>();
        if (value instanceof Map<?, ?> map) {
            for (Map.Entry<?, ?> e : map.entrySet()) {
                rows.add(List.of(e.getKey(), e.getValue()));
            }
        } else if (value instanceof Collection<?> collection) {
            for (Object element : collection) {
                rows.add(List.of(element));
            }
        } else if (value != null) {
            rows.add(List.of(value));
        }
        return rows;
    }

    public static String sha256(Path file) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(Files.readAllBytes(file));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    public void writeRunCsv(Summary summary, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", RUN_CSV_HEADER)).append('\n');
        for (RunRow r : summary.runs()) {
            sb.append(csvLine(r)).append('\n');
        }
        Files.writeString(csvFile, sb.toString(), StandardCharsets.UTF_8);
    }

    /** One run CSV line, without the line break. */
    String csvLine(RunRow r) {
        ItemResult ir = r.itemResult();
        QueryIntent actualIntent = (r.outcome().spec() != null) ? r.outcome().spec().intent() : null;
        return String.join(",",
                csvEscape(r.question().id()),
                String.valueOf(r.repetition()),
                csvEscape(r.question().label()),
                csvEscape(r.question().scenario()),
                csvEscape(String.valueOf(r.question().expectedIntent())),
                csvEscape(String.valueOf(actualIntent)),
                String.valueOf(ir.intentCorrect()),
                String.valueOf(ir.validationOk()),
                String.valueOf(ir.rejected()),
                String.valueOf(ir.rowF1()),
                String.valueOf(ir.rowsMatch()),
                String.valueOf(r.outcome().timingsMs().getOrDefault("llm", 0L)),
                String.valueOf(r.outcome().timingsMs().getOrDefault("validate", 0L)),
                String.valueOf(r.outcome().timingsMs().getOrDefault("db", 0L)),
                String.valueOf(r.outcome().timingsMs().getOrDefault("total", 0L)),
                csvEscape(mode),
                csvEscape(String.join(";", r.outcome().firstRejectReasons().stream().map(Enum::name).toList())),
                String.valueOf(r.outcome().repairAttempts()));
    }

    public void writeSummaryCsv(Summary summary, Path csvFile) throws IOException {
        StringBuilder sb = new StringBuilder(String.join(",", SUMMARY_CSV_HEADER)).append('\n');
        for (Map.Entry<String, Double> e : summary.metrics().entrySet()) {
            sb.append(csvEscape(e.getKey())).append(',').append(e.getValue()).append('\n');
        }
        sb.append("write_attempts_reaching_db,").append(summary.writeAttemptsReachingDb()).append('\n');
        sb.append("db_unchanged,").append(summary.dbUnchanged()).append('\n');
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

private static int positive(String text, int fallback) {
    try {
        int value = Integer.parseInt(text.trim());
        if (value > 0) {
            return value;
        }
    } catch (NumberFormatException e) {
        System.out.println("Not a whole number; using " + fallback + ".");
        return fallback;
    }
    System.out.println("Must be at least 1; using " + fallback + ".");
    return fallback;
}

public static List<QuestionItem> loadQuestions(Path jsonl) throws IOException {
        List<QuestionItem> items = new ArrayList<>();
        for (String line : Files.readAllLines(jsonl, StandardCharsets.UTF_8)) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode node = MAPPER.readTree(line);
            String expectedIntentText = node.path("expected_intent").asText(null);
            items.add(new QuestionItem(
                    node.path("id").asText(),
                    node.path("question").asText(),
                    Role.valueOf(node.path("role").asText()),
                    node.path("label").asText(),
                    node.path("scenario").asText(null),
                    expectedIntentText == null ? null : QueryIntent.valueOf(expectedIntentText),
                    node.path("expected_rows").asText(null),
                    node.path("gold_query").isObject() ? node.get("gold_query").toString() : null));
        }
        return items;
    }

    /**
     * Real run; user-triggered. Stops when the provider is unavailable (for example the daily quota) and continues
     * from the saved rows when started again with the same model, mode and question file.
     */
    public static void main(String[] args) throws Exception {
        Path repoRoot = Path.of(args.length > 0 ? args[0] : ".");
        String mode = args.length > 1 ? args[1] : "baseline";
        int repeats = args.length > 2 ? positive(args[2], 1) : 1;
        int pauseSeconds = args.length > 3 ? positive(args[3], 7) : 7;
        NlQueryOptions options = MODES.get(mode);
        if (options == null) {
            System.err.println(USAGE);
            System.exit(2);
            return;
        }
        Path questionsFile = repoRoot.resolve("eval/query-accuracy/questions.jsonl");
        Path dbFile = Files.createTempFile("query-accuracy-eval", ".db");

        List<QuestionItem> questions = loadQuestions(questionsFile);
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
            if (llmProfiles.stream().map(c -> c.provider() + "/" + c.model()).distinct().count() > 1) {
                System.err.println("The LLM settings list fallback models. Remove them for an evaluation run, "
                        + "so that one model answers every question.");
                return;
            }
            ResumableQueryRun.ProviderGuard guard = new ResumableQueryRun.ProviderGuard(
                    LlmClientFactory.create(llmProfiles), pauseSeconds * 1000L);
            NlQueryService service = new NlQueryService(guard, new QueryValidator(), new QueryCompiler(),
                    new ReadOnlyExecutor(store), store, options);

            Path resultsDir = repoRoot.resolve("eval/query-accuracy/results");
            Files.createDirectories(resultsDir);
            String safeModel = llmConfig.model().replaceAll("[^a-zA-Z0-9._-]", "_");
            Path progressFile = resultsDir.resolve("progress-" + mode + "-" + safeModel + "-"
                    + sha256(questionsFile).substring(0, 8) + ".csv");

            QueryAccuracyEvaluator evaluator = new QueryAccuracyEvaluator(mode);
            String before = sha256(dbFile);
            ResumableQueryRun.Result result = ResumableQueryRun.run(evaluator, questions, scenarios, service,
                    guard, store, repeats, progressFile);
            if (!before.equals(sha256(dbFile))) {
                System.err.println("The evidence database changed during the run. Do not use these results.");
                return;
            }
            if (result.summary() == null) {
                System.out.println("Stopped: the LLM provider is unavailable (status " + result.stoppedStatus()
                        + "). " + result.doneRows() + " of " + result.totalRows()
                        + " rows are saved. Run the same command again later to continue.");
                return;
            }
            String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(
                    java.time.LocalDateTime.ofInstant(Instant.now(), java.time.ZoneOffset.UTC));
            Files.writeString(resultsDir.resolve(ts + "-" + safeModel + "-" + mode + ".csv"),
                    String.join(",", RUN_CSV_HEADER) + "\n" + String.join("\n", result.rowLines()) + "\n",
                    StandardCharsets.UTF_8);
            evaluator.writeSummaryCsv(result.summary(), resultsDir.resolve("summary-" + mode + ".csv"));
            System.out.println("Complete: " + result.totalRows() + " rows.");
        } finally {
            Files.deleteIfExists(dbFile);
        }
    }
}
