package core.llm;

/** Builds the {@link LlmClient} for the configured provider. */
public final class LlmClientFactory {

    private LlmClientFactory() {
    }

    /** Client for {@link LlmConfig#load()}: env vars, then {@code llm.properties}, then provider defaults. */
    public static LlmClient fromEnvironment() {
        return create(LlmConfig.load());
    }

    public static LlmClient create(LlmConfig config) {
        return switch (config.provider()) {
            case GROQ, OPENAI, OPENROUTER, OPENAI_COMPATIBLE -> new OpenAiCompatibleLlmClient(config);
            case ANTHROPIC -> new AnthropicLlmClient(config);
            case GEMINI -> new GeminiLlmClient(config);
        };
    }
}
