package core.llm;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.*;

public class LlmConfigTest {

    private static Map<String, String> env(String... kv) {
        Map<String, String> m = new HashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            m.put(kv[i], kv[i + 1]);
        }
        return m;
    }

    private static Properties file(String... kv) {
        Properties p = new Properties();
        for (int i = 0; i < kv.length; i += 2) {
            p.setProperty(kv[i], kv[i + 1]);
        }
        return p;
    }

    @Test
    public void defaultsToGroq() {
        LlmConfig c = LlmConfig.resolve(env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"), file());

        assertEquals(LlmConfig.Provider.GROQ, c.provider());
        assertEquals("https://api.groq.com/openai/v1/chat/completions", c.url());
        assertEquals(60, c.timeoutSeconds());
        assertEquals(5, c.maxAttempts());
        assertNull(c.reasoningEffort());
    }

    @Test
    public void envOverridesFile() {
        LlmConfig c = LlmConfig.resolve(
                env("NPS_LLM_PROVIDER", "openai", "NPS_LLM_MODEL", "env-model", "NPS_LLM_API_KEY", "k",
                        "NPS_LLM_TIMEOUT_SECONDS", "30"),
                file("provider", "anthropic", "model", "file-model", "timeout_seconds", "90"));

        assertEquals(LlmConfig.Provider.OPENAI, c.provider());
        assertEquals("env-model", c.model());
        assertEquals(30, c.timeoutSeconds());
        assertEquals("https://api.openai.com/v1/chat/completions", c.url());
    }

    @Test
    public void fileSuppliesEverythingWithApiKeyEnvIndirection() {
        LlmConfig c = LlmConfig.resolve(env("MY_KEY", "secret"),
                file("provider", "OPENROUTER", "url", "http://x/v1", "model", "a/b", "api_key_env", "MY_KEY",
                        "timeout_seconds", "15", "max_attempts", "2", "reasoning_effort", "high"));

        assertEquals(LlmConfig.Provider.OPENROUTER, c.provider());
        assertEquals("http://x/v1", c.url());
        assertEquals("a/b", c.model());
        assertEquals("secret", c.apiKey());
        assertEquals(15, c.timeoutSeconds());
        assertEquals(2, c.maxAttempts());
        assertEquals("high", c.reasoningEffort());
    }

    @Test
    public void providerStandardKeyEnvIsFallback() {
        LlmConfig c = LlmConfig.resolve(
                env("NPS_LLM_PROVIDER", "anthropic", "NPS_LLM_MODEL", "claude-opus-5-5", "ANTHROPIC_API_KEY", "ak"),
                file());

        assertEquals("ak", c.apiKey());
        assertEquals("https://api.anthropic.com/v1/messages", c.url());
    }

    @Test
    public void missingModelThrows() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> LlmConfig.resolve(env("NPS_LLM_API_KEY", "k"), file()));
        assertTrue(ex.getMessage().contains("NPS_LLM_MODEL"), ex.getMessage());
    }

    @Test
    public void missingKeyThrowsNamingEnvVarOnly() {
        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> LlmConfig.resolve(env("NPS_LLM_PROVIDER", "gemini", "NPS_LLM_MODEL", "g"), file()));
        assertTrue(ex.getMessage().contains("GEMINI_API_KEY"), ex.getMessage());
    }

    @Test
    public void openAiCompatibleKeyOptionalButUrlRequired() {
        LlmConfig c = LlmConfig.resolve(env("NPS_LLM_PROVIDER", "openai_compatible", "NPS_LLM_MODEL", "llama3",
                "NPS_LLM_URL", "http://localhost:11434/v1/chat/completions"), file());
        assertNull(c.apiKey());

        assertThrows(IllegalStateException.class, () -> LlmConfig.resolve(
                env("NPS_LLM_PROVIDER", "openai_compatible", "NPS_LLM_MODEL", "llama3"), file()));
    }

    @Test
    public void unknownProviderAndBadNumbersRejected() {
        IllegalArgumentException ex = assertThrows(IllegalArgumentException.class, () -> LlmConfig.resolve(
                env("NPS_LLM_PROVIDER", "bogus", "NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"), file()));
        assertTrue(ex.getMessage().contains("ANTHROPIC"), ex.getMessage());

        assertThrows(IllegalArgumentException.class, () -> LlmConfig.resolve(
                env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k", "NPS_LLM_MAX_ATTEMPTS", "0"), file()));
        assertThrows(IllegalArgumentException.class, () -> LlmConfig.resolve(
                env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k", "NPS_LLM_TIMEOUT_SECONDS", "abc"), file()));
    }

    @Test
    public void gptOssOnGroqDefaultsToLowEffortAndNoneDisables() {
        LlmConfig c = LlmConfig.resolve(env("NPS_LLM_MODEL", "openai/gpt-oss-120b", "NPS_LLM_API_KEY", "k"), file());
        assertEquals("low", c.reasoningEffort());

        LlmConfig off = LlmConfig.resolve(env("NPS_LLM_MODEL", "openai/gpt-oss-120b", "NPS_LLM_API_KEY", "k",
                "NPS_LLM_REASONING_EFFORT", "none"), file());
        assertNull(off.reasoningEffort());
    }

    @Test
    public void toStringHidesKey() {
        LlmConfig c = LlmConfig.resolve(env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "super-secret"), file());
        assertFalse(c.toString().contains("super-secret"), c.toString());
    }

    @Test
    public void factoryPicksClientPerProvider() {
        assertInstanceOf(OpenAiCompatibleLlmClient.class, LlmClientFactory.create(
                LlmConfig.resolve(env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"), file())));
        assertInstanceOf(AnthropicLlmClient.class, LlmClientFactory.create(LlmConfig.resolve(
                env("NPS_LLM_PROVIDER", "anthropic", "NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"), file())));
        assertInstanceOf(GeminiLlmClient.class, LlmClientFactory.create(LlmConfig.resolve(
                env("NPS_LLM_PROVIDER", "gemini", "NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"), file())));
    }

    // ---- file location (T13i) ----

    @TempDir
    Path dir;

    @Test
    void locateFile_fallsBackToRepoRootFromUiFxWorkingDir() throws IOException {
        Path work = Files.createDirectories(dir.resolve("ui-fx"));
        Path root = Files.writeString(dir.resolve("llm.properties"), "provider=GROQ");

        assertEquals(root.toAbsolutePath().normalize(), LlmConfig.locateFile(Map.of(), work).toAbsolutePath().normalize());
    }

    @Test
    void locateFile_localFileWinsOverRepoRoot_noneFoundMeansLocal() throws IOException {
        Path work = Files.createDirectories(dir.resolve("ui-fx"));
        assertEquals(work.resolve("llm.properties"), LlmConfig.locateFile(Map.of(), work));

        Files.writeString(dir.resolve("llm.properties"), "provider=GROQ");
        Path local = Files.writeString(work.resolve("llm.properties"), "provider=GEMINI");
        assertEquals(local, LlmConfig.locateFile(Map.of(), work));
    }

    @Test
    void locateFile_envVarWinsEvenWhenOthersExist() throws IOException {
        Path work = Files.createDirectories(dir.resolve("ui-fx"));
        Files.writeString(dir.resolve("llm.properties"), "provider=GROQ");
        Files.writeString(work.resolve("llm.properties"), "provider=GEMINI");

        assertEquals(Path.of("custom.properties"),
                LlmConfig.locateFile(Map.of("NPS_LLM_CONFIG", " custom.properties "), work));
    }

    // ---- multiple keys and fallback profiles (T04h) ----

    @Test
    void keyListSkipsUnsetVarsAndPutsSharedKeyFirstWithoutDuplicates() {
        List<LlmConfig> p = LlmConfig.resolveProfiles(env("NPS_LLM_MODEL", "m", "B", "kb", "C", "kc"),
                file("api_key_env", " A , B,C "));
        assertEquals(List.of("kb", "kc"), p.stream().map(LlmConfig::apiKey).toList());
        assertEquals(List.of("B", "C"), p.stream().map(LlmConfig::keyLabel).toList());

        List<LlmConfig> shared = LlmConfig.resolveProfiles(
                env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "kc", "B", "kb", "C", "kc"), file("api_key_env", "A,B,C"));
        assertEquals(List.of("kc", "kb"), shared.stream().map(LlmConfig::apiKey).toList());
        assertEquals(List.of("NPS_LLM_API_KEY", "B"), shared.stream().map(LlmConfig::keyLabel).toList());
        assertEquals("kc", LlmConfig.resolve(env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "kc", "B", "kb"),
                file("api_key_env", "A,B")).apiKey());

        IllegalStateException ex = assertThrows(IllegalStateException.class,
                () -> LlmConfig.resolveProfiles(env("NPS_LLM_MODEL", "m"), file("api_key_env", "A,B")));
        assertTrue(ex.getMessage().contains("A") && ex.getMessage().contains("B"), ex.getMessage());
    }

    @Test
    void fallbacksOrderedByNumberWithOwnProviderDefaults() {
        List<LlmConfig> p = LlmConfig.resolveProfiles(
                env("NPS_LLM_MODEL", "env-model", "GROQ_API_KEY", "g", "GEMINI_API_KEY", "ge", "G2", "g2"),
                file("model", "file-model",
                        "fallback.3.provider", "gemini", "fallback.3.model", "gemini-2.5-flash",
                        "fallback.1.provider", "GROQ", "fallback.1.model", "llama-3.3-70b-versatile",
                        "fallback.1.api_key_env", "GROQ_API_KEY,G2", "fallback.1.timeout_seconds", "20"));

        assertEquals(List.of("env-model", "llama-3.3-70b-versatile", "llama-3.3-70b-versatile", "gemini-2.5-flash"),
                p.stream().map(LlmConfig::model).toList());
        assertEquals(List.of("GROQ_API_KEY", "GROQ_API_KEY", "G2", "GEMINI_API_KEY"),
                p.stream().map(LlmConfig::keyLabel).toList());
        assertEquals(20, p.get(1).timeoutSeconds());
        LlmConfig gemini = p.get(3);
        assertEquals(LlmConfig.Provider.GEMINI, gemini.provider());
        assertEquals(LlmConfig.Provider.GEMINI.defaultUrl(), gemini.url());
        assertEquals(60, gemini.timeoutSeconds());
        assertEquals(5, gemini.maxAttempts());
        assertNull(gemini.reasoningEffort());
    }

    @Test
    void fallbackWithoutKeyIsSkippedAndUnknownProviderThrows() {
        List<LlmConfig> p = LlmConfig.resolveProfiles(env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"),
                file("fallback.1.provider", "anthropic", "fallback.1.model", "claude-haiku-5-5",
                        "fallback.2.provider", "openai_compatible", "fallback.2.model", "llama3",
                        "fallback.2.url", "http://localhost:11434/v1/chat/completions"));
        assertEquals(List.of("m", "llama3"), p.stream().map(LlmConfig::model).toList());
        assertNull(p.get(1).apiKey());

        assertThrows(IllegalStateException.class, () -> LlmConfig.resolveProfiles(
                env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k"),
                file("fallback.1.provider", "bogus", "fallback.1.model", "x")));
        assertThrows(IllegalStateException.class, () -> LlmConfig.resolveProfiles(
                env("NPS_LLM_MODEL", "m", "NPS_LLM_API_KEY", "k", "GEMINI_API_KEY", "ge"),
                file("fallback.1.provider", "gemini")));
    }

    @Test
    void toStringAndLabelsNameEnvVarsNeverKeys() {
        List<LlmConfig> p = LlmConfig.resolveProfiles(env("NPS_LLM_MODEL", "m", "K1", "secret-one", "K2", "secret-two"),
                file("api_key_env", "K1,K2"));
        for (LlmConfig c : p) {
            assertFalse(c.toString().contains("secret"), c.toString());
            assertFalse(c.keyLabel().contains("secret"), c.keyLabel());
        }
        assertTrue(p.get(1).toString().contains("K2"), p.get(1).toString());
    }

    @Test
    void factoryWrapsOnlyWhenThereIsMoreThanOneEntry() {
        Map<String, String> e = env("NPS_LLM_MODEL", "m", "K1", "a", "K2", "b");
        assertInstanceOf(OpenAiCompatibleLlmClient.class,
                LlmClientFactory.create(LlmConfig.resolveProfiles(e, file("api_key_env", "K1"))));
        assertInstanceOf(FailoverLlmClient.class,
                LlmClientFactory.create(LlmConfig.resolveProfiles(e, file("api_key_env", "K1,K2"))));
    }
}
