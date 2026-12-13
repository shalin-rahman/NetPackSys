package core.llm;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

public class GroqLlmClientTest {

    private HttpServer server;

    @AfterEach
    public void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    public void successfulResponsePopulatesFields() throws Exception {
        startServer(exchange -> respond(exchange, 200,
                "{\"choices\":[{\"message\":{\"content\":\"hello\"}}],"
                        + "\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":34}}"));

        GroqLlmClient client = new GroqLlmClient(url(), "test-model", "secret-key");
        LlmResponse resp = client.complete(new LlmRequest("sys", "user question", 0.2, 256));

        assertEquals("hello", resp.text());
        assertEquals(12, resp.inputTokens());
        assertEquals(34, resp.outputTokens());
        assertTrue(resp.latencyMs() > 0);
        assertEquals("test-model", resp.model());
    }

    @Test
    public void serverErrorThrowsLlmExceptionWithStatus() throws Exception {
        startServer(exchange -> respond(exchange, 500, "oops"));

        GroqLlmClient client = new GroqLlmClient(url(), "test-model", "secret-key");
        LlmException ex = assertThrows(LlmException.class,
                () -> client.complete(new LlmRequest("sys", "user", 0.0, 10)));

        assertEquals(500, ex.statusCode());
    }

    @Test
    public void missingApiKeyThrowsIllegalStateExceptionWithoutLeakingKey() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> new GroqLlmClient("http://localhost:1/x", "model", null));

        assertFalse(ex.getMessage().contains("secret-key"));
    }

    @Test
    public void requestBodyHasOpenAiChatCompletionsShape() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        startServer(exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBody.set(body);
            respond(exchange, 200,
                    "{\"choices\":[{\"message\":{\"content\":\"ok\"}}],"
                            + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}");
        });

        GroqLlmClient client = new GroqLlmClient(url(), "test-model", "secret-key");
        client.complete(new LlmRequest("be concise", "what is tcp", 0.3, 128));

        String body = capturedBody.get();
        assertNotNull(body);
        assertTrue(body.contains("\"role\":\"system\""), body);
        assertTrue(body.contains("be concise"), body);
        assertTrue(body.contains("\"role\":\"user\""), body);
        assertTrue(body.contains("what is tcp"), body);
        assertTrue(body.contains("0.3"), body);
        assertTrue(body.contains("128"), body);
        assertTrue(body.contains("test-model"), body);
    }

    @Test
    public void reasoningEffortSentForGptOssModel() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        startServer(exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBody.set(body);
            respond(exchange, 200,
                    "{\"choices\":[{\"message\":{\"content\":\"ok\"}}],"
                            + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}");
        });

        GroqLlmClient client = new GroqLlmClient(url(), "openai/gpt-oss-120b", "secret-key");
        client.complete(new LlmRequest("sys", "user", 0.0, 500));

        assertTrue(capturedBody.get().contains("\"reasoning_effort\":\"low\""), capturedBody.get());
    }

    @Test
    public void reasoningEffortOmittedForNonReasoningModel() throws Exception {
        AtomicReference<String> capturedBody = new AtomicReference<>();
        startServer(exchange -> {
            String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
            capturedBody.set(body);
            respond(exchange, 200,
                    "{\"choices\":[{\"message\":{\"content\":\"ok\"}}],"
                            + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}");
        });

        GroqLlmClient client = new GroqLlmClient(url(), "test-model", "secret-key");
        client.complete(new LlmRequest("sys", "user", 0.0, 500));

        assertFalse(capturedBody.get().contains("reasoning_effort"), capturedBody.get());
    }

    @Test
    public void retriesOn429ThenSucceeds() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            if (calls.getAndIncrement() == 0) {
                respond429(exchange, "0");
            } else {
                respond(exchange, 200,
                        "{\"choices\":[{\"message\":{\"content\":\"ok\"}}],"
                                + "\"usage\":{\"prompt_tokens\":1,\"completion_tokens\":1}}");
            }
        });

        GroqLlmClient client = new GroqLlmClient(url(), "test-model", "secret-key");
        LlmResponse resp = client.complete(new LlmRequest("sys", "user", 0.0, 10));

        assertEquals("ok", resp.text());
        assertEquals(2, calls.get());
    }

    @Test
    public void givesUpAfter5Attempts429() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        startServer(exchange -> {
            calls.incrementAndGet();
            respond429(exchange, "0");
        });

        GroqLlmClient client = new GroqLlmClient(url(), "test-model", "secret-key");
        LlmException ex = assertThrows(LlmException.class,
                () -> client.complete(new LlmRequest("sys", "user", 0.0, 10)));

        assertEquals(429, ex.statusCode());
        assertEquals(5, calls.get());
    }

    private static void respond429(HttpExchange exchange, String retryAfterSeconds) throws IOException {
        byte[] bytes = "{\"error\":{\"message\":\"rate limit\"}}".getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.getResponseHeaders().add("Retry-After", retryAfterSeconds);
        exchange.sendResponseHeaders(429, bytes.length);
        try (var os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().add("Content-Type", "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (var os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private void startServer(HttpHandler handler) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", handler);
        server.start();
    }

    private String url() {
        return "http://localhost:" + server.getAddress().getPort() + "/";
    }
}
