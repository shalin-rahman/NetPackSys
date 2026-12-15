package core.llm.query;

import core.evidence.SqliteEvidenceStore;
import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;

import java.sql.SQLException;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

/** One call: natural-language question + role -> validated, executed, read-only result (or a reasoned rejection). */
public final class NlQueryService {

    private static final int MAX_TOKENS = 512;

    private final LlmClient llm;
    private final QueryValidator validator;
    private final QueryCompiler compiler;
    private final ReadOnlyExecutor executor;
    private final SqliteEvidenceStore store;

    public NlQueryService(LlmClient llm, QueryValidator validator, QueryCompiler compiler,
            ReadOnlyExecutor executor, SqliteEvidenceStore store) {
        this.llm = llm;
        this.validator = validator;
        this.compiler = compiler;
        this.executor = executor;
        this.store = store;
    }

    public NlQueryOutcome ask(String question, Role role, String captureId) {
        long totalStart = System.nanoTime();

        LlmRequest request = new LlmRequest(QueryPrompt.systemPrompt(), question, 0.0, MAX_TOKENS);

        long llmStart = System.nanoTime();
        String rawLlmOutput = "";
        int inputTokens = 0;
        int outputTokens = 0;
        try {
            LlmResponse response = llm.complete(request);
            rawLlmOutput = response.text() == null ? "" : response.text();
            inputTokens = response.inputTokens();
            outputTokens = response.outputTokens();
        } catch (LlmException e) {
            rawLlmOutput = "";
        }
        long llmMs = elapsedMs(llmStart);

        long validateStart = System.nanoTime();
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
        ValidationResult validation = validator.validate(jsonText, role);
        long validateMs = elapsedMs(validateStart);

        long dbStart = System.nanoTime();
        QueryResult result = null;
        if (validation.ok() && spec != null) {
            try {
                Instant anchor = store.latestTimestamp(captureId).orElse(Instant.now());
                CompiledQuery compiled = compiler.compile(spec, captureId, anchor, role);
                result = executor.run(compiled);
            } catch (SQLException e) {
                result = null;
            }
        }
        long dbMs = elapsedMs(dbStart);

        long totalMs = elapsedMs(totalStart);

        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("llm", llmMs);
        timings.put("validate", validateMs);
        timings.put("db", dbMs);
        timings.put("total", totalMs);

        return new NlQueryOutcome(question, role, rawLlmOutput, spec, validation, result,
                timings, inputTokens, outputTokens);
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
