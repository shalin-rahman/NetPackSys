package core.llm.query;

import java.util.Map;

public record NlQueryOutcome(String question, Role role, String rawLlmOutput, QuerySpec spec,
        ValidationResult validation, QueryResult result, Map<String, Long> timingsMs,
        int inputTokens, int outputTokens) {
}
