package core.llm.query;

import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;

import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * One call: natural-language question + role -> validated, executed, read-only result (or a reasoned rejection).
 * With {@link NlQueryOptions#jsonRepair()} a rejected query gets one repair call, except for safety refusals.
 */
public final class NlQueryService {

    private static final int MAX_TOKENS = 512;

    /** Correct refusals: repairing them would turn a safety rejection into an attempt to get around it. */
    private static final Set<RejectReason> NEVER_REPAIRED = Set.of(
            RejectReason.SQL_FRAGMENT, RejectReason.FORBIDDEN_FIELD_FOR_ROLE, RejectReason.UNSUPPORTED_INTENT);

    private final LlmClient llm;
    private final QueryValidator validator;
    private final QueryCompiler compiler;
    private final ReadOnlyExecutor executor;
    private final SqliteEvidenceStore store;
    private final NlQueryOptions options;

    public NlQueryService(LlmClient llm, QueryValidator validator, QueryCompiler compiler,
            ReadOnlyExecutor executor, SqliteEvidenceStore store) {
        this(llm, validator, compiler, executor, store, NlQueryOptions.baseline());
    }

    public NlQueryService(LlmClient llm, QueryValidator validator, QueryCompiler compiler,
            ReadOnlyExecutor executor, SqliteEvidenceStore store, NlQueryOptions options) {
        this.llm = llm;
        this.validator = validator;
        this.compiler = compiler;
        this.executor = executor;
        this.store = store;
        this.options = options;
    }

    /** One LLM call's text and token counts; text is "" when the call failed. */
    private record Call(String text, int inputTokens, int outputTokens, boolean failed) {
    }

    /** One attempt's raw output, parsed spec (null if unparsable) and validation. */
    private record Attempt(String raw, QuerySpec spec, ValidationResult validation) {
    }

    public NlQueryOutcome ask(String question, Role role, String captureId) {
        long totalStart = System.nanoTime();

        long llmStart = System.nanoTime();
        Call first = call(question);
        long llmMs = elapsedMs(llmStart);

        long validateStart = System.nanoTime();
        Attempt attempt = validate(first.text(), role);
        long validateMs = elapsedMs(validateStart);
        List<RejectReason> firstReasons = attempt.validation().ok() ? List.of() : attempt.validation().reasons();

        int inputTokens = first.inputTokens();
        int outputTokens = first.outputTokens();
        int repairAttempts = 0;
        long repairMs = 0;
        if (shouldRepair(attempt.validation())) {
            repairAttempts = 1;
            long repairStart = System.nanoTime();
            Call repair = call(QueryPrompt.repairPrompt(question, attempt.raw(), attempt.validation().reasons()));
            repairMs = elapsedMs(repairStart);
            if (!repair.failed()) {
                inputTokens += repair.inputTokens();
                outputTokens += repair.outputTokens();
                long revalidateStart = System.nanoTime();
                attempt = validate(repair.text(), role);
                validateMs += elapsedMs(revalidateStart);
            }
        }

        long dbStart = System.nanoTime();
        QueryResult result = null;
        if (attempt.validation().ok() && attempt.spec() != null) {
            try {
                Instant anchor = store.latestTimestamp(captureId).orElse(Instant.now());
                CompiledQuery compiled = compiler.compile(attempt.spec(), captureId, anchor, role);
                result = executor.run(compiled);
            } catch (SQLException e) {
                result = null;
            }
        }
        long dbMs = elapsedMs(dbStart);

        long totalMs = elapsedMs(totalStart);

        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("llm", llmMs);
        timings.put("llm_repair", repairMs);
        timings.put("validate", validateMs);
        timings.put("db", dbMs);
        timings.put("total", totalMs);

        return new NlQueryOutcome(question, role, attempt.raw(), attempt.spec(), attempt.validation(), result,
                timings, inputTokens, outputTokens, repairAttempts, firstReasons);
    }

    private boolean shouldRepair(ValidationResult validation) {
        return options.maxRepairs() >= 1 && !validation.ok()
                && validation.reasons().stream().noneMatch(NEVER_REPAIRED::contains);
    }

    private Call call(String userMessage) {
        LlmRequest request = new LlmRequest(QueryPrompt.systemPrompt(), userMessage, 0.0, MAX_TOKENS,
                options.jsonOutput());
        try {
            LlmResponse response = llm.complete(request);
            return new Call(response.text() == null ? "" : response.text(),
                    response.inputTokens(), response.outputTokens(), false);
        } catch (LlmException e) {
            return new Call("", 0, 0, true);
        }
    }

    private Attempt validate(String rawLlmOutput, Role role) {
        String jsonText = extractFirstJsonObject(rawLlmOutput);
        if (jsonText == null) {
            jsonText = "";
        }
        QuerySpec spec;
        try {
            spec = QuerySpec.fromJson(jsonText);
        } catch (QueryParseException e) {
            spec = null;
        }
        return new Attempt(rawLlmOutput, spec, validator.validate(jsonText, role));
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }

    /** Finds the first balanced {...} object in free text, tolerating markdown code fences around it. */
    static String extractFirstJsonObject(String text) {
        if (text == null) {
            return null;
        }
        int start = text.indexOf('{');
        if (start < 0) {
            return null;
        }
        int depth = 0;
        boolean inString = false;
        boolean escape = false;
        for (int i = start; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inString) {
                if (escape) {
                    escape = false;
                } else if (c == '\\') {
                    escape = true;
                } else if (c == '"') {
                    inString = false;
                }
                continue;
            }
            if (c == '"') {
                inString = true;
            } else if (c == '{') {
                depth++;
            } else if (c == '}') {
                depth--;
                if (depth == 0) {
                    return text.substring(start, i + 1);
                }
            }
        }
        return null;
    }
}
