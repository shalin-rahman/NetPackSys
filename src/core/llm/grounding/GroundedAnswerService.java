package core.llm.grounding;

import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.query.NlQueryOutcome;
import core.llm.query.NlQueryService;
import core.llm.query.QueryResult;
import core.llm.query.QuerySpec;
import core.llm.query.Role;
import core.llm.query.ValidationResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** One call: question -> evidence (via the query-accuracy pipeline) -> explanation under a chosen condition -> verified claims. */
public final class GroundedAnswerService {

    private final NlQueryService queryService;
    private final PromptBuilder promptBuilder;
    private final ClaimVerifier verifier;
    private final LlmClient llm;

    public GroundedAnswerService(NlQueryService queryService, PromptBuilder promptBuilder,
            ClaimVerifier verifier, LlmClient llm) {
        this.queryService = queryService;
        this.promptBuilder = promptBuilder;
        this.verifier = verifier;
        this.llm = llm;
    }

    public ExplanationOutcome explain(String question, Role role, String captureId, Condition condition) {
        long totalStart = System.nanoTime();

        long queryStart = System.nanoTime();
        NlQueryOutcome outcome = queryService.ask(question, role, captureId);
        long queryMs = elapsedMs(queryStart);

        if (outcome.result() == null) {
            Map<String, Long> timings = timings(queryMs, 0, 0, 0, 0, totalStart);
            return new ExplanationOutcome(condition, outcome, null, "", null, List.of(), List.of(),
                    timings, outcome.inputTokens(), outcome.outputTokens(), null, List.of(), false);
        }
        return explainResult(question, captureId, condition, outcome, queryMs, totalStart);
    }

    /**
     * Skips the NL->query step and explains the given result (oracle evidence, T24). {@code query()} of the outcome
     * is a synthetic {@link NlQueryOutcome}: rawLlmOutput "", spec = {@code goldSpec}, validation ok,
     * result = {@code evidence} (an empty result when null), 0 tokens. A null or empty result gives an empty bundle.
     */
    public ExplanationOutcome explainWithEvidence(String question, Role role, String captureId, Condition condition,
            QuerySpec goldSpec, QueryResult evidence) {
        long totalStart = System.nanoTime();
        QueryResult result = evidence != null ? evidence : new QueryResult(List.of(), List.of(), List.of(), 0);
        Map<String, Long> queryTimings = new LinkedHashMap<>();
        queryTimings.put("total", 0L);
        NlQueryOutcome outcome = new NlQueryOutcome(question, role, "", goldSpec,
                new ValidationResult(true, List.of()), result, queryTimings, 0, 0, 0, List.of());
        return explainResult(question, captureId, condition, outcome, 0, totalStart);
    }

    /**
     * D built on an existing C outcome: the same query, bundle and first answer, plus the one revision round (T25).
     * No call is made when nothing is flagged, so D then equals C. Tokens and timings include C's.
     */
    public ExplanationOutcome revise(ExplanationOutcome c) {
        if (c.condition() != Condition.C_GROUNDED) {
            throw new IllegalArgumentException("revise needs a C_GROUNDED outcome, got " + c.condition());
        }
        ExplanationOutcome d = new ExplanationOutcome(Condition.D_REVISED, c.query(), c.bundle(), c.rawLlmOutput(),
                c.answer(), c.verified(), c.contentVerified(), c.timingsMs(), c.inputTokens(), c.outputTokens(),
                c.initialAnswer(), c.initialVerified(), false);
        List<VerifiedClaim> flagged = flagged(d.verified());
        if (flagged.isEmpty()) {
            return d;
        }
        long reviseStart = System.nanoTime();
        Call revision = call(promptBuilder.buildRevision(d.bundle(), d.answer(), flagged));
        long reviseMs = elapsedMs(reviseStart);

        String rawLlmOutput = d.rawLlmOutput();
        GroundedAnswer answer = d.answer();
        List<VerifiedClaim> verified = d.verified();
        List<VerifiedClaim> contentVerified = d.contentVerified();
        long reverifyMs = 0;
        boolean revised = false;
        GroundedAnswer revisedAnswer = GroundedAnswer.fromJson(revision.text());
        if (!revisedAnswer.parseError()) {
            long reverifyStart = System.nanoTime();
            rawLlmOutput = revision.text();
            answer = revisedAnswer;
            verified = verifier.verify(answer, d.bundle());
            contentVerified = verifier.verifyContent(answer, d.bundle());
            reverifyMs = elapsedMs(reverifyStart);
            revised = true;
        }

        Map<String, Long> timings = new LinkedHashMap<>(d.timingsMs());
        timings.put("llm_revise", reviseMs);
        timings.merge("verify", reverifyMs, Long::sum);
        timings.merge("total", reviseMs + reverifyMs, Long::sum);

        return new ExplanationOutcome(Condition.D_REVISED, d.query(), d.bundle(), rawLlmOutput, answer, verified,
                contentVerified, timings, d.inputTokens() + revision.inputTokens(),
                d.outputTokens() + revision.outputTokens(), d.initialAnswer(), d.initialVerified(), revised);
    }

    private ExplanationOutcome explainResult(String question, String captureId, Condition condition,
            NlQueryOutcome outcome, long queryMs, long totalStart) {
        long bundleStart = System.nanoTime();
        EvidenceBundle bundle = EvidenceBundle.from(question, captureId, null, outcome.result());
        long bundleMs = elapsedMs(bundleStart);

        long llmStart = System.nanoTime();
        Call first = call(promptBuilder.build(condition, bundle));
        long llmMs = elapsedMs(llmStart);

        long verifyStart = System.nanoTime();
        String rawLlmOutput = first.text();
        GroundedAnswer answer = GroundedAnswer.fromJson(rawLlmOutput);
        List<VerifiedClaim> verified = verifier.verify(answer, bundle);
        List<VerifiedClaim> contentVerified = verifier.verifyContent(answer, bundle);
        long verifyMs = elapsedMs(verifyStart);

        int inputTokens = outcome.inputTokens() + first.inputTokens();
        int outputTokens = outcome.outputTokens() + first.outputTokens();
        Map<String, Long> timings = timings(queryMs, bundleMs, llmMs, 0, verifyMs, totalStart);

        ExplanationOutcome answered = new ExplanationOutcome(
                condition == Condition.D_REVISED ? Condition.C_GROUNDED : condition, outcome, bundle, rawLlmOutput,
                answer, verified, contentVerified, timings, inputTokens, outputTokens, answer, verified, false);
        return condition == Condition.D_REVISED ? revise(answered) : answered;
    }
    /** FACT claims the citation-based check labelled UNSUPPORTED or CONTRADICTED: what D sends back for revision. */
    private static List<VerifiedClaim> flagged(List<VerifiedClaim> verified) {
        return verified.stream()
                .filter(v -> v.claim().kind() == Claim.Kind.FACT)
                .filter(v -> v.label() == ClaimLabel.UNSUPPORTED || v.label() == ClaimLabel.CONTRADICTED)
                .toList();
    }

    /** One LLM call; a failed call gives empty text (which parses as a parse error) and 0 tokens. */
    private Call call(LlmRequest request) {
        try {
            LlmResponse response = llm.complete(request);
            return new Call(response.text() == null ? "" : response.text(),
                    response.inputTokens(), response.outputTokens());
        } catch (LlmException e) {
            return new Call("", 0, 0);
        }
    }

    private record Call(String text, int inputTokens, int outputTokens) {
    }

    private static Map<String, Long> timings(long queryMs, long bundleMs, long llmMs, long reviseMs, long verifyMs,
            long totalStart) {
        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("query", queryMs);
        timings.put("bundle", bundleMs);
        timings.put("llm_explain", llmMs);
        timings.put("llm_revise", reviseMs);
        timings.put("verify", verifyMs);
        timings.put("total", elapsedMs(totalStart));
        return timings;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
