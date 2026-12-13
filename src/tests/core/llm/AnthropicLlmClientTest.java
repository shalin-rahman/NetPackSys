package core.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class AnthropicLlmClientTest {

    private static final String OK = "{\"content\":["
            + "{\"type\":\"thinking\",\"thinking\":\"\"},"
            + "{\"type\":\"text\",\"text\":\"part one \"},"
            + "{\"type\":\"text\",\"text\":\"part two\"}],"
            + "\"stop_reason\":\"end_turn\",\"usage\":{\"input_tokens\":7,\"output_tokens\":9}}";

    private static LlmConfig config(String url, String effort) {
        return new LlmConfig(LlmConfig.Provider.ANTHROPIC, url, "claude-opus-5-5", "ant-key", 5, 5, effort);
    }

    @Test
    public void sendsMessagesShapeAndJoinsTextBlocks() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            LlmResponse r = new AnthropicLlmClient(config(s.url("/v1/messages"), null))
                    .complete(new LlmRequest("be concise", "what is tcp", 0.0, 500));

            assertEquals("part one part two", r.text());
            assertEquals(7, r.inputTokens());
            assertEquals(9, r.outputTokens());
            assertEquals("claude-opus-5-5", r.model());

            StubHttpServer.Captured req = s.last();
            assertEquals("ant-key", req.headers().getFirst("x-api-key"));
            assertEquals("2023-06-01", req.headers().getFirst("anthropic-version"));
            assertNull(req.headers().getFirst("Authorization"));
            String body = req.body();
            assertTrue(body.contains("\"system\":\"be concise\""), body);
            assertTrue(body.contains("\"role\":\"user\"") && body.contains("what is tcp"), body);
            assertTrue(body.contains("\"max_tokens\":500"), body);
            assertFalse(body.contains("temperature"), body);
            assertFalse(body.contains("output_config"), body);
        }
    }

    @Test
    public void effortGoesInOutputConfig() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            new AnthropicLlmClient(config(s.url("/"), "low")).complete(new LlmRequest("s", "u", 0.0, 10));
            assertTrue(s.last().body().contains("\"output_config\":{\"effort\":\"low\"}"), s.last().body());
        }
    }

    @Test
    public void overloaded529IsRetried() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> i == 0
                ? new StubHttpServer.Reply(529, "{}", "0") : StubHttpServer.Reply.ok(OK))) {
            LlmResponse r = new AnthropicLlmClient(config(s.url("/"), null))
                    .complete(new LlmRequest("s", "u", 0.0, 10));
            assertEquals("part one part two", r.text());
            assertEquals(2, s.requests.size());
        }
    }

    @Test
    public void badRequestThrowsWithStatus() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> new StubHttpServer.Reply(400, "{}", null))) {
            LlmException ex = assertThrows(LlmException.class, () -> new AnthropicLlmClient(config(s.url("/"), null))
                    .complete(new LlmRequest("s", "u", 0.0, 10)));
            assertEquals(400, ex.statusCode());
        }
    }
}
