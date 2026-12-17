package core.llm.grounding;

import core.llm.query.NlQueryOutcome;

import java.util.List;
import java.util.Map;

/**
 * {@code verified} is the citation-based check (every condition; A/B's uncited FACTs are MISSING_CITATION);
 * {@code contentVerified} is the citation-free check against the whole bundle, also for every condition.
 */
public record ExplanationOutcome(Condition condition, NlQueryOutcome query, EvidenceBundle bundle,
        String rawLlmOutput, GroundedAnswer answer, List<VerifiedClaim> verified,
        List<VerifiedClaim> contentVerified,
        Map<String, Long> timingsMs, int inputTokens, int outputTokens) {
}
