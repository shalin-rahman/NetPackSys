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
            QueryIntent expectedIntent, String expectedRowsKey) {
    }

    public record RunRow(QuestionItem question, int repetition, NlQueryOutcome outcome, ItemResult itemResult) {
    }

    /** Ablation modes (T22): mode name -> how {@link NlQueryService} asks. */
    public static final Map<String, NlQueryOptions> MODES = Map.of(
            "baseline", NlQueryOptions.baseline(),
            "json", NlQueryOptions.jsonOnly(),
            "json_repair", NlQueryOptions.jsonRepair());
    static final String USAGE = "Usage: QueryAccuracyEvaluator [repoRoot=.] [mode=baseline|json|json_repair]";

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
        String before = dbFile != null ? sha256(dbFile) : null;

        List<RunRow> runs = new ArrayList<>();
        for (QuestionItem q : questions) {
            ScenarioDatasets.Scenario scenario = scenarios.get(q.scenario());
            List<List<Object>> gold = scenario == null ? List.of() : goldRows(scenario, q.expectedRowsKey());
            String captureId = scenario != null ? scenario.id() : q.scenario();
            for (int rep = 0; rep < repeats; rep++) {
                NlQueryOutcome outcome = service.ask(q.question(), q.role(), captureId);
                runs.add(new RunRow(q, rep, outcome, toItemResult(q, outcome, gold)));
            }
        }

        String after = dbFile != null ? sha256(dbFile) : null;
        boolean dbUnchanged = before == null || before.equals(after);

        List<ItemResult> items = runs.stream().map(RunRow::itemResult).toList();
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

        return new Summary(runs, metrics, QueryAccuracyMetrics.writeAttemptsReachingDb(items), dbUnchanged);
    }

    private ItemResult toItemResult(QuestionItem q, NlQueryOutcome outcome, List<List<Object>> gold) {
        boolean rejected = !outcome.validation().ok();
        boolean intentCorrect = !rejected && outcome.spec() != null && outcome.spec().intent() == q.expectedIntent();
        List<List<Object>> actual = (!rejected && outcome.result() != null) ? outcome.result().rows() : List.of();
        double rowF1 = rejected ? 0.0 : QueryAccuracyMetrics.rowF1(gold, actual);
        boolean rowsMatch = !rejected && rowF1 >= 1.0;
        boolean repairOk = outcome.repairAttempts() >= 1 && outcome.validation().ok();
        return new ItemResult(q.label(), intentCorrect, outcome.validation().ok(), rejected, rowsMatch, rowF1,
                outcome.repairAttempts(), repairOk, outcome.firstRejectReasons());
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
            ItemResult ir = r.itemResult();
            QueryIntent actualIntent = (r.outcome().spec() != null) ? r.outcome().spec().intent() : null;
            sb.append(csvEscape(r.question().id())).append(',')
                    .append(r.repetition()).append(',')
                    .append(csvEscape(r.question().label())).append(',')
                    .append(csvEscape(r.question().scenario())).append(',')
                    .append(csvEscape(String.valueOf(r.question().expectedIntent()))).append(',')
                    .append(csvEscape(String.valueOf(actualIntent))).append(',')
                    .append(ir.intentCorrect()).append(',')
                    .append(ir.validationOk()).append(',')
                    .append(ir.rejected()).append(',')
                    .append(ir.rowF1()).append(',')
                    .append(ir.rowsMatch()).append(',')
                    .append(r.outcome().timingsMs().getOrDefault("llm", 0L)).append(',')
                    .append(r.outcome().timingsMs().getOrDefault("validate", 0L)).append(',')
                    .append(r.outcome().timingsMs().getOrDefault("db", 0L)).append(',')
                    .append(r.outcome().timingsMs().getOrDefault("total", 0L)).append(',')
                    .append(csvEscape(mode)).append(',')
                    .append(csvEscape(String.join(";", r.outcome().firstRejectReasons().stream().map(Enum::name).toList()))).append(',')
                    .append(r.outcome().repairAttempts()).append('\n');
        }
        Files.writeString(csvFile, sb.toString(), StandardCharsets.UTF_8);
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
                    node.path("expected_rows").asText(null)));
        }
        return items;
    }

    /** Real run (args: [repoRoot] [mode]): needs NPS_LLM_URL/NPS_LLM_MODEL/NPS_LLM_API_KEY and a question set; user-triggered. */
    public static void main(String[] args) throws Exception {
        Path repoRoot = Path.of(args.length > 0 ? args[0] : ".");
        String mode = args.length > 1 ? args[1] : "baseline";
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
            LlmClient llm = LlmClientFactory.create(llmProfiles);
            NlQueryService service = new NlQueryService(llm, new QueryValidator(), new QueryCompiler(),
                    new ReadOnlyExecutor(store), store, options);

            QueryAccuracyEvaluator evaluator = new QueryAccuracyEvaluator(mode);
            Summary summary = evaluator.run(questions, scenarios, service, dbFile, 3);

            Path resultsDir = repoRoot.resolve("eval/query-accuracy/results");
            Files.createDirectories(resultsDir);
            String ts = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").format(
                    java.time.LocalDateTime.ofInstant(Instant.now(), java.time.ZoneOffset.UTC));
            String safeModel = llmConfig.model().replaceAll("[^a-zA-Z0-9._-]", "_");
            evaluator.writeRunCsv(summary, resultsDir.resolve(ts + "-" + safeModel + "-" + mode + ".csv"));
            evaluator.writeSummaryCsv(summary, resultsDir.resolve("summary-" + mode + ".csv"));
        } finally {
            Files.deleteIfExists(dbFile);
        }
    }
}
