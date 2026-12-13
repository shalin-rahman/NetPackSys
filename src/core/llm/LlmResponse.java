package core.llm;

public record LlmResponse(String text, int inputTokens, int outputTokens, long latencyMs, String model) {
}
