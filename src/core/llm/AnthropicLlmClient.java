package core.llm;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Anthropic Messages API (raw HTTP; the project's dependency set is fixed, so no SDK):
 * headers {@code x-api-key} + {@code anthropic-version: 2023-06-01}; request
 * {"model","max_tokens","system","messages":[user][,"output_config":{"effort"}]}; response
 * {"content":[{"type":"text","text"}...],"usage":{"input_tokens","output_tokens"}}.
 * {@code temperature} is not sent: current Claude models reject sampling parameters with HTTP 400.
 * Only {@code text} blocks are returned; thinking blocks are skipped. {@code jsonOutput} is ignored: the Messages
 * API has no JSON mode, so JSON output stays prompt-only here.
 */
public final class AnthropicLlmClient implements LlmClient {

    private static final String API_VERSION = "2023-06-01";

    private final LlmConfig config;
    private final LlmHttp http;

    public AnthropicLlmClient(LlmConfig config) {
        this.config = config;
        this.http = new LlmHttp(config);
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("max_tokens", req.maxTokens());
        body.put("system", req.system());
        body.put("messages", List.of(Map.of("role", "user", "content", req.user())));
        if (config.reasoningEffort() != null) {
            body.put("output_config", Map.of("effort", config.reasoningEffort()));
        }

        Map<String, String> headers = Map.of("x-api-key", config.apiKey(), "anthropic-version", API_VERSION);
        LlmHttp.Result result = http.postJson(config.url(), headers, body);

        JsonNode node = result.json();
        StringBuilder text = new StringBuilder();
        for (JsonNode block : node.path("content")) {
            if ("text".equals(block.path("type").asText())) {
                text.append(block.path("text").asText(""));
            }
        }
        return new LlmResponse(text.toString(),
                node.path("usage").path("input_tokens").asInt(0),
                node.path("usage").path("output_tokens").asInt(0),
                result.latencyMs(), config.model());
    }
}
