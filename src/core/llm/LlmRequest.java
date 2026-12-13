package core.llm;

public record LlmRequest(String system, String user, double temperature, int maxTokens) {
}
