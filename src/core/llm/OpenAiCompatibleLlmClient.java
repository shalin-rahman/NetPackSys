package core.llm;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * OpenAI chat-completions wire format, used by Groq, OpenAI, OpenRouter and local servers (Ollama, LM Studio,
 * vLLM): request {"model","messages":[system,user],"temperature","max_tokens"[,"reasoning_effort"]};
 * response {"choices":[{"message":{"content"}}],"usage":{"prompt_tokens","completion_tokens"}}.
 */
public final class OpenAiCompatibleLlmClient implements LlmClient {

    private final LlmConfig config;
    private final LlmHttp http;

    public OpenAiCompatibleLlmClient(LlmConfig config) {
        this.config = config;
        this.http = new LlmHttp(config);
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", config.model());
        body.put("messages", List.of(
                Map.of("role", "system", "content", req.system()),
                Map.of("role", "user", "content", req.user())));
        body.put("temperature", req.temperature());
        body.put("max_tokens", req.maxTokens());
        if (config.reasoningEffort() != null) {
            body.put("reasoning_effort", config.reasoningEffort());
        }
        if (req.jsonOutput()) {
            body.put("response_format", Map.of("type", "json_object"));
        }

        Map<String, String> headers = config.apiKey() == null
                ? Map.of() : Map.of("Authorization", "Bearer " + config.apiKey());
        LlmHttp.Result result = http.postJson(config.url(), headers, body);

        JsonNode node = result.json();
        return new LlmResponse(
                node.path("choices").path(0).path("message").path("content").asText(""),
                node.path("usage").path("prompt_tokens").asInt(0),
                node.path("usage").path("completion_tokens").asInt(0),
                result.latencyMs(), config.model());
    }
}
