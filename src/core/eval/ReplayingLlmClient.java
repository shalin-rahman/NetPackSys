package core.eval;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import core.llm.LlmClient;
import core.llm.LlmException;
import core.llm.LlmRequest;
import core.llm.LlmResponse;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Makes a long evaluation run resumable. Each reply is appended to a progress file; a later run of the same command
 * gets the saved replies back, in the same order for identical requests, and asks the provider only for the rest.
 * When the provider cannot be reached it throws {@link ProviderUnavailableException}, which the answer pipeline does
 * not catch, so a failed request is never scored as a wrong answer.
 */
public final class ReplayingLlmClient implements LlmClient {

    /** The provider is unavailable (quota, outage, rejected key): the run must stop. */
    public static final class ProviderUnavailableException extends RuntimeException {
        private final int status;

        ProviderUnavailableException(int status, Throwable cause) {
            super(cause);
            this.status = status;
        }

        public int status() {
            return status;
        }
    }

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final LlmClient delegate;
    private final long minIntervalMs;
    private final Path progressFile;
    private final Map<String, LlmResponse> saved = new LinkedHashMap<>();
    private final Map<String, Integer> asked = new HashMap<>();
    private final List<Long> corrections = new ArrayList<>();
    private long lastCallNanos;
    private boolean called;

    public ReplayingLlmClient(LlmClient delegate, long minIntervalMs, Path progressFile) throws IOException {
        this.delegate = delegate;
        this.minIntervalMs = minIntervalMs;
        this.progressFile = progressFile;
        load();
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        long start = System.nanoTime();
        String hash = hash(req);
        String key = hash + "#" + asked.merge(hash, 1, Integer::sum);
        LlmResponse response = saved.get(key);
        if (response == null) {
            response = request(req);
            save(key, response);
        }
        corrections.add(response.latencyMs() - (System.nanoTime() - start) / 1_000_000);
        return response;
    }

    public int savedReplies() {
        return saved.size();
    }

    /**
     * One entry per successful call since the last drain: what to add to a measured time so that it holds the
     * provider's latency instead of the pacing wait (or, for a replayed reply, instead of no time at all).
     */
    public List<Long> drainCorrections() {
        List<Long> drained = List.copyOf(corrections);
        corrections.clear();
        return drained;
    }

    private LlmResponse request(LlmRequest req) throws LlmException {
        long waitMs = called ? minIntervalMs - (System.nanoTime() - lastCallNanos) / 1_000_000 : 0;
        if (waitMs > 0) {
            try {
                Thread.sleep(waitMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new ProviderUnavailableException(-1, e);
            }
        }
        called = true;
        lastCallNanos = System.nanoTime();
        try {
            return delegate.complete(req);
        } catch (LlmException e) {
            if (ResumableQueryRun.ProviderGuard.isUnavailable(e)) {
                throw new ProviderUnavailableException(e.statusCode(), e);
            }
            throw e;
        }
    }

    private void save(String key, LlmResponse r) {
        saved.put(key, r);
        try {
            Files.writeString(progressFile, line(key, r), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static String line(String key, LlmResponse r) throws JsonProcessingException {
        ObjectNode node = MAPPER.createObjectNode()
                .put("key", key)
                .put("text", r.text())
                .put("input_tokens", r.inputTokens())
                .put("output_tokens", r.outputTokens())
                .put("latency_ms", r.latencyMs())
                .put("model", r.model());
        return MAPPER.writeValueAsString(node) + "\n";
    }

    /** A line cut short by a crash is dropped, so its request is made again. */
    private void load() throws IOException {
        if (!Files.exists(progressFile)) {
            return;
        }
        String text = Files.readString(progressFile, StandardCharsets.UTF_8);
        StringBuilder complete = new StringBuilder();
        for (String line : text.substring(0, text.lastIndexOf('\n') + 1).split("\n")) {
            if (line.isBlank()) {
                continue;
            }
            JsonNode n = MAPPER.readTree(line);
            saved.put(n.path("key").asText(), new LlmResponse(n.path("text").asText(null),
                    n.path("input_tokens").asInt(), n.path("output_tokens").asInt(),
                    n.path("latency_ms").asLong(), n.path("model").asText(null)));
            complete.append(line).append('\n');
        }
        Files.writeString(progressFile, complete.toString(), StandardCharsets.UTF_8);
    }

    private static String hash(LlmRequest req) {
        String all = String.join("\0", req.system(), req.user(), String.valueOf(req.temperature()),
                String.valueOf(req.maxTokens()), String.valueOf(req.jsonOutput()));
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(all.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
