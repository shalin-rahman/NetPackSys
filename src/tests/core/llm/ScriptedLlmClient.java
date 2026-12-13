package core.llm;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;

/** Deterministic test fake: returns queued responses in order; records every request. */
public final class ScriptedLlmClient implements LlmClient {
    private final Deque<LlmResponse> queue = new ArrayDeque<>();
    private final List<LlmRequest> requests = new ArrayList<>();

    public ScriptedLlmClient enqueue(LlmResponse response) {
        queue.addLast(response);
        return this;
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        requests.add(req);
        if (queue.isEmpty()) {
            throw new LlmException("ScriptedLlmClient: no more scripted responses queued", -1);
        }
        return queue.removeFirst();
    }

    public List<LlmRequest> requests() {
        return requests;
    }
}
