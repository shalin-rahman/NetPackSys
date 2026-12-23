package presenter;

import core.llm.LlmException;
import core.llm.grounding.Claim;
import core.llm.grounding.ClaimLabel;
import core.llm.grounding.Condition;
import core.llm.grounding.EvidenceBundle;
import core.llm.grounding.EvidenceItem;
import core.llm.grounding.ExplanationOutcome;
import core.llm.grounding.GroundedAnswerService;
import core.llm.grounding.VerifiedClaim;
import core.llm.query.NlQueryOutcome;
import core.llm.query.QueryResult;
import core.llm.query.RejectReason;
import core.llm.query.Role;
import core.llm.query.ValidationResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/** Drives the Ask tab: runs a question through the grounded-answer pipeline and shapes the result for the view. */
public final class AskPresenter {

    private static final Map<RejectReason, String> REJECT_MESSAGES = Map.of(
            RejectReason.MALFORMED_JSON,
            "The model's answer wasn't in a format this app could read. Try rephrasing your question.",
            RejectReason.UNKNOWN_FIELD,
            "The question refers to information this app doesn't track. Try naming a host, port or protocol.",
            RejectReason.UNKNOWN_OP,
            "The question uses a comparison this app doesn't support. Try naming a host, port or protocol.",
            RejectReason.BAD_VALUE_TYPE,
            "The question's value didn't match what was expected. Try naming a host, port or protocol.",
            RejectReason.LIMIT_MISSING,
            "The question didn't say how many results to show. Try asking for a specific number, e.g. \"top 5\".",
            RejectReason.LIMIT_TOO_HIGH,
            "The question asked for too many results. Try asking for fewer results.",
            RejectReason.FORBIDDEN_FIELD_FOR_ROLE,
            "The Viewer role can't read packet payload fields (Info, HTTP/DNS/TLS details). "
                    + "Switch to Analyst or ask about addresses, ports or protocols.",
            RejectReason.UNSUPPORTED_INTENT,
            "This app doesn't know how to answer that kind of question yet. Try naming a host, port or protocol.",
            RejectReason.SQL_FRAGMENT,
            "The question included text that isn't allowed here. Try rephrasing in plain language.");

    private final GroundedAnswerService svc;
    private final RecordingLlmClient llm;
    private final Role role;
    private final String captureId;
    private final EvidenceSession session;

    static final String LOG_CHANGED = "A different log was loaded. Ask again.";
    static final String UNREADABLE_ANSWER = "Couldn't read the model's answer. Try asking again; the query's rows "
            + "are under \"How this answer was produced\".";

    static final String REVISED = "The checker found problems in the first answer, so the model revised it once. "
            + "A revision can remove claims. Flagged in the first answer:";
    static final String NOT_REVISED = "The checker found problems, but the model couldn't revise the answer. "
            + "This is the first answer.";

    private volatile EvidenceBundle lastBundle;

    public AskPresenter(GroundedAnswerService svc, RecordingLlmClient llm, Role role, String captureId) {
        this(svc, llm, role, captureId, null);
    }

    /** With a session, {@link #ask} holds it open for the whole question so loading another log can't close it mid-query. */
    public AskPresenter(GroundedAnswerService svc, RecordingLlmClient llm, Role role, String captureId,
                        EvidenceSession session) {
        this.svc = svc;
        this.llm = llm;
        this.role = role;
        this.captureId = captureId;
        this.session = session;
    }

    public AskViewModel ask(String question) {
        if (session == null) {
            return answer(question);
        }
        if (!session.acquire()) {
            return new AskViewModel("ERROR", LOG_CHANGED, List.of(), List.of(), List.of(), "", "", List.of(),
                    List.of(), List.of(), "", false, "(no call was made to the model)");
        }
        try {
            return answer(question);
        } finally {
            session.release();
        }
    }

    private AskViewModel answer(String question) {
        llm.reset();
        lastBundle = null;

        ExplanationOutcome outcome;
        try {
            outcome = svc.explain(question, role, captureId, Condition.D_REVISED);
        } catch (RuntimeException e) {
            return new AskViewModel("ERROR", rejectionText(UserMessages.fromException(UserMessages.Operation.ASK, e)),
                    List.of(), List.of(), List.of(), "", "", List.of(), List.of(), List.of(), "", false,
                    llmRequestsText(llm.exchanges()));
        }

        NlQueryOutcome query = outcome.query();
        String queryJson = query.rawLlmOutput() == null ? "" : query.rawLlmOutput();
        List<String> validationIssues = validationIssues(query.validation());
        String timingText = timingText(outcome.timingsMs());
        String tokensText = tokensText(outcome.inputTokens(), outcome.outputTokens());
        String llmRequestsText = llmRequestsText(llm.exchanges());

        QueryResult result = query.result();
        List<String> resultColumns = result == null ? List.of() : result.columns();
        List<List<String>> resultRows = result == null ? List.of() : toStringRows(result.rows());
        boolean evidenceTruncated = outcome.bundle() != null && outcome.bundle().truncated();
        lastBundle = outcome.bundle();

        // A failed revision call still leaves a first answer to show, so it is not an error for the whole question.
        List<VerifiedClaim> flagged = flaggedFacts(outcome.initialVerified());
        Optional<LlmException> failure = llm.lastError();
        if (failure.isPresent() && flagged.isEmpty()) {
            return new AskViewModel("ERROR", rejectionText(UserMessages.fromException(UserMessages.Operation.ASK, failure.get())),
                    List.of(), List.of(), List.of(), timingText, queryJson, validationIssues,
                    resultColumns, resultRows, tokensText, evidenceTruncated, llmRequestsText);
        }

        if (!query.validation().ok()) {
            String text = String.join(" ", distinctMessages(query.validation().reasons()));
            return new AskViewModel("REJECTED", text, List.of(), List.of(), List.of(), timingText,
                    queryJson, validationIssues, resultColumns, resultRows, tokensText, evidenceTruncated, llmRequestsText);
        }

        if (result == null) {
            return new AskViewModel("ERROR",
                    "Evidence database error. Reload the log; check free space in the temp folder.",
                    List.of(), List.of(), List.of(), timingText, queryJson, validationIssues,
                    resultColumns, resultRows, tokensText, evidenceTruncated, llmRequestsText);
        }

        if (outcome.answer() == null || outcome.answer().parseError()) {
            // The query ran but the explanation was not valid JSON; "Answered" with no claims would read as "no evidence".
            return new AskViewModel("ERROR", UNREADABLE_ANSWER, List.of(), List.of(), List.of(), timingText,
                    queryJson, validationIssues, resultColumns, resultRows, tokensText, evidenceTruncated, llmRequestsText);
        }

        List<ClaimLine> facts = new ArrayList<>();
        List<ClaimLine> interpretations = new ArrayList<>();
        for (VerifiedClaim verified : outcome.verified()) {
            ClaimLine line = new ClaimLine(verified.claim().text(), verified.label().name(), verified.claim().evidence());
            if (verified.claim().kind() == Claim.Kind.FACT) {
                facts.add(line);
            } else {
                interpretations.add(line);
            }
        }
        List<String> insufficient = outcome.answer().insufficientEvidence();

        return new AskViewModel("OK", "", facts, interpretations, insufficient, timingText,
                queryJson, validationIssues, resultColumns, resultRows, tokensText, evidenceTruncated, llmRequestsText,
                revisionNote(outcome.revised(), flagged));
    }

    /** The FACT claims of the first answer that made the pipeline ask for a revision. */
    private static List<VerifiedClaim> flaggedFacts(List<VerifiedClaim> verified) {
        return verified.stream()
                .filter(v -> v.claim().kind() == Claim.Kind.FACT)
                .filter(v -> v.label() == ClaimLabel.UNSUPPORTED || v.label() == ClaimLabel.CONTRADICTED)
                .toList();
    }

    private static String revisionNote(boolean revised, List<VerifiedClaim> flagged) {
        if (flagged.isEmpty()) {
            return "";
        }
        if (!revised) {
            return NOT_REVISED;
        }
        StringBuilder sb = new StringBuilder(REVISED);
        for (VerifiedClaim v : flagged) {
            sb.append("\nâ€¢ ").append(v.claim().text())
                    .append(" (").append(v.label().name().toLowerCase(Locale.ROOT)).append(')');
        }
        return sb.toString();
    }

    public Optional<Long> frameForCitation(String evidenceId) {
        EvidenceBundle bundle = lastBundle;
        if (bundle == null || evidenceId == null) {
            return Optional.empty();
        }
        return bundle.byId(evidenceId).map(EvidenceItem::frameNo);
    }

    /**
     * True when {@code evidenceId} is a real citation from the last answer, even if it has no single
     * {@link #frameForCitation row to select} (e.g. it summarizes an aggregate query like top talkers or a
     * protocol breakdown rather than one packet).
     */
    public boolean isKnownCitation(String evidenceId) {
        EvidenceBundle bundle = lastBundle;
        return bundle != null && evidenceId != null && bundle.byId(evidenceId).isPresent();
    }

    static String rejectMessage(RejectReason reason) {
        return REJECT_MESSAGES.get(reason);
    }

    static String badgeClass(String label) {
        if (label == null) {
            return "badge-muted";
        }
        try {
            return switch (ClaimLabel.valueOf(label)) {
                case SUPPORTED -> "badge-ok";
                case UNSUPPORTED -> "badge-warn";
                case CONTRADICTED -> "badge-error";
                case UNCHECKABLE -> "badge-muted";
            };
        } catch (IllegalArgumentException e) {
            return "badge-muted";
        }
    }

    private static List<String> validationIssues(ValidationResult validation) {
        if (validation.ok()) {
            return List.of();
        }
        List<String> issues = new ArrayList<>();
        for (RejectReason reason : validation.reasons()) {
            issues.add(rejectMessage(reason));
        }
        return issues;
    }

    private static List<String> distinctMessages(List<RejectReason> reasons) {
        List<String> messages = new ArrayList<>();
        for (RejectReason reason : reasons) {
            String message = rejectMessage(reason);
            if (!messages.contains(message)) {
                messages.add(message);
            }
        }
        return messages;
    }

    private static String rejectionText(UserMessages.UserMessage msg) {
        StringBuilder sb = new StringBuilder(msg.title());
        if (!msg.what().isEmpty()) {
            sb.append(": ").append(msg.what());
        }
        if (!msg.hint().isEmpty()) {
            sb.append(' ').append(msg.hint());
        }
        return sb.toString();
    }

    private static String timingText(Map<String, Long> timingsMs) {
        Long total = timingsMs.get("total");
        double seconds = (total == null ? 0L : total) / 1000.0;
        return String.format(Locale.ROOT, "%.1f s", seconds);
    }

    private static String tokensText(int inputTokens, int outputTokens) {
        return "in " + inputTokens + " · out " + outputTokens + " tokens";
    }

    /** What was actually sent to (and heard back from) the model, call by call: model, temperature, max_tokens,
     * the system/user prompt text, and the response's token counts and latency. Shown verbatim, nothing hidden. */
    private static String llmRequestsText(List<RecordingLlmClient.Exchange> exchanges) {
        if (exchanges.isEmpty()) {
            return "(no call was made to the model)";
        }
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < exchanges.size(); i++) {
            RecordingLlmClient.Exchange exchange = exchanges.get(i);
            if (i > 0) {
                sb.append("\n\n");
            }
            sb.append("Call ").append(i + 1).append(" of ").append(exchanges.size())
                    .append(i == 0 ? " (generate the query)" : i == 1 ? " (generate the answer)"
                            : " (revise the answer)").append('\n');
            sb.append("model: ").append(exchange.response() != null ? exchange.response().model() : "(call failed)")
                    .append(" · temperature ").append(exchange.request().temperature())
                    .append(" · max_tokens ").append(exchange.request().maxTokens());
            if (exchange.response() != null) {
                sb.append(" · ").append(exchange.response().inputTokens()).append(" in / ")
                        .append(exchange.response().outputTokens()).append(" out tokens, ")
                        .append(exchange.response().latencyMs()).append(" ms");
            }
            sb.append("\nsystem: ").append(exchange.request().system());
            sb.append("\nuser: ").append(exchange.request().user());
        }
        return sb.toString();
    }

    private static List<List<String>> toStringRows(List<List<Object>> rows) {
        List<List<String>> out = new ArrayList<>();
        for (List<Object> row : rows) {
            List<String> stringRow = new ArrayList<>();
            for (Object value : row) {
                stringRow.add(String.valueOf(value));
            }
            out.add(stringRow);
        }
        return out;
    }

    public record AskViewModel(String status, String rejectionText,
            List<ClaimLine> facts, List<ClaimLine> interpretations, List<String> insufficient, String timingText,
            String queryJson, List<String> validationIssues,
            List<String> resultColumns, List<List<String>> resultRows,
            String tokensText, boolean evidenceTruncated,
            String llmRequestsText, String revisionNote) {

        /** A view model with no revision to report. */
        public AskViewModel(String status, String rejectionText, List<ClaimLine> facts,
                List<ClaimLine> interpretations, List<String> insufficient, String timingText, String queryJson,
                List<String> validationIssues, List<String> resultColumns, List<List<String>> resultRows,
                String tokensText, boolean evidenceTruncated, String llmRequestsText) {
            this(status, rejectionText, facts, interpretations, insufficient, timingText, queryJson,
                    validationIssues, resultColumns, resultRows, tokensText, evidenceTruncated, llmRequestsText, "");
        }
    }

    public record ClaimLine(String text, String label, List<String> evidenceIds) {
    }
}
