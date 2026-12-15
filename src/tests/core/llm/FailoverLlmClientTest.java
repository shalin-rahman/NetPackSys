package core.llm;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class FailoverLlmClientTest {

    private static final LlmRequest REQ = new LlmRequest("sys", "user", 0.0, 64);

    /** Counts calls; answers with its model, or throws the given status when {@code status > 0}. */
    private static final class Fake implements LlmClient {
        final String model;
        final int status;
        int calls;

        Fake(String model, int status) {
            this.model = model;
            this.status = status;
        }

        @Override
        public LlmResponse complete(LlmRequest req) throws LlmException {
            calls++;
            if (status > 0) {
                throw new LlmException("HTTP " + status, status);
            }
            return new LlmResponse("ok", 1, 1, 1, model);
        }
    }

    private final List<String> notices = new ArrayList<>();

    private FailoverLlmClient failover(Fake... fakes) {
        List<FailoverLlmClient.Entry> entries = new ArrayList<>();
        for (int i = 0; i < fakes.length; i++) {
            entries.add(new FailoverLlmClient.Entry("GROQ/" + fakes[i].model + " [KEY_" + (i + 1) + "]", fakes[i]));
        }
        return new FailoverLlmClient(entries, notices::add);
    }

    @Test
    void firstEntrySucceedsOthersNeverCalled() throws LlmException {
        Fake a = new Fake("m1", 0);
        Fake b = new Fake("m2", 0);

        assertEquals("m1", failover(a, b).complete(REQ).model());
        assertEquals(0, b.calls);
        assertTrue(notices.isEmpty());
    }

    @Test
    void rateLimitSwitchesToNextKeyAndStaysThere() throws LlmException {
        Fake a = new Fake("m", 429);
        Fake b = new Fake("m", 0);
        FailoverLlmClient client = failover(a, b);

        assertEquals("ok", client.complete(REQ).text());
        assertEquals("ok", client.complete(REQ).text());
        assertEquals(1, a.calls, "sticky: the exhausted key is not hit again");
        assertEquals(2, b.calls);
        assertEquals(1, notices.size());
        assertTrue(notices.get(0).contains("KEY_1") && notices.get(0).contains("KEY_2"), notices.get(0));
    }

    @Test
    void badRequestIsRethrownWithoutSwitching() {
        Fake a = new Fake("m", 400);
        Fake b = new Fake("m", 0);

        LlmException ex = assertThrows(LlmException.class, () -> failover(a, b).complete(REQ));
        assertEquals(400, ex.statusCode());
        assertEquals(0, b.calls);
    }

    @Test
    void allEntriesRateLimitedThrowsLast() {
        Fake a = new Fake("m", 429);
        Fake b = new Fake("m", 429);

        LlmException ex = assertThrows(LlmException.class, () -> failover(a, b).complete(REQ));
        assertEquals(429, ex.statusCode());
        assertEquals(1, a.calls);
        assertEquals(1, b.calls);
    }

    @Test
    void unauthorizedSwitchesToNextKey() throws LlmException {
        Fake a = new Fake("m", 401);
        Fake b = new Fake("m", 0);

        assertEquals("ok", failover(a, b).complete(REQ).text());
        assertEquals(1, b.calls);
    }

    @Test
    void exhaustedPrimaryKeysFallBackToNextProfile() throws LlmException {
        Fake key1 = new Fake("openai/gpt-oss-120b", 429);
        Fake key2 = new Fake("openai/gpt-oss-120b", 503);
        Fake fallback = new Fake("llama-3.3-70b-versatile", 0);

        assertEquals("llama-3.3-70b-versatile", failover(key1, key2, fallback).complete(REQ).model());
        assertEquals(2, notices.size());
    }
}
