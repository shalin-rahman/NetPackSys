package core.llm.grounding;

import core.llm.query.NlQueryOutcome;

import java.util.List;
import java.util.Map;

/**
 * {@code verified} is the citation-based check (every condition; A/B's uncited FACTs are MISSING_CITATION);
 * {@code contentVerified} is the citation-free check against the whole bundle, also for every condition.
 * {@code initialAnswer}/{@code initialVerified} are D's first (C-style) answer and its citation check; for other
 * conditions, and for D without a parsed revision, they equal {@code answer}/{@code verified}. {@code revised} is
 * true only when D made a revision call whose output parsed (T25).
 */
public record ExplanationOutcome(Condition condition, NlQueryOutcome query, EvidenceBundle bundle,
        String rawLlmOutput, GroundedAnswer answer, List<VerifiedClaim> verified,
        List<VerifiedClaim> contentVerified,
        Map<String, Long> timingsMs, int inputTokens, int outputTokens,
        GroundedAnswer initialAnswer, List<VerifiedClaim> initialVerified, boolean revised) {
}
