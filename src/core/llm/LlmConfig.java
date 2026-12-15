package core.llm;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;

/**
 * Which LLM provider to call and how. Each setting is resolved, first non-blank wins, from an env var,
 * then the optional {@code llm.properties} file, then the provider's default:
 * <pre>
 *   provider          NPS_LLM_PROVIDER         provider          GROQ
 *   url               NPS_LLM_URL              url               provider default
 *   model             NPS_LLM_MODEL            model             (required)
 *   apiKey            NPS_LLM_API_KEY          env var named by api_key_env, then the provider's standard env var
 *   timeoutSeconds    NPS_LLM_TIMEOUT_SECONDS  timeout_seconds   60
 *   maxAttempts       NPS_LLM_MAX_ATTEMPTS     max_attempts      5   (retries on 429/503/529)
 *   reasoningEffort   NPS_LLM_REASONING_EFFORT reasoning_effort  "low" for Groq gpt-oss models, else none; "none" disables
 * </pre>
 * The file never holds the key itself, only the name of the env var that does.
 */
public record LlmConfig(Provider provider, String url, String model, String apiKey,
                        int timeoutSeconds, int maxAttempts, String reasoningEffort) {

    public enum Provider {
        GROQ("https://api.groq.com/openai/v1/chat/completions", "GROQ_API_KEY"),
        OPENAI("https://api.openai.com/v1/chat/completions", "OPENAI_API_KEY"),
        OPENROUTER("https://openrouter.ai/api/v1/chat/completions", "OPENROUTER_API_KEY"),
        /** Any OpenAI-compatible server (Ollama, LM Studio, vLLM, ...): url required, key optional. */
        OPENAI_COMPATIBLE(null, null),
        ANTHROPIC("https://api.anthropic.com/v1/messages", "ANTHROPIC_API_KEY"),
        /** {@code {model}} in the url is replaced by the configured model. */
        GEMINI("https://generativelanguage.googleapis.com/v1beta/models/{model}:generateContent", "GEMINI_API_KEY");

        private final String defaultUrl;
        private final String keyEnv;

        Provider(String defaultUrl, String keyEnv) {
            this.defaultUrl = defaultUrl;
            this.keyEnv = keyEnv;
        }

        public String defaultUrl() {
            return defaultUrl;
        }

        public String keyEnv() {
            return keyEnv;
        }

        static Provider parse(String value) {
            try {
                return valueOf(value.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown LLM provider '" + value + "'; expected one of "
                        + Arrays.toString(values()));
            }
        }
    }

    private static final int DEFAULT_TIMEOUT_SECONDS = 60;
    private static final int DEFAULT_MAX_ATTEMPTS = 5;
    private static final String DEFAULT_FILE = "llm.properties";

    /**
     * Where the config file is: {@code NPS_LLM_CONFIG} if set; otherwise the first existing of
     * {@code workingDir/llm.properties} and {@code workingDir/../../llm.properties} (the repo root, when the viewer
     * runs from {@code src/ui-fx}); otherwise {@code workingDir/llm.properties}. The settings dialog uses the same rule.
     */
    public static Path locateFile(Map<String, String> env, Path workingDir) {
        String explicit = env.get("NPS_LLM_CONFIG");
        if (!isBlank(explicit)) {
            return Path.of(explicit.trim());
        }
        Path local = workingDir.resolve(DEFAULT_FILE);
        if (Files.isRegularFile(local)) {
            return local;
        }
        Path repoRoot = workingDir.resolve("../..").normalize().resolve(DEFAULT_FILE);
        return Files.isRegularFile(repoRoot) ? repoRoot : local;
    }

    /** Reads the file {@link #locateFile} finds (if present), plus the process env. */
    public static LlmConfig load() {
        Map<String, String> env = System.getenv();
        Properties file = new Properties();
        String explicit = env.get("NPS_LLM_CONFIG");
        Path path = locateFile(env, Path.of("").toAbsolutePath());
        if (!isBlank(explicit) && !Files.isRegularFile(path)) {
            throw new IllegalStateException("NPS_LLM_CONFIG points to a missing file: " + path);
        }
        if (Files.isRegularFile(path)) {
            try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
                file.load(reader);
            } catch (IOException e) {
                throw new IllegalStateException("Cannot read LLM config " + path + ": " + e.getMessage(), e);
            }
        }
        return resolve(env, file);
    }

    public static LlmConfig resolve(Map<String, String> env, Properties file) {
        String providerValue = first(env.get("NPS_LLM_PROVIDER"), file.getProperty("provider"));
        Provider provider = providerValue == null ? Provider.GROQ : Provider.parse(providerValue);

        String url = first(env.get("NPS_LLM_URL"), file.getProperty("url"), provider.defaultUrl());
        if (url == null) {
            throw new IllegalStateException("NPS_LLM_URL (or 'url' in " + DEFAULT_FILE + ") is required for " + provider);
        }

        String model = first(env.get("NPS_LLM_MODEL"), file.getProperty("model"));
        if (model == null) {
            throw new IllegalStateException("NPS_LLM_MODEL (or 'model' in " + DEFAULT_FILE + ") is not set");
        }

        String keyEnvName = first(file.getProperty("api_key_env"), provider.keyEnv());
        String apiKey = first(env.get("NPS_LLM_API_KEY"), keyEnvName == null ? null : env.get(keyEnvName));
        if (apiKey == null && provider != Provider.OPENAI_COMPATIBLE) {
            throw new IllegalStateException("No API key for " + provider + ": set NPS_LLM_API_KEY or " + keyEnvName);
        }

        int timeout = positiveInt("NPS_LLM_TIMEOUT_SECONDS",
                first(env.get("NPS_LLM_TIMEOUT_SECONDS"), file.getProperty("timeout_seconds")), DEFAULT_TIMEOUT_SECONDS);
        int attempts = positiveInt("NPS_LLM_MAX_ATTEMPTS",
                first(env.get("NPS_LLM_MAX_ATTEMPTS"), file.getProperty("max_attempts")), DEFAULT_MAX_ATTEMPTS);

        String effort = first(env.get("NPS_LLM_REASONING_EFFORT"), file.getProperty("reasoning_effort"));
        if (effort == null && provider == Provider.GROQ && model.startsWith("openai/gpt-oss")) {
            effort = "low"; // keeps hidden reasoning from eating the whole max_tokens budget (T04c)
        }
        if (effort != null && effort.equalsIgnoreCase("none")) {
            effort = null;
        }

        return new LlmConfig(provider, url, model, apiKey, timeout, attempts, effort);
    }

    @Override
    public String toString() {
        return "LlmConfig[provider=" + provider + ", url=" + url + ", model=" + model
                + ", apiKey=" + (apiKey == null ? "none" : "***") + ", timeoutSeconds=" + timeoutSeconds
                + ", maxAttempts=" + maxAttempts + ", reasoningEffort=" + reasoningEffort + "]";
    }

    private static int positiveInt(String name, String value, int fallback) {
        if (value == null) {
            return fallback;
        }
        try {
            int n = Integer.parseInt(value.trim());
            if (n >= 1) {
                return n;
            }
        } catch (NumberFormatException ignored) {
            // fall through
        }
        throw new IllegalArgumentException(name + " must be a positive integer, got '" + value + "'");
    }

    private static String first(String... values) {
        for (String v : values) {
            if (!isBlank(v)) {
                return v.trim();
            }
        }
        return null;
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
