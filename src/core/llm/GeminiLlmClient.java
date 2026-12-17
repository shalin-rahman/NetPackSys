package core.llm;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Google Gemini {@code generateContent} API: header {@code x-goog-api-key}; {@code {model}} in the url is
 * replaced by the configured model; request {"systemInstruction":{"parts":[{"text"}]},
 * "contents":[{"role":"user","parts":[{"text"}]}],"generationConfig":{"temperature","maxOutputTokens"}};
 * response {"candidates":[{"content":{"parts":[{"text"}...]}}],"usageMetadata":{"promptTokenCount",
 * "candidatesTokenCount"}}. {@code reasoningEffort} is not mapped (Gemini thinking controls are out of scope).
 */
public final class GeminiLlmClient implements LlmClient {

    private final LlmConfig config;
    private final LlmHttp http;

    public GeminiLlmClient(LlmConfig config) {
        this.config = config;
        this.http = new LlmHttp(config);
    }

    @Override
    public LlmResponse complete(LlmRequest req) throws LlmException {
        Map<String, Object> userContent = new LinkedHashMap<>();
        userContent.put("role", "user");
        userContent.put("parts", List.of(Map.of("text", req.user())));
        Map<String, Object> generationConfig = new LinkedHashMap<>();
        generationConfig.put("temperature", req.temperature());
        generationConfig.put("maxOutputTokens", req.maxTokens());
        if (req.jsonOutput()) {
            generationConfig.put("responseMimeType", "application/json");
        }

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("systemInstruction", Map.of("parts", List.of(Map.of("text", req.system()))));
        body.put("contents", List.of(userContent));
        body.put("generationConfig", generationConfig);

        String url = config.url().replace("{model}", config.model());
        LlmHttp.Result result = http.postJson(url, Map.of("x-goog-api-key", config.apiKey()), body);

        JsonNode node = result.json();
        StringBuilder text = new StringBuilder();
        for (JsonNode part : node.path("candidates").path(0).path("content").path("parts")) {
            text.append(part.path("text").asText(""));
        }
        return new LlmResponse(text.toString(),
                node.path("usageMetadata").path("promptTokenCount").asInt(0),
                node.path("usageMetadata").path("candidatesTokenCount").asInt(0),
                result.latencyMs(), config.model());
    }
}
