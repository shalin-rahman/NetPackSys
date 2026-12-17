package core.llm.query;

import java.util.List;
import java.util.Map;

/**
 * {@code rawLlmOutput}, {@code spec} and {@code validation} describe the final attempt; {@code firstRejectReasons}
 * keeps the first attempt's reasons (empty if it passed). {@code repairAttempts} is 0 or 1.
 */
public record NlQueryOutcome(String question, Role role, String rawLlmOutput, QuerySpec spec,
        ValidationResult validation, QueryResult result, Map<String, Long> timingsMs,
        int inputTokens, int outputTokens, int repairAttempts, List<RejectReason> firstRejectReasons) {
}
