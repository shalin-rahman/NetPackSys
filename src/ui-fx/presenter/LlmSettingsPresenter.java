package presenter;

import core.llm.LlmClient;
import core.llm.LlmClientFactory;
import core.llm.LlmConfig;
import core.llm.LlmConfig.Provider;
import core.llm.LlmException;
import core.llm.LlmRequest;

import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Function;

/**
 * Logic behind the LLM settings dialog: the choices it offers, reading and saving {@code llm.properties},
 * explaining where the key comes from, and a connection test. Mirrors {@link LlmConfig#resolve} without changing it.
 */
public final class LlmSettingsPresenter {

    /** Shown in a choice list for "leave unset, use the default". */
    public static final String DEFAULT_CHOICE = "(default)";
    public static final int DEFAULT_TIMEOUT_SECONDS = 60;
    public static final int DEFAULT_MAX_ATTEMPTS = 5;
    static final String SHARED_KEY_ENV = "NPS_LLM_API_KEY";
    private static final String FILE_NAME = "llm.properties";
    private static final List<String> HEADER = List.of(
            "# NetPackSys LLM configuration, written by the viewer's LLM settings dialog.",
            "# NPS_LLM_* env vars override this file. The API key never goes here, only the env var holding it.");

    /** Result of checking where the key would come from. {@code ok} is false when a call would fail or surprise. */
    public record KeyStatus(boolean ok, String message) {
    }

    private final Map<String, String> env;
    private final Function<LlmConfig, LlmClient> clientFactory;

    public LlmSettingsPresenter() {
        this(System.getenv(), LlmClientFactory::create);
    }

    public LlmSettingsPresenter(Map<String, String> env, Function<LlmConfig, LlmClient> clientFactory) {
        this.env = Map.copyOf(env);
        this.clientFactory = clientFactory;
    }

    /** {@code NPS_LLM_CONFIG}, else the first existing of ./llm.properties and ../../llm.properties, else ./llm.properties. */
    public static Path locateConfigFile(Map<String, String> env, Path workingDir) {
        String explicit = env.get("NPS_LLM_CONFIG");
        if (!isBlank(explicit)) {
            return Path.of(explicit.trim());
        }
        Path local = workingDir.resolve(FILE_NAME);
        if (Files.isRegularFile(local)) {
            return local;
        }
        Path repoRoot = workingDir.resolve("../..").normalize().resolve(FILE_NAME);
        return Files.isRegularFile(repoRoot) ? repoRoot : local;
    }

    // ---- choices -------------------------------------------------------------------------------------------

    public List<Provider> providers() {
        return List.of(Provider.values());
    }

    public static String providerLabel(Provider provider) {
        return switch (provider) {
            case GROQ -> "Groq (cloud, free tier)";
            case OPENAI -> "OpenAI";
            case OPENROUTER -> "OpenRouter";
            case OPENAI_COMPATIBLE -> "Local / OpenAI-compatible (Ollama, LM Studio)";
            case ANTHROPIC -> "Anthropic Claude";
            case GEMINI -> "Google Gemini";
        };
    }

    /** Suggested models; the model box stays editable for anything else. */
    public List<String> suggestedModels(Provider provider) {
        return switch (provider) {
            case GROQ -> List.of("openai/gpt-oss-120b", "openai/gpt-oss-20b", "qwen/qwen3.8-27b");
            case OPENAI -> List.of("gpt-5-mini", "gpt-5");
            case OPENROUTER -> List.of("openai/gpt-oss-120b", "anthropic/claude-haiku-5-5");
            case OPENAI_COMPATIBLE -> List.of("llama3.1", "qwen2.5");
            case ANTHROPIC -> List.of("claude-haiku-5-5", "claude-sonnet-5-5", "claude-opus-5-5");
            case GEMINI -> List.of("gemini-2.5-flash", "gemini-2.5-pro");
        };
    }

    /** Keeps the typed model if the new provider suggests it, else picks the new provider's first suggestion. */
    public String modelAfterProviderChange(Provider provider, String typedModel) {
        List<String> models = suggestedModels(provider);
        String typed = trimToNull(typedModel);
        return typed != null && models.contains(typed) ? typed : models.get(0);
    }

    public List<String> reasoningEffortChoices() {
        return List.of(DEFAULT_CHOICE, "low", "medium", "high", "none");
    }

    /** Default first, then the shared and provider vars, then any other {@code *_API_KEY} var that exists (names only). */
    public List<String> apiKeyEnvChoices(Provider provider) {
        Set<String> choices = new LinkedHashSet<>();
        choices.add(DEFAULT_CHOICE);
        choices.add(SHARED_KEY_ENV);
        if (provider.keyEnv() != null) {
            choices.add(provider.keyEnv());
        }
        Set<String> present = new TreeSet<>();
        for (String name : env.keySet()) {
            if (name.toUpperCase(Locale.ROOT).endsWith("_API_KEY")) {
                present.add(name);
            }
        }
        choices.addAll(present);
        return new ArrayList<>(choices);
    }

    public boolean urlRequired(Provider provider) {
        return provider.defaultUrl() == null;
    }

    public String urlHint(Provider provider) {
        return urlRequired(provider)
                ? "Required, e.g. http://localhost:11434/v1/chat/completions"
                : "Leave empty for " + provider.defaultUrl();
    }

    // ---- load / validate / save ----------------------------------------------------------------------------

    /** Reads the file; a missing file gives Groq defaults. Unknown or malformed values fall back to defaults. */
    public LlmSettings load(Path file) throws IOException {
        Properties p = new Properties();
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                p.load(reader);
            }
        }
        return fromProperties(p);
    }

    /** Settings for an empty file: Groq with its first suggested model. */
    public LlmSettings fromDefaults() {
        return fromProperties(new Properties());
    }

    LlmSettings fromProperties(Properties p) {
        Provider provider = parseProvider(p.getProperty("provider"));
        String model = trimToNull(p.getProperty("model"));
        if (model == null) {
            model = suggestedModels(provider).get(0);
        }
        return new LlmSettings(provider, model, trimToNull(p.getProperty("url")),
                trimToNull(p.getProperty("api_key_env")), trimToNull(p.getProperty("reasoning_effort")),
                parsePositive(p.getProperty("timeout_seconds")), parsePositive(p.getProperty("max_attempts")));
    }

    /** Problems that block saving, as messages for the user; empty when the settings can be saved. */
    public List<String> validate(LlmSettings s) {
        List<String> problems = new ArrayList<>();
        if (s.provider() == null) {
            problems.add("Choose a provider.");
            return problems;
        }
        if (isBlank(s.model())) {
            problems.add("Choose or type a model name.");
        }
        if (isBlank(s.url())) {
            if (urlRequired(s.provider())) {
                problems.add("Enter the endpoint URL of your local server.");
            }
        } else if (!s.url().trim().matches("(?i)https?://\\S+")) {
            problems.add("The endpoint URL must start with http:// or https://.");
        }
        if (s.reasoningEffort() != null && !reasoningEffortChoices().contains(s.reasoningEffort())) {
            problems.add("Reasoning effort must be one of low, medium, high or none.");
        }
        if (s.timeoutSeconds() != null && s.timeoutSeconds() < 1) {
            problems.add("Timeout must be at least 1 second.");
        }
        if (s.maxAttempts() != null && s.maxAttempts() < 1) {
            problems.add("Attempts must be at least 1.");
        }
        return problems;
    }

    /** Writes the settings, keeping the file's comments and unrelated lines. Defaults are left out. */
    public void save(Path file, LlmSettings s) throws IOException {
        List<String> problems = validate(s);
        if (!problems.isEmpty()) {
            throw new IllegalArgumentException(String.join(" ", problems));
        }
        List<String> lines = Files.isRegularFile(file)
                ? Files.readAllLines(file, StandardCharsets.UTF_8)
                : new ArrayList<>(HEADER);
        List<String> updated = PropertiesLines.update(lines, toValues(s));
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.write(file, updated, StandardCharsets.UTF_8);
    }

    Map<String, String> toValues(LlmSettings s) {
        Map<String, String> v = new LinkedHashMap<>();
        v.put("provider", s.provider().name());
        v.put("model", s.model().trim());
        v.put("url", trimToNull(s.url()));
        v.put("api_key_env", choice(s.apiKeyEnv()));
        v.put("reasoning_effort", choice(s.reasoningEffort()));
        v.put("timeout_seconds", nonDefault(s.timeoutSeconds(), DEFAULT_TIMEOUT_SECONDS));
        v.put("max_attempts", nonDefault(s.maxAttempts(), DEFAULT_MAX_ATTEMPTS));
        return v;
    }

    // ---- explanations ----------------------------------------------------------------------------------------

    /** Which env var the key would come from, mirroring {@link LlmConfig#resolve}. Never reveals the key. */
    public KeyStatus keyStatus(LlmSettings s) {
        String chosen = choice(s.apiKeyEnv());
        String keyVar = chosen != null ? chosen : s.provider().keyEnv();
        if (isSet(SHARED_KEY_ENV)) {
            if (SHARED_KEY_ENV.equals(keyVar)) {
                return new KeyStatus(true, "Key found in " + SHARED_KEY_ENV + ".");
            }
            return new KeyStatus(false, SHARED_KEY_ENV + " is set, so it is used instead of "
                    + (keyVar == null ? "the provider's variable" : keyVar)
                    + ". Make sure it holds a " + providerLabel(s.provider()) + " key, or remove it.");
        }
        if (keyVar != null && isSet(keyVar)) {
            return new KeyStatus(true, "Key found in " + keyVar + ".");
        }
        if (s.provider() == Provider.OPENAI_COMPATIBLE) {
            return new KeyStatus(true, "No key set. That is fine for most local servers.");
        }
        return new KeyStatus(false, (keyVar == null ? SHARED_KEY_ENV : keyVar) + " is not set. Set it as a user "
                + "environment variable, then restart the viewer.");
    }

    /** One warning per {@code NPS_LLM_*} env var that overrides a choice made in the dialog. */
    public List<String> envOverrides() {
        List<String> warnings = new ArrayList<>();
        addOverride(warnings, "NPS_LLM_PROVIDER", "provider");
        addOverride(warnings, "NPS_LLM_MODEL", "model");
        addOverride(warnings, "NPS_LLM_URL", "endpoint URL");
        addOverride(warnings, "NPS_LLM_REASONING_EFFORT", "reasoning effort");
        addOverride(warnings, "NPS_LLM_TIMEOUT_SECONDS", "timeout");
        addOverride(warnings, "NPS_LLM_MAX_ATTEMPTS", "attempts");
        return warnings;
    }

    private void addOverride(List<String> warnings, String var, String what) {
        if (isSet(var)) {
            warnings.add(var + " = " + env.get(var).trim() + " overrides the " + what
                    + " chosen here.");
        }
    }

    // ---- connection test -------------------------------------------------------------------------------------

    /**
     * Sends one tiny request with the configuration that would actually run (env overrides included).
     * Blocks, so call it off the UI thread. Never throws; the message is safe to show.
     */
    public String testConnection(LlmSettings s) {
        List<String> problems = validate(s);
        if (!problems.isEmpty()) {
            return "Not tested: " + problems.get(0);
        }
        KeyStatus key = keyStatus(s);
        if (!key.ok() && !isSet(SHARED_KEY_ENV)) {
            return "Not tested: " + key.message();
        }
        Properties p = new Properties();
        toValues(s).forEach((k, v) -> {
            if (v != null) {
                p.setProperty(k, v);
            }
        });
        LlmConfig config;
        try {
            config = LlmConfig.resolve(env, p);
        } catch (RuntimeException e) {
            return "Not tested: the settings, combined with the NPS_LLM_* environment variables, are incomplete.";
        }
        String target = providerLabel(config.provider()) + " / " + config.model();
        try {
            clientFactory.apply(config).complete(new LlmRequest("Reply with the single word OK.", "ping", 0.0, 32));
            return "Connected: " + target + " answered.";
        } catch (LlmException e) {
            return "Failed: " + target + ": " + describeFailure(e.statusCode(), config.maxAttempts());
        } catch (RuntimeException e) {
            return "Failed: " + target + ": the request could not be sent.";
        }
    }

    static String describeFailure(int status, int attempts) {
        if (status == 401 || status == 403) {
            return "the provider rejected the API key.";
        }
        if (status == 404) {
            return "the model or endpoint URL was not found.";
        }
        if (status == 400 || status == 422) {
            return "the provider rejected the request; check the model name.";
        }
        if (status == 429) {
            return "still rate limited after " + attempts + " attempts; wait a minute and try again.";
        }
        if (status >= 500) {
            return "the provider is unavailable right now (HTTP " + status + ").";
        }
        if (status < 0) {
            return "could not reach the endpoint (network, proxy or timeout).";
        }
        return "unexpected answer from the provider (HTTP " + status + ").";
    }

    // ---- helpers ---------------------------------------------------------------------------------------------

    private boolean isSet(String var) {
        return !isBlank(env.get(var));
    }

    private static Provider parseProvider(String value) {
        if (isBlank(value)) {
            return Provider.GROQ;
        }
        try {
            return Provider.valueOf(value.trim().toUpperCase(Locale.ROOT).replace('-', '_'));
        } catch (IllegalArgumentException e) {
            return Provider.GROQ;
        }
    }

    private static Integer parsePositive(String value) {
        if (isBlank(value)) {
            return null;
        }
        try {
            int n = Integer.parseInt(value.trim());
            return n >= 1 ? n : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String nonDefault(Integer value, int fallback) {
        return value == null || value == fallback ? null : String.valueOf(value);
    }

    /** Maps the "(default)" choice and blanks to null. */
    private static String choice(String value) {
        String v = trimToNull(value);
        return v == null || DEFAULT_CHOICE.equals(v) ? null : v;
    }

    private static String trimToNull(String s) {
        return isBlank(s) ? null : s.trim();
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }

    /** Parses properties text; used by tests to read back what {@link #save} wrote. */
    static Properties parse(String text) throws IOException {
        Properties p = new Properties();
        p.load(new StringReader(text));
        return p;
    }
}
