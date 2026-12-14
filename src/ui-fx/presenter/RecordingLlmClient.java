package presenter;

import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;

import java.util.Optional;

/**
 * Wraps the real {@link LlmClient} so the UI can see an {@link LlmException} that {@code NlQueryService} and
 * {@code GroundedAnswerService} would otherwise swallow (core prints nothing and carries on with empty output).
 */
public final class RecordingLlmClient implements LlmClient {

    private final LlmClient delegate;
    private volatile LlmException lastError;

    public RecordingLlmClient(LlmClient delegate) {
        this.delegate = delegate;
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        try {
            LlmResponse response = delegate.complete(req);
            lastError = null;
            return response;
        } catch (LlmException e) {
            lastError = e;
            throw e;
        }
    }

    public Optional<LlmException> lastError() {
        return Optional.ofNullable(lastError);
    }

    public void reset() {
        lastError = null;
    }
}
