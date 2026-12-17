package core.llm;

/** {@code jsonOutput} asks the provider for a JSON object reply where it has such a mode (OpenAI-compatible, Gemini). */
public record LlmRequest(String system, String user, double temperature, int maxTokens, boolean jsonOutput) {

    public LlmRequest(String system, String user, double temperature, int maxTokens) {
        this(system, user, temperature, maxTokens, false);
    }
}
