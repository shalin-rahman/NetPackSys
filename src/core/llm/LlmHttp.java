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
import java.util.function.LongConsumer;
import java.util.function.LongSupplier;

/** Shared HTTP plumbing for the provider clients: JSON POST, retry on rate-limit/overload, error mapping. */
final class LlmHttp {

    static final ObjectMapper MAPPER = new ObjectMapper();

    /** 429 rate limited, 503 unavailable, 529 Anthropic overloaded. */
    private static final Set<Integer> RETRYABLE = Set.of(429, 503, 529);
    static final long DEFAULT_RETRY_AFTER_SECONDS = 2;
    /** Upper bound on one Retry-After wait, so a provider's long Retry-After can't stall a call for minutes. */
    static final long MAX_RETRY_SLEEP_SECONDS = 15;

    record Result(JsonNode json, long latencyMs) {
    }

    private final HttpClient httpClient;
    private final Duration timeout;
    private final int maxAttempts;
    private final String providerName;
    private final LongConsumer sleeperMillis;
    private final LongSupplier nanoClock;

    LlmHttp(LlmConfig config) {
        this(config, LlmHttp::sleep, System::nanoTime);
    }

    /** Test seam: {@code sleeperMillis} replaces {@link Thread#sleep}, {@code nanoClock} replaces {@link System#nanoTime}. */
    LlmHttp(LlmConfig config, LongConsumer sleeperMillis, LongSupplier nanoClock) {
        this.timeout = Duration.ofSeconds(config.timeoutSeconds());
        this.maxAttempts = config.maxAttempts();
        this.providerName = config.provider().name();
        this.httpClient = HttpClient.newBuilder().connectTimeout(timeout).build();
        this.sleeperMillis = sleeperMillis;
        this.nanoClock = nanoClock;
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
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

            long start = nanoClock.getAsLong();
            long budgetMillis = timeout.toMillis();
            HttpResponse<String> response = null;
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());
                if (!RETRYABLE.contains(response.statusCode()) || attempt == maxAttempts) {
                    break;
                }
                long sleepMillis = Math.min(retryAfterSeconds(response), MAX_RETRY_SLEEP_SECONDS) * 1000L;
                long elapsedMillis = (nanoClock.getAsLong() - start) / 1_000_000;
                if (elapsedMillis + sleepMillis > budgetMillis) {
                    break;
                }
                sleeperMillis.accept(sleepMillis);
                if (Thread.currentThread().isInterrupted()) {
                    throw new InterruptedException();
                }
            }
            long latencyMs = Math.max(1, (nanoClock.getAsLong() - start) / 1_000_000);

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
