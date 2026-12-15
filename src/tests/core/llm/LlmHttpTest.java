package core.llm;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** T04g: Retry-After sleeps are capped and retrying stops once the total time budget would be exceeded. */
public class LlmHttpTest {

    private static final String OK = "{\"ok\":true}";

    /** Fake clock + sleeper: a sleep only advances the fake clock and records its length in seconds. */
    private static final class FakeTime {
        long nanos;
        final List<Long> sleepsSeconds = new ArrayList<>();

        LlmHttp http(int timeoutSeconds, int attempts) {
            LlmConfig config = new LlmConfig(LlmConfig.Provider.OPENAI_COMPATIBLE, "http://unused", "m", null,
                    timeoutSeconds, attempts, null);
            return new LlmHttp(config, millis -> {
                sleepsSeconds.add(millis / 1000);
                nanos += millis * 1_000_000L;
            }, () -> nanos);
        }
    }

    @Test
    public void retryAfterAboveCapIsCappedTo15Seconds() throws Exception {
        FakeTime time = new FakeTime();
        try (StubHttpServer s = new StubHttpServer(i -> i < 2
                ? new StubHttpServer.Reply(429, "{}", "120") : StubHttpServer.Reply.ok(OK))) {
            LlmHttp.Result r = time.http(60, 5).postJson(s.url("/"), Map.of(), Map.of());
            assertTrue(r.json().get("ok").asBoolean());
            assertEquals(List.of(15L, 15L), time.sleepsSeconds);
            assertEquals(3, s.requests.size());
        }
    }

    @Test
    public void retryAfterUnderCapIsUnchanged() throws Exception {
        FakeTime time = new FakeTime();
        try (StubHttpServer s = new StubHttpServer(i -> i < 1
                ? new StubHttpServer.Reply(429, "{}", "2") : StubHttpServer.Reply.ok(OK))) {
            time.http(60, 5).postJson(s.url("/"), Map.of(), Map.of());
            assertEquals(List.of(2L), time.sleepsSeconds);
        }
    }

    @Test
    public void stopsRetryingWhenNextSleepWouldExceedTimeoutBudget() throws Exception {
        FakeTime time = new FakeTime();
        try (StubHttpServer s = new StubHttpServer(i -> new StubHttpServer.Reply(429, "{}", "15"))) {
            LlmException ex = assertThrows(LlmException.class,
                    () -> time.http(20, 5).postJson(s.url("/"), Map.of(), Map.of()));
            assertEquals(429, ex.statusCode());
            assertTrue(s.requests.size() <= 2, "attempts: " + s.requests.size());
            assertEquals(List.of(15L), time.sleepsSeconds);
        }
    }

    @Test
    public void nonNumericRetryAfterUsesDefaultCapped() throws Exception {
        FakeTime time = new FakeTime();
        try (StubHttpServer s = new StubHttpServer(i -> i < 1
                ? new StubHttpServer.Reply(429, "{}", "soon") : StubHttpServer.Reply.ok(OK))) {
            time.http(60, 5).postJson(s.url("/"), Map.of(), Map.of());
            assertEquals(List.of(Math.min(LlmHttp.DEFAULT_RETRY_AFTER_SECONDS, LlmHttp.MAX_RETRY_SLEEP_SECONDS)),
                    time.sleepsSeconds);
        }
    }
}
