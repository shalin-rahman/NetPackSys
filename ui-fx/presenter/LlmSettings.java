package presenter;

import core.llm.LlmConfig.Provider;

/**
 * What the LLM settings dialog edits. A {@code null} field means "use the default" and is not written to
 * {@code llm.properties}. The API key itself is never part of it: only the name of the env var that holds it.
 */
public record LlmSettings(Provider provider, String model, String url, String apiKeyEnv,
                          String reasoningEffort, Integer timeoutSeconds, Integer maxAttempts) {

    public LlmSettings withProvider(Provider p) {
        return new LlmSettings(p, model, url, apiKeyEnv, reasoningEffort, timeoutSeconds, maxAttempts);
    }

    public LlmSettings withModel(String m) {
        return new LlmSettings(provider, m, url, apiKeyEnv, reasoningEffort, timeoutSeconds, maxAttempts);
    }
}
