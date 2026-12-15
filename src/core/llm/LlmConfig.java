package core.llm;

import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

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
 * The file never holds the key itself, only the name of the env var that does. {@code api_key_env} may list several
 * names ({@code A,B,C}), and numbered {@code fallback.N.*} entries add further profiles; see {@link #resolveProfiles}.
 * {@code keyLabel} is the env var name the key came from (null when keyless), safe to show or log.
 */
public record LlmConfig(Provider provider, String url, String model, String apiKey,
                        int timeoutSeconds, int maxAttempts, String reasoningEffort, String keyLabel) {

    /** A config whose key has no env var name (hand-built, e.g. in tests). */
    public LlmConfig(Provider provider, String url, String model, String apiKey,
                     int timeoutSeconds, int maxAttempts, String reasoningEffort) {
        this(provider, url, model, apiKey, timeoutSeconds, maxAttempts, reasoningEffort, null);
    }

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
    private static final String SHARED_KEY_ENV = "NPS_LLM_API_KEY";
    private static final Pattern FALLBACK_KEY = Pattern.compile("fallback\\.(\\d{1,9})\\..+");

    /**
     * Where the config file is: {@code NPS_LLM_CONFIG} if set; otherwise the first existing of
     * {@code workingDir/llm.properties} and {@code workingDir/../llm.properties} (the repo root, when the viewer
     * runs from {@code ui-fx}); otherwise {@code workingDir/llm.properties}. The settings dialog uses the same rule.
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
        Path repoRoot = workingDir.resolve("..").normalize().resolve(DEFAULT_FILE);
        return Files.isRegularFile(repoRoot) ? repoRoot : local;
    }

    /** Reads the file {@link #locateFile} finds (if present), plus the process env. */
    public static LlmConfig load() {
        Map<String, String> env = System.getenv();
        return resolve(env, readFile(env));
    }

    /** Every (profile, key) from {@link #load()}'s sources, in failover order; see {@link #resolveProfiles}. */
    public static List<LlmConfig> loadProfiles() {
        Map<String, String> env = System.getenv();
        return resolveProfiles(env, readFile(env));
    }

    private static Properties readFile(Map<String, String> env) {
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
        return file;
    }

    /** The primary profile with its first key. */
    public static LlmConfig resolve(Map<String, String> env, Properties file) {
        return primary(env, file).get(0);
    }

    /**
     * One config per (profile, key), in failover order: the primary's keys ({@code NPS_LLM_API_KEY} first, then each
     * set var of the comma-separated {@code api_key_env}, a repeated key value only once), then each
     * {@code fallback.N.*} profile by number. A fallback uses its own provider's defaults, not the primary's or the
     * {@code NPS_LLM_*} vars, and is skipped when none of its key vars is set.
     */
    public static List<LlmConfig> resolveProfiles(Map<String, String> env, Properties file) {
        List<LlmConfig> out = new ArrayList<>(primary(env, file));
        for (int n : fallbackNumbers(file)) {
            String prefix = "fallback." + n + ".";
            try {
                String providerValue = file.getProperty(prefix + "provider");
                Provider provider = isBlank(providerValue) ? Provider.GROQ : Provider.parse(providerValue);
                out.addAll(profile(provider, file.getProperty(prefix + "url"), file.getProperty(prefix + "model"),
                        null, file.getProperty(prefix + "api_key_env"), env,
                        file.getProperty(prefix + "timeout_seconds"), file.getProperty(prefix + "max_attempts"),
                        file.getProperty(prefix + "reasoning_effort"), prefix));
            } catch (IllegalArgumentException e) {
                throw new IllegalStateException("Invalid " + prefix + "* in " + DEFAULT_FILE + ": " + e.getMessage(), e);
            }
        }
        return out;
    }

    private static List<LlmConfig> primary(Map<String, String> env, Properties file) {
        String providerValue = first(env.get("NPS_LLM_PROVIDER"), file.getProperty("provider"));
        Provider provider = providerValue == null ? Provider.GROQ : Provider.parse(providerValue);
        List<LlmConfig> configs = profile(provider,
                first(env.get("NPS_LLM_URL"), file.getProperty("url")),
                first(env.get("NPS_LLM_MODEL"), file.getProperty("model")),
                first(env.get(SHARED_KEY_ENV)), file.getProperty("api_key_env"), env,
                first(env.get("NPS_LLM_TIMEOUT_SECONDS"), file.getProperty("timeout_seconds")),
                first(env.get("NPS_LLM_MAX_ATTEMPTS"), file.getProperty("max_attempts")),
                first(env.get("NPS_LLM_REASONING_EFFORT"), file.getProperty("reasoning_effort")), null);
        if (configs.isEmpty()) {
            throw new IllegalStateException("No API key for " + provider + ": set " + SHARED_KEY_ENV + " or "
                    + String.join(", ", keyEnvNames(file.getProperty("api_key_env"), provider)));
        }
        return configs;
    }

    /**
     * One config per usable key of a profile; empty when it needs a key and has none. {@code prefix} is null for the
     * primary (messages then name the {@code NPS_LLM_*} vars) or {@code fallback.N.}.
     */
    private static List<LlmConfig> profile(Provider provider, String urlValue, String modelValue, String sharedKey,
                                           String keyEnvList, Map<String, String> env, String timeoutValue,
                                           String attemptsValue, String effortValue, String prefix) {
        String url = first(urlValue, provider.defaultUrl());
        if (url == null) {
            throw new IllegalStateException(settingName(prefix, "url") + " is required for " + provider);
        }
        String model = first(modelValue);
        if (model == null) {
            throw new IllegalStateException(settingName(prefix, "model") + " is not set");
        }
        int timeout = positiveInt(prefix == null ? "NPS_LLM_TIMEOUT_SECONDS" : prefix + "timeout_seconds",
                first(timeoutValue), DEFAULT_TIMEOUT_SECONDS);
        int attempts = positiveInt(prefix == null ? "NPS_LLM_MAX_ATTEMPTS" : prefix + "max_attempts",
                first(attemptsValue), DEFAULT_MAX_ATTEMPTS);

        String effort = first(effortValue);
        if (effort == null && provider == Provider.GROQ && model.startsWith("openai/gpt-oss")) {
            effort = "low"; // keeps hidden reasoning from eating the whole max_tokens budget (T04c)
        }
        if (effort != null && effort.equalsIgnoreCase("none")) {
            effort = null;
        }

        Map<String, String> keys = new LinkedHashMap<>(); // key value -> env var name; never logged
        if (sharedKey != null) {
            keys.put(sharedKey, SHARED_KEY_ENV);
        }
        for (String name : keyEnvNames(keyEnvList, provider)) {
            String value = first(env.get(name));
            if (value != null) {
                keys.putIfAbsent(value, name);
            }
        }
        List<LlmConfig> out = new ArrayList<>();
        for (Map.Entry<String, String> key : keys.entrySet()) {
            out.add(new LlmConfig(provider, url, model, key.getKey(), timeout, attempts, effort, key.getValue()));
        }
        if (out.isEmpty() && provider == Provider.OPENAI_COMPATIBLE) {
            out.add(new LlmConfig(provider, url, model, null, timeout, attempts, effort, null));
        }
        return out;
    }

    private static String settingName(String prefix, String key) {
        return prefix == null
                ? "NPS_LLM_" + key.toUpperCase(Locale.ROOT) + " (or '" + key + "' in " + DEFAULT_FILE + ")"
                : prefix + key;
    }

    /** The comma-separated names in {@code api_key_env}, else the provider's standard var. */
    private static List<String> keyEnvNames(String keyEnvList, Provider provider) {
        List<String> names = new ArrayList<>();
        if (keyEnvList != null) {
            for (String name : keyEnvList.split(",")) {
                if (!name.isBlank()) {
                    names.add(name.trim());
                }
            }
        }
        if (names.isEmpty() && provider.keyEnv() != null) {
            names.add(provider.keyEnv());
        }
        return names;
    }

    private static Set<Integer> fallbackNumbers(Properties file) {
        Set<Integer> numbers = new TreeSet<>();
        for (String name : file.stringPropertyNames()) {
            Matcher m = FALLBACK_KEY.matcher(name);
            if (m.matches()) {
                numbers.add(Integer.parseInt(m.group(1)));
            }
        }
        return numbers;
    }

    @Override
    public String toString() {
        return "LlmConfig[provider=" + provider + ", url=" + url + ", model=" + model
                + ", apiKey=" + (apiKey == null ? "none" : "***") + ", keyLabel=" + keyLabel
                + ", timeoutSeconds=" + timeoutSeconds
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
