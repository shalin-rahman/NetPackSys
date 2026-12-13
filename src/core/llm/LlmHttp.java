package core.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Map;
import java.util.Set;

/** Shared HTTP plumbing for the provider clients: JSON POST, retry on rate-limit/overload, error mapping. */
final class LlmHttp {

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** 429 rate limited, 503 unavailable, 529 Anthropic overloaded. */
    private static final Set<Integer> RETRYABLE = Set.of(429, 503, 529);
    private static final long DEFAULT_RETRY_AFTER_SECONDS = 2;

    record Result(JsonNode json, long latencyMs) {
    }

    private final HttpClient httpClient;
    private final Duration timeout;
    private final int maxAttempts;
    private final String providerName;

    LlmHttp(LlmConfig config) {
        this.timeout = Duration.ofSeconds(config.timeoutSeconds());
        this.maxAttempts = config.maxAttempts();
        this.providerName = config.provider().name();
        this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    Result postJson(String url, Map<String, String> headers, Object body) throws LlmException {
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder()
                    .uri(URI.create(url))
                    .timeout(timeout)
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(MAPPER.writeValueAsString(body)));
            headers.forEach(builder::header);
            HttpRequest request = builder.build();

            long start = System.nanoTime();
            HttpResponse<String> response = null;
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (!RETRYABLE.contains(response.statusCode()) || attempt == maxAttempts) {
                    break;
                }
                Thread.sleep(retryAfterSeconds(response) * 1000L);
            }
            long latencyMs = Math.max(1, (System.nanoTime() - start) / 1_000_000);

            if (response.statusCode() / 100 != 2) {
                throw new LlmException(providerName + " endpoint returned HTTP " + response.statusCode(),
                        response.statusCode());
            }
            return new Result(MAPPER.readTree(response.body()), latencyMs);
        } catch (IOException e) {
            throw new LlmException(providerName + " request failed: " + e.getMessage(), e);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new LlmException(providerName + " request interrupted", e);
        }
    }

    private static long retryAfterSeconds(HttpResponse<String> response) {
        return response.headers().firstValue("Retry-After")
                .map(value -> {
                    try {
                        return Math.max(0, Long.parseLong(value.trim()));
                    } catch (NumberFormatException e) {
                        return DEFAULT_RETRY_AFTER_SECONDS;
                    }
                })
                .orElse(DEFAULT_RETRY_AFTER_SECONDS);
    }
}
