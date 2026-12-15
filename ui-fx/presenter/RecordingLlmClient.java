package presenter;

import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Wraps the real {@link LlmClient} so the UI can see an {@link LlmException} that {@code NlQueryService} and
 * {@code GroundedAnswerService} would otherwise swallow (core prints nothing and carries on with empty output),
 * and so it can show what was actually sent to the model (prompt, params) for the "How this answer was
 * produced" transparency pane.
 */
public final class RecordingLlmClient implements LlmClient {

    /** One call to {@link #complete}; {@code response} is null when it failed. */
    public record Exchange(LlmRequest request, LlmResponse response) {
    }

    private final LlmClient delegate;
    private volatile LlmException lastError;
    private final List<Exchange> exchanges = new CopyOnWriteArrayList<>();

    public RecordingLlmClient(LlmClient delegate) {
        this.delegate = delegate;
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        try {
            LlmResponse response = delegate.complete(req);
            lastError = null;
            exchanges.add(new Exchange(req, response));
            return response;
        } catch (LlmException e) {
            lastError = e;
            exchanges.add(new Exchange(req, null));
            throw e;
        }
    }

    public Optional<LlmException> lastError() {
        return Optional.ofNullable(lastError);
    }

    /** Every call made since the last {@link #reset()}, in order. */
    public List<Exchange> exchanges() {
        return Collections.unmodifiableList(exchanges);
    }

    public void reset() {
        lastError = null;
        exchanges.clear();
    }
}
