package core.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class OpenAiCompatibleLlmClientTest {

    private static final String OK = "{\"choices\":[{\"message\":{\"content\":\"hello\"}}],"
            + "\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":34}}";

    private static LlmConfig config(String url, String key, int attempts, String effort) {
        return new LlmConfig(LlmConfig.Provider.OPENAI_COMPATIBLE, url, "test-model", key, 5, attempts, effort);
    }

    @Test
    public void sendsChatCompletionsShapeWithBearerAndParsesResponse() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            LlmResponse r = new OpenAiCompatibleLlmClient(config(s.url("/v1/chat"), "secret", 5, null))
                    .complete(new LlmRequest("be concise", "what is tcp", 0.3, 128));

            assertEquals("hello", r.text());
            assertEquals(12, r.inputTokens());
            assertEquals(34, r.outputTokens());
            assertEquals("test-model", r.model());
            String body = s.last().body();
            assertTrue(body.contains("\"role\":\"system\"") && body.contains("be concise"), body);
            assertTrue(body.contains("\"role\":\"user\"") && body.contains("what is tcp"), body);
            assertTrue(body.contains("\"temperature\":0.3") && body.contains("\"max_tokens\":128"), body);
            assertFalse(body.contains("reasoning_effort"), body);
            assertEquals("Bearer secret", s.last().headers().getFirst("Authorization"));
        }
    }

    @Test
    public void reasoningEffortSentWhenConfigured() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            new OpenAiCompatibleLlmClient(config(s.url("/"), "k", 5, "medium"))
                    .complete(new LlmRequest("s", "u", 0.0, 10));
            assertTrue(s.last().body().contains("\"reasoning_effort\":\"medium\""), s.last().body());
        }
    }

    @Test
    public void noAuthorizationHeaderWithoutKey() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            new OpenAiCompatibleLlmClient(config(s.url("/"), null, 5, null))
                    .complete(new LlmRequest("s", "u", 0.0, 10));
            assertNull(s.last().headers().getFirst("Authorization"));
        }
    }

    @Test
    public void retries429ThenSucceeds() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> i == 0
                ? new StubHttpServer.Reply(429, "{}", "0") : StubHttpServer.Reply.ok(OK))) {
            LlmResponse r = new OpenAiCompatibleLlmClient(config(s.url("/"), "k", 5, null))
                    .complete(new LlmRequest("s", "u", 0.0, 10));
            assertEquals("hello", r.text());
            assertEquals(2, s.requests.size());
        }
    }

    @Test
    public void givesUpAfterMaxAttempts() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> new StubHttpServer.Reply(429, "{}", "0"))) {
            LlmException ex = assertThrows(LlmException.class,
                    () -> new OpenAiCompatibleLlmClient(config(s.url("/"), "k", 3, null))
                            .complete(new LlmRequest("s", "u", 0.0, 10)));
            assertEquals(429, ex.statusCode());
            assertEquals(3, s.requests.size());
        }
    }

    @Test
    public void serverErrorNotRetried() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> new StubHttpServer.Reply(500, "oops", null))) {
            LlmException ex = assertThrows(LlmException.class,
                    () -> new OpenAiCompatibleLlmClient(config(s.url("/"), "k", 5, null))
                            .complete(new LlmRequest("s", "u", 0.0, 10)));
            assertEquals(500, ex.statusCode());
            assertEquals(1, s.requests.size());
        }
    }

    @Test
    public void jsonOutputTrueSendsJsonObjectResponseFormat() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            new OpenAiCompatibleLlmClient(config(s.url("/"), "k", 5, null))
                    .complete(new LlmRequest("s", "u", 0.0, 10, true));
            assertTrue(s.last().body().contains("\"response_format\":{\"type\":\"json_object\"}"), s.last().body());
        }
    }

    @Test
    public void jsonOutputFalseLeavesResponseFormatOut() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            new OpenAiCompatibleLlmClient(config(s.url("/"), "k", 5, null))
                    .complete(new LlmRequest("s", "u", 0.0, 10, false));
            assertFalse(s.last().body().contains("response_format"), s.last().body());
        }
    }
}
