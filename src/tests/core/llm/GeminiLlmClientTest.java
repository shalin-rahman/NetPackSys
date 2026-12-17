package core.llm;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

public class GeminiLlmClientTest {

    private static final String OK = "{\"candidates\":[{\"content\":{\"role\":\"model\",\"parts\":["
            + "{\"text\":\"alpha \"},{\"text\":\"beta\"}]}}],"
            + "\"usageMetadata\":{\"promptTokenCount\":4,\"candidatesTokenCount\":6}}";

    private static LlmConfig config(String url) {
        return new LlmConfig(LlmConfig.Provider.GEMINI, url, "gemini-test", "g-key", 5, 5, null);
    }

    @Test
    public void substitutesModelAndSendsGenerateContentShape() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            LlmResponse r = new GeminiLlmClient(config(s.url("/v1beta/models/{model}:generateContent")))
                    .complete(new LlmRequest("be concise", "what is tcp", 0.2, 300));

            assertEquals("alpha beta", r.text());
            assertEquals(4, r.inputTokens());
            assertEquals(6, r.outputTokens());
            assertEquals("gemini-test", r.model());

            StubHttpServer.Captured req = s.last();
            assertEquals("/v1beta/models/gemini-test:generateContent", req.path());
            assertEquals("g-key", req.headers().getFirst("x-goog-api-key"));
            String body = req.body();
            assertTrue(body.contains("\"systemInstruction\":{\"parts\":[{\"text\":\"be concise\"}]}"), body);
            assertTrue(body.contains("\"contents\":[{\"role\":\"user\",\"parts\":[{\"text\":\"what is tcp\"}]}]"), body);
            assertTrue(body.contains("\"temperature\":0.2") && body.contains("\"maxOutputTokens\":300"), body);
        }
    }

    @Test
    public void clientErrorThrowsWithStatus() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> new StubHttpServer.Reply(400, "{}", null))) {
            LlmException ex = assertThrows(LlmException.class, () -> new GeminiLlmClient(config(s.url("/")))
                    .complete(new LlmRequest("s", "u", 0.0, 10)));
            assertEquals(400, ex.statusCode());
            assertEquals(1, s.requests.size());
        }
    }

    @Test
    public void jsonOutputSetsResponseMimeTypeOnlyWhenTrue() throws Exception {
        try (StubHttpServer s = new StubHttpServer(i -> StubHttpServer.Reply.ok(OK))) {
            GeminiLlmClient client = new GeminiLlmClient(config(s.url("/v1beta/models/{model}:generateContent")));
            client.complete(new LlmRequest("s", "u", 0.0, 10, true));
            assertTrue(s.last().body().contains("\"responseMimeType\":\"application/json\""), s.last().body());
            client.complete(new LlmRequest("s", "u", 0.0, 10, false));
            assertFalse(s.last().body().contains("responseMimeType"), s.last().body());
        }
    }
}
