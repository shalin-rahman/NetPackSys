package core.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Calls Groq's OpenAI-compatible chat-completions API: request is
 * {"model","messages":[{"role","content"}...],"temperature","max_tokens"}; response is
 * {"choices":[{"message":{"content"}}],"usage":{"prompt_tokens","completion_tokens"}}.
 * For reasoning models ({@code openai/gpt-oss-*}), also sends {@code "reasoning_effort":"low"} so
 * hidden reasoning tokens don't consume the whole {@code max_tokens} budget.
 * On HTTP 429 (rate limited), retries up to {@link #MAX_ATTEMPTS} times, sleeping for the response's
 * {@code Retry-After} header (seconds; {@link #DEFAULT_RETRY_AFTER_SECONDS} if absent/unparsable)
 * between attempts, since Groq's free tier caps requests per minute per model.
 */
public final class GroqLlmClient implements LlmClient {

    private static final String DEFAULT_URL = "https://api.groq.com/openai/v1/chat/completions";
    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final Duration TIMEOUT = Duration.ofSeconds(60);
    private static final int MAX_ATTEMPTS = 5;
    private static final int DEFAULT_RETRY_AFTER_SECONDS = 2;

    private final String url;
    private final String model;
    private final String apiKey;
    private final HttpClient httpClient;

    public GroqLlmClient() {
        this(envOrDefault("NPS_LLM_URL", DEFAULT_URL), System.getenv("NPS_LLM_MODEL"),
                System.getenv("NPS_LLM_API_KEY"));
    }

    public GroqLlmClient(String url, String model, String apiKey) {
        if (isBlank(url)) {
            throw new IllegalStateException("NPS_LLM_URL is not set");
        }
        if (isBlank(model)) {
            throw new IllegalStateException("NPS_LLM_MODEL is not set");
        }
        if (isBlank(apiKey)) {
            throw new IllegalStateException("NPS_LLM_API_KEY is not set");
        }
        this.url = url;
        this.model = model;
        this.apiKey = apiKey;
        this.httpClient = HttpClient.newBuilder().connectTimeout(TIMEOUT).build();
    }

    private static String envOrDefault(String name, String fallback) {
        String value = System.getenv(name);
        return isBlank(value) ? fallback : value;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    private static long retryAfterSeconds(HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .map(value -> {
                    try {
                        return Long.parseLong(value.trim());
                    } catch (NumberFormatException e) {
                        return (long) DEFAULT_RETRY_AFTER_SECONDS;
                    }
                })
                .orElse((long) DEFAULT_RETRY_AFTER_SECONDS);
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        try {
            Map<String, Object> systemMessage = new LinkedHashMap<>();
            systemMessage.put("role", "system");
            systemMessage.put("content", req.system());
            Map<String, Object> userMessage = new LinkedHashMap<>();
            userMessage.put("role", "user");
            userMessage.put("content", req.user());

            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", List.of(systemMessage, userMessage));
            body.put("temperature", req.temperature());
            body.put("max_tokens", req.maxTokens());
            if (model.startsWith("openai/gpt-oss")) {
                body.put("reasoning_effort", "low");
            }
            String json = MAPPER.writeValueAsString(body);

            HttpRequest httpRequest = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(TIMEOUT)
                    .header("Content-Type", "application/json")
                    .header("Authorization", "Bearer " + apiKey)
                    .POST(HttpRequest.BodyPublishers.ofString(json))
                    .build();

            long start = System.nanoTime();
            HttpResponse<String> response = null;
            for (int attempt = 1; attempt <= MAX_ATTEMPTS; attempt++) {
                response = httpClient.send(httpRequest, HttpResponse.BodyHandlers.ofString());
                if (response.statusCode() != 429 || attempt == MAX_ATTEMPTS) {
                    break;
                }
                Thread.sleep(retryAfterSeconds(response) * 1000L);
            }
            long latencyMs = (System.nanoTime() - start) / 1_000_000;

            if (response.statusCode() / 100 != 2) {
                throw new LlmException("Groq endpoint returned HTTP " + response.statusCode(), response.statusCode());
            }

            JsonNode node = MAPPER.readTree(response.body());
            String text = node.path("choices").path(0).path("message").path("content").asText("");
            int inputTokens = node.path("usage").path("prompt_tokens").asInt(0);
            int outputTokens = node.path("usage").path("completion_tokens").asInt(0);

            return new LlmResponse(text, inputTokens, outputTokens, latencyMs, model);
        } catch (IOException e) {
            throw new LlmException("Groq request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException("Groq request interrupted", e);
        }
    }
}
