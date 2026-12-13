package core.llm.grounding;

import core.llm.query.NlQueryOutcome;

import java.util.List;
import java.util.Map;

public record ExplanationOutcome(Condition condition, NlQueryOutcome query, EvidenceBundle bundle,
        String rawLlmOutput, GroundedAnswer answer, List<VerifiedClaim> verified,
        Map<String, Long> timingsMs, int inputTokens, int outputTokens) {
}
