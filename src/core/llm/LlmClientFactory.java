package core.llm;

import java.util.ArrayList;
import java.util.List;

/** Builds the {@link LlmClient} for the configured provider. */
public final class LlmClientFactory {

    private LlmClientFactory() {
    }

    /**
     * Client for {@link LlmConfig#loadProfiles()}: env vars, then {@code llm.properties}, then provider defaults,
     * failing over across keys and fallback profiles when there is more than one.
     */
    public static LlmClient fromEnvironment() {
        return create(LlmConfig.loadProfiles());
    }

    public static LlmClient create(LlmConfig config) {
        return switch (config.provider()) {
            case GROQ, OPENAI, OPENROUTER, OPENAI_COMPATIBLE -> new OpenAiCompatibleLlmClient(config);
            case ANTHROPIC -> new AnthropicLlmClient(config);
            case GEMINI -> new GeminiLlmClient(config);
        };
    }

    /** The plain client for a single (profile, key); otherwise a {@link FailoverLlmClient} over them in order. */
    public static LlmClient create(List<LlmConfig> profiles) {
        if (profiles.size() == 1) {
            return create(profiles.get(0));
        }
        List<FailoverLlmClient.Entry> entries = new ArrayList<>();
        for (LlmConfig c : profiles) {
            String label = c.provider() + "/" + c.model() + (c.keyLabel() == null ? "" : " [" + c.keyLabel() + "]");
            entries.add(new FailoverLlmClient.Entry(label, create(c)));
        }
        return new FailoverLlmClient(entries);
    }
}
