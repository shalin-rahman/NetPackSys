package core.llm.grounding;

import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;
import core.llm.query.NlQueryOutcome;
import core.llm.query.NlQueryService;
import core.llm.query.Role;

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
            Map<String, Long> timings = timings(queryMs, 0, 0, 0, totalStart);
            return new ExplanationOutcome(condition, outcome, null, "", null, List.of(),
                    timings, outcome.inputTokens(), outcome.outputTokens());
        }

        long bundleStart = System.nanoTime();
        EvidenceBundle bundle = EvidenceBundle.from(question, captureId, null, outcome.result());
        long bundleMs = elapsedMs(bundleStart);

        long llmStart = System.nanoTime();
        LlmRequest request = promptBuilder.build(condition, bundle);
        String rawLlmOutput = "";
        int explainInputTokens = 0;
        int explainOutputTokens = 0;
        try {
            LlmResponse response = llm.complete(request);
            rawLlmOutput = response.text() == null ? "" : response.text();
            explainInputTokens = response.inputTokens();
            explainOutputTokens = response.outputTokens();
        } catch (LlmException e) {
            rawLlmOutput = "";
        }
        long llmMs = elapsedMs(llmStart);

        long verifyStart = System.nanoTime();
        GroundedAnswer answer = null;
        List<VerifiedClaim> verified = List.of();
        if (condition == Condition.C_GROUNDED) {
            answer = GroundedAnswer.fromJson(rawLlmOutput);
            verified = verifier.verify(answer, bundle);
        }
        long verifyMs = elapsedMs(verifyStart);

        Map<String, Long> timings = timings(queryMs, bundleMs, llmMs, verifyMs, totalStart);

        return new ExplanationOutcome(condition, outcome, bundle, rawLlmOutput, answer, verified,
                timings, outcome.inputTokens() + explainInputTokens, outcome.outputTokens() + explainOutputTokens);
    }

    private static Map<String, Long> timings(long queryMs, long bundleMs, long llmMs, long verifyMs, long totalStart) {
        Map<String, Long> timings = new LinkedHashMap<>();
        timings.put("query", queryMs);
        timings.put("bundle", bundleMs);
        timings.put("llm_explain", llmMs);
        timings.put("verify", verifyMs);
        timings.put("total", elapsedMs(totalStart));
        return timings;
    }

    private static long elapsedMs(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000;
    }
}
