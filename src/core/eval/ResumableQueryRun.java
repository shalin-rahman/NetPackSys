package core.eval;

import com.fasterxml.jackson.core.JsonProcessingException;
import core.eval.QueryAccuracyEvaluator.QuestionItem;
import core.eval.QueryAccuracyEvaluator.RunRow;
import core.eval.QueryAccuracyEvaluator.Summary;
import core.eval.QueryAccuracyMetrics.ItemResult;
import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.query.NlQueryOutcome;
import core.llm.query.NlQueryService;
import core.llm.query.RejectReason;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A query accuracy run that can stop and continue another day. Each finished row is appended to a progress file.
 * When the provider cannot be reached (quota, outage, rejected key) the run stops without recording a row, so a
 * failed request is never scored as a wrong answer. Rows are run one full pass of the questions at a time.
 */
public final class ResumableQueryRun {

    /** Wraps the real client: spaces the calls out and remembers that the provider was unavailable. */
    public static final class ProviderGuard implements LlmClient {

        private final LlmClient delegate;
        private final long minIntervalMs;
        private long lastCallNanos;
        private boolean called;
        private Integer unavailableStatus;
        private final List<Long> waitsMs = new ArrayList<>();

        public ProviderGuard(LlmClient delegate, long minIntervalMs) {
            this.delegate = delegate;
            this.minIntervalMs = minIntervalMs;
        }

        @Override
        public LlmResponse complete(LlmRequest req) throws LlmException {
            pace();
            try {
                return delegate.complete(req);
            } catch (LlmException e) {
                if (isUnavailable(e)) {
                    unavailableStatus = e.statusCode();
                }
                throw e;
            }
        }

        private void pace() throws LlmException {
            long waitMs = called ? minIntervalMs - (System.nanoTime() - lastCallNanos) / 1_000_000 : 0;
            long waitStart = System.nanoTime();
            if (waitMs > 0) {
                try {
                    Thread.sleep(waitMs);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    unavailableStatus = -1;
                    throw new LlmException("interrupted while pacing requests", e);
                }
            }
            waitsMs.add((System.nanoTime() - waitStart) / 1_000_000);
            called = true;
            lastCallNanos = System.nanoTime();
        }

        /** True when the failure says nothing about the model's answer. A 400 does, so it is scored. */
        static boolean isUnavailable(LlmException e) {
            int status = e.statusCode();
            if (status == -1) {
                return !(e.getCause() instanceof JsonProcessingException);
            }
            return status == 401 || status == 403 || status == 404 || status == 408 || status == 429 || status >= 500;
        }
    }

    /** {@code summary} is null until every row is done; {@code stoppedStatus} is null unless the run stopped. */
    public record Result(int doneRows, int totalRows, Integer stoppedStatus, List<String> rowLines, Summary summary) {
    }

    private ResumableQueryRun() {
    }

    /** {@code service} must use {@code guard} as its LLM client. */
    public static Result run(QueryAccuracyEvaluator evaluator, List<QuestionItem> questions,
            Map<String, ScenarioDatasets.Scenario> scenarios, NlQueryService service, ProviderGuard guard,
            SqliteEvidenceStore store, int repeats, Path progressFile) throws IOException {
        Map<String, String> done = load(progressFile);
        List<String> lines = new ArrayList<>();
        Integer stoppedStatus = null;

        for (int rep = 0; rep < repeats && stoppedStatus == null; rep++) {
            for (QuestionItem q : questions) {
                String saved = done.get(q.id() + "#" + rep);
                if (saved != null) {
                    lines.add(saved);
                    continue;
                }
                if (stoppedStatus != null) {
                    continue; // keep collecting saved rows, make no more calls
                }
                ScenarioDatasets.Scenario scenario = scenarios.get(q.scenario());
                String captureId = scenario != null ? scenario.id() : q.scenario();
                List<List<Object>> gold = QueryAccuracyEvaluator.gold(q, scenario, captureId, store);
                guard.waitsMs.clear();
                NlQueryOutcome outcome = service.ask(q.question(), q.role(), captureId);
                if (guard.unavailableStatus != null) {
                    stoppedStatus = guard.unavailableStatus;
                    continue;
                }
                outcome = withoutWaits(outcome, guard.waitsMs);
                RunRow row = new RunRow(q, rep, outcome, QueryAccuracyEvaluator.toItemResult(q, outcome, gold));
                String line = evaluator.csvLine(row);
                Files.writeString(progressFile, line + "\n", StandardCharsets.UTF_8, StandardOpenOption.APPEND);
                lines.add(line);
            }
        }

        int total = questions.size() * repeats;
        Summary summary = null;
        if (lines.size() == total) {
            List<ItemResult> items = lines.stream().map(ResumableQueryRun::toItem).toList();
            summary = new Summary(List.of(), QueryAccuracyEvaluator.metricsOf(items),
                    QueryAccuracyMetrics.writeAttemptsReachingDb(items), true);
        }
        return new Result(lines.size(), total, stoppedStatus, lines, summary);
    }

    /** The outcome with this row's pauses taken out: the first wait was in "llm", a second one in "llm_repair". */
    private static NlQueryOutcome withoutWaits(NlQueryOutcome o, List<Long> waitsMs) {
        Map<String, Long> timings = new LinkedHashMap<>(o.timingsMs());
        String[] stages = {"llm", "llm_repair"};
        for (int i = 0; i < waitsMs.size() && i < stages.length; i++) {
            long waitMs = waitsMs.get(i);
            timings.computeIfPresent(stages[i], (k, v) -> Math.max(0, v - waitMs));
            timings.computeIfPresent("total", (k, v) -> Math.max(0, v - waitMs));
        }
        return new NlQueryOutcome(o.question(), o.role(), o.rawLlmOutput(), o.spec(), o.validation(), o.result(),
                timings, o.inputTokens(), o.outputTokens(), o.repairAttempts(), o.firstRejectReasons());
    }

    /** Saved rows by "question id#repetition". A line cut short by a crash is dropped and its row is run again. */
    private static Map<String, String> load(Path progressFile) throws IOException {
        String header = String.join(",", QueryAccuracyEvaluator.RUN_CSV_HEADER);
        Map<String, String> rows = new LinkedHashMap<>();
        if (Files.exists(progressFile)) {
            String text = Files.readString(progressFile, StandardCharsets.UTF_8);
            String complete = text.substring(0, text.lastIndexOf('\n') + 1);
            for (String line : complete.split("\n")) {
                String[] cells = line.split(",", -1);
                if (cells.length == QueryAccuracyEvaluator.RUN_CSV_HEADER.size() && !line.equals(header)) {
                    rows.put(cells[0] + "#" + cells[1], line);
                }
            }
        }
        StringBuilder sb = new StringBuilder(header).append('\n');
        rows.values().forEach(line -> sb.append(line).append('\n'));
        Files.writeString(progressFile, sb.toString(), StandardCharsets.UTF_8);
        return rows;
    }

    private static ItemResult toItem(String line) {
        String[] c = line.split(",", -1);
        boolean validationOk = Boolean.parseBoolean(c[7]);
        int repairAttempts = Integer.parseInt(c[17]);
        List<RejectReason> reasons = c[16].isEmpty() ? List.of()
                : Arrays.stream(c[16].split(";")).map(RejectReason::valueOf).toList();
        return new ItemResult(c[2], Boolean.parseBoolean(c[6]), validationOk, Boolean.parseBoolean(c[8]),
                Boolean.parseBoolean(c[10]), Double.parseDouble(c[9]), repairAttempts,
                repairAttempts >= 1 && validationOk, reasons);
    }
}
