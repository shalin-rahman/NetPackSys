package presenter;

import core.llm.LlmClient;
import core.llm.LlmConfig;
import core.llm.LlmConfig.Provider;
import core.llm.LlmException;
import core.llm.LlmResponse;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class LlmSettingsPresenterTest {

    @TempDir
    Path dir;

    private static LlmSettingsPresenter presenter(Map<String, String> env) {
        return new LlmSettingsPresenter(env, config -> req -> new LlmResponse("OK", 1, 1, 5, config.model()));
    }

    private static LlmSettings groq() {
        return new LlmSettings(Provider.GROQ, "openai/gpt-oss-120b", null, null, null, null, null);
    }

    // ---- file location ----

    @Test
    void locateConfigFilePrefersEnvThenLocalThenRepoRoot() throws IOException {
        Path work = Files.createDirectories(dir.resolve("ui-fx"));
        assertEquals(Path.of("custom.properties"),
                LlmSettingsPresenter.locateConfigFile(Map.of("NPS_LLM_CONFIG", " custom.properties "), work));
        assertEquals(work.resolve("llm.properties"), LlmSettingsPresenter.locateConfigFile(Map.of(), work));

        Path root = Files.writeString(dir.resolve("llm.properties"), "provider=GROQ");
        assertEquals(root, LlmSettingsPresenter.locateConfigFile(Map.of(), work));

        Path local = Files.writeString(work.resolve("llm.properties"), "provider=GROQ");
        assertEquals(local, LlmSettingsPresenter.locateConfigFile(Map.of(), work));
    }

    @Test
    void locateConfigFileMatchesCoreLocateFile() throws IOException {
        Path work = Files.createDirectories(dir.resolve("ui-fx"));
        Map<String, String> explicit = Map.of("NPS_LLM_CONFIG", "custom.properties");
        assertEquals(LlmConfig.locateFile(explicit, work), LlmSettingsPresenter.locateConfigFile(explicit, work));
        assertEquals(LlmConfig.locateFile(Map.of(), work), LlmSettingsPresenter.locateConfigFile(Map.of(), work));

        Files.writeString(dir.resolve("llm.properties"), "provider=GROQ");
        assertEquals(LlmConfig.locateFile(Map.of(), work), LlmSettingsPresenter.locateConfigFile(Map.of(), work));

        Files.writeString(work.resolve("llm.properties"), "provider=GROQ");
        assertEquals(LlmConfig.locateFile(Map.of(), work), LlmSettingsPresenter.locateConfigFile(Map.of(), work));
    }

    // ---- choices ----

    @Test
    void everyProviderHasLabelModelsAndUrlRule() {
        LlmSettingsPresenter p = presenter(Map.of());
        assertEquals(List.of(Provider.values()), p.providers());
        for (Provider provider : Provider.values()) {
            assertFalse(LlmSettingsPresenter.providerLabel(provider).isBlank());
            assertFalse(p.suggestedModels(provider).isEmpty());
            assertFalse(p.urlHint(provider).isBlank());
        }
        assertTrue(p.urlRequired(Provider.OPENAI_COMPATIBLE));
        assertFalse(p.urlRequired(Provider.GROQ));
        assertTrue(p.urlHint(Provider.GROQ).contains("api.groq.com"));
        assertEquals(LlmSettingsPresenter.DEFAULT_CHOICE, p.reasoningEffortChoices().get(0));
    }

    @Test
    void providerChangeKeepsOnlyAModelTheNewProviderOffers() {
        LlmSettingsPresenter p = presenter(Map.of());
        assertEquals("claude-haiku-5-5", p.modelAfterProviderChange(Provider.ANTHROPIC, "openai/gpt-oss-120b"));
        assertEquals("openai/gpt-oss-120b", p.modelAfterProviderChange(Provider.OPENROUTER, " openai/gpt-oss-120b "));
        assertEquals("gpt-5-mini", p.modelAfterProviderChange(Provider.OPENAI, null));
        assertEquals(groq().withModel("openai/gpt-oss-120b"), p.fromDefaults());
    }

    @Test
    void apiKeyEnvChoicesListDefaultsThenPresentKeyVarNamesOnly() {
        LlmSettingsPresenter p = presenter(Map.of("ZED_API_KEY", "secret", "OPENAI_API_KEY", "secret", "PATH", "x"));
        assertEquals(List.of(LlmSettingsPresenter.DEFAULT_CHOICE, "NPS_LLM_API_KEY", "ANTHROPIC_API_KEY",
                "OPENAI_API_KEY", "ZED_API_KEY"), p.apiKeyEnvChoices(Provider.ANTHROPIC));
        assertEquals(List.of(LlmSettingsPresenter.DEFAULT_CHOICE, "NPS_LLM_API_KEY", "OPENAI_API_KEY", "ZED_API_KEY"),
                p.apiKeyEnvChoices(Provider.OPENAI_COMPATIBLE));
    }

    // ---- load / save ----

    @Test
    void missingFileLoadsGroqDefaults() throws IOException {
        LlmSettings s = presenter(Map.of()).load(dir.resolve("none.properties"));
        assertEquals(Provider.GROQ, s.provider());
        assertEquals("openai/gpt-oss-120b", s.model());
        assertNull(s.url());
        assertNull(s.timeoutSeconds());
    }

    @Test
    void loadReadsValuesAndFallsBackOnBadOnes() throws IOException {
        Path f = Files.writeString(dir.resolve("llm.properties"), String.join("\n",
                "provider=openrouter", "model= m1 ", "api_key_env=MY_KEY", "reasoning_effort=high",
                "timeout_seconds=90", "max_attempts=zero"));
        LlmSettings s = presenter(Map.of()).load(f);
        assertEquals(new LlmSettings(Provider.OPENROUTER, "m1", null, "MY_KEY", "high", 90, null), s);

        LlmSettings bad = presenter(Map.of()).fromProperties(props("provider", "NOPE", "max_attempts", "0"));
        assertEquals(Provider.GROQ, bad.provider());
        assertNull(bad.maxAttempts());
    }

    @Test
    void saveKeepsCommentsDropsDefaultsAndRoundTrips() throws IOException {
        Path f = Files.writeString(dir.resolve("llm.properties"), String.join("\n",
                "# my notes", "provider=ANTHROPIC", "model=claude-haiku-5-5", "api_key_env=ANTHROPIC_API_KEY",
                "#provider=GEMINI"));
        LlmSettingsPresenter p = presenter(Map.of());
        LlmSettings s = new LlmSettings(Provider.GROQ, " openai/gpt-oss-20b ", " ",
                LlmSettingsPresenter.DEFAULT_CHOICE, "low", 60, 8);
        p.save(f, s);

        String text = Files.readString(f, StandardCharsets.UTF_8);
        assertTrue(text.startsWith("# my notes"));
        assertTrue(text.contains("#provider=GEMINI"));
        assertFalse(text.contains("api_key_env"));
        assertFalse(text.contains("timeout_seconds"), "default timeout is not written");
        Properties back = LlmSettingsPresenter.parse(text);
        assertEquals("GROQ", back.getProperty("provider"));
        assertEquals("openai/gpt-oss-20b", back.getProperty("model"));
        assertEquals("8", back.getProperty("max_attempts"));
        assertEquals(new LlmSettings(Provider.GROQ, "openai/gpt-oss-20b", null, null, "low", null, 8), p.load(f));
    }

    @Test
    void saveKeepsKeyListAndFallbackProfiles() throws IOException {
        List<String> fallbacks = List.of("fallback.1.provider=GROQ", "fallback.1.model=llama-3.3-70b-versatile",
                "fallback.1.api_key_env=GROQ_API_KEY,GROQ_API_KEY_2");
        Path f = dir.resolve("llm.properties");
        Files.write(f, List.of("provider=GROQ", "model=openai/gpt-oss-120b",
                "api_key_env=GROQ_API_KEY,GROQ_API_KEY_2", fallbacks.get(0), fallbacks.get(1), fallbacks.get(2)));
        LlmSettingsPresenter p = presenter(Map.of("GROQ_API_KEY_2", "k2"));
        LlmSettings s = p.load(f);

        LlmSettingsPresenter.KeyStatus status = p.keyStatus(s);
        assertTrue(status.ok());
        assertEquals("Key found in GROQ_API_KEY_2.", status.message());

        p.save(f, s);
        List<String> lines = Files.readAllLines(f, StandardCharsets.UTF_8);
        assertTrue(lines.contains("api_key_env=GROQ_API_KEY,GROQ_API_KEY_2"), lines.toString());
        assertTrue(lines.containsAll(fallbacks), lines.toString());
    }

    @Test
    void saveCreatesNewFileWithHeader() throws IOException {
        Path f = dir.resolve("sub/llm.properties");
        presenter(Map.of()).save(f, new LlmSettings(Provider.OPENAI_COMPATIBLE, "llama3.1",
                "http://localhost:11434/v1/chat/completions", null, null, null, null));
        String text = Files.readString(f);
        assertTrue(text.startsWith("# NetPackSys LLM configuration"));
        assertTrue(text.contains("url=http://localhost:11434/v1/chat/completions"));
    }

    @Test
    void saveRefusesInvalidSettings() {
        LlmSettingsPresenter p = presenter(Map.of());
        Path f = dir.resolve("llm.properties");
        assertThrows(IllegalArgumentException.class, () -> p.save(f, groq().withModel(" ")));
        assertFalse(Files.exists(f));
    }

    @Test
    void validateReportsEachProblem() {
        LlmSettingsPresenter p = presenter(Map.of());
        assertEquals(List.of(), p.validate(groq()));
        assertEquals(List.of("Choose a provider."), p.validate(groq().withProvider(null)));
        assertEquals(List.of("Choose or type a model name.", "Enter the endpoint URL of your local server."),
                p.validate(new LlmSettings(Provider.OPENAI_COMPATIBLE, null, null, null, null, null, null)));
        assertEquals(4, p.validate(new LlmSettings(Provider.GROQ, "m", "ftp://x", null, "extreme", 0, 0)).size());
    }

    // ---- key status / overrides ----

    @Test
    void keyStatusFollowsResolveOrder() {
        LlmSettings anthropic = new LlmSettings(Provider.ANTHROPIC, "claude-haiku-5-5", null, null, null, null, null);

        LlmSettingsPresenter.KeyStatus found = presenter(Map.of("ANTHROPIC_API_KEY", "k")).keyStatus(anthropic);
        assertTrue(found.ok());
        assertEquals("Key found in ANTHROPIC_API_KEY.", found.message());

        LlmSettingsPresenter.KeyStatus shadowed = presenter(Map.of("NPS_LLM_API_KEY", "groq-key", "ANTHROPIC_API_KEY", "k"))
                .keyStatus(anthropic);
        assertFalse(shadowed.ok());
        assertTrue(shadowed.message().contains("used instead of ANTHROPIC_API_KEY"));
        assertFalse(shadowed.message().contains("groq-key"));

        assertTrue(presenter(Map.of("NPS_LLM_API_KEY", "k"))
                .keyStatus(new LlmSettings(Provider.GROQ, "m", null, "NPS_LLM_API_KEY", null, null, null)).ok());

        LlmSettingsPresenter.KeyStatus missing = presenter(Map.of()).keyStatus(anthropic);
        assertFalse(missing.ok());
        assertTrue(missing.message().startsWith("ANTHROPIC_API_KEY is not set"));

        assertTrue(presenter(Map.of()).keyStatus(new LlmSettings(Provider.GROQ, "m", null, "MY_KEY", null, null, null))
                .message().startsWith("MY_KEY is not set"));
        assertTrue(presenter(Map.of())
                .keyStatus(new LlmSettings(Provider.OPENAI_COMPATIBLE, "m", "http://x", null, null, null, null)).ok());
        assertTrue(presenter(Map.of("NPS_LLM_API_KEY", "k"))
                .keyStatus(new LlmSettings(Provider.OPENAI_COMPATIBLE, "m", "http://x", null, null, null, null))
                .message().contains("the provider's variable"));
    }
    @Test
    void keyStatusAcceptsAListThatNamesTheSharedKey() {
        LlmSettingsPresenter p = presenter(Map.of("NPS_LLM_API_KEY", "k"));
        for (String list : List.of("NPS_LLM_API_KEY,GROQ_API_KEY_2", "GROQ_API_KEY_2, NPS_LLM_API_KEY")) {
            LlmSettingsPresenter.KeyStatus status =
                    p.keyStatus(new LlmSettings(Provider.GROQ, "m", null, list, null, null, null));
            assertTrue(status.ok(), list);
            assertEquals("Key found in NPS_LLM_API_KEY, which is tried first.", status.message());
        }
        assertFalse(p.keyStatus(new LlmSettings(Provider.GROQ, "m", null, "GROQ_API_KEY,GROQ_API_KEY_2",
                null, null, null)).ok());
    }


    @Test
    void envOverridesNameEachOverridingVariable() {
        assertEquals(List.of(), presenter(Map.of("NPS_LLM_API_KEY", "k")).envOverrides());
        List<String> w = presenter(Map.of("NPS_LLM_MODEL", "qwen/qwen3.8-27b", "NPS_LLM_PROVIDER", "GROQ",
                "NPS_LLM_URL", "http://u", "NPS_LLM_REASONING_EFFORT", "low", "NPS_LLM_TIMEOUT_SECONDS", "9",
                "NPS_LLM_MAX_ATTEMPTS", "2")).envOverrides();
        assertEquals(6, w.size());
        assertEquals("NPS_LLM_MODEL = qwen/qwen3.8-27b overrides the model chosen here.", w.get(1));
    }

    // ---- connection test ----

    @Test
    void testConnectionUsesEffectiveConfigAndReportsSuccess() {
        AtomicReference<LlmConfig> used = new AtomicReference<>();
        LlmSettingsPresenter p = new LlmSettingsPresenter(Map.of("NPS_LLM_API_KEY", "k", "NPS_LLM_MODEL", "override"),
                config -> {
                    used.set(config);
                    return req -> new LlmResponse("OK", 1, 1, 5, config.model());
                });
        assertEquals("Connected: Groq (cloud, free tier) / override answered.", p.testConnection(groq()));
        assertEquals("override", used.get().model());
    }

    @Test
    void testConnectionStopsBeforeCallingWhenSettingsOrKeyAreMissing() {
        LlmSettingsPresenter p = new LlmSettingsPresenter(Map.of(), config -> fail("must not build a client"));
        assertEquals("Not tested: Choose or type a model name.", p.testConnection(groq().withModel("")));
        assertTrue(p.testConnection(groq()).startsWith("Not tested: GROQ_API_KEY is not set"));
        assertTrue(new LlmSettingsPresenter(Map.of("GROQ_API_KEY", "k", "NPS_LLM_TIMEOUT_SECONDS", "abc"),
                config -> fail("must not build a client")).testConnection(groq()).contains("incomplete"));
    }

    @Test
    void testConnectionMapsFailuresToFriendlyText() {
        LlmClient rejects = req -> {
            throw new LlmException("{\"error\":\"raw body with secrets\"}", 401);
        };
        String msg = new LlmSettingsPresenter(Map.of("GROQ_API_KEY", "k"), c -> rejects).testConnection(groq());
        assertEquals("Failed: Groq (cloud, free tier) / openai/gpt-oss-120b: the provider rejected the API key.", msg);

        LlmClient explodes = req -> {
            throw new IllegalStateException("boom");
        };
        assertTrue(new LlmSettingsPresenter(Map.of("GROQ_API_KEY", "k"), c -> explodes).testConnection(groq())
                .endsWith("the request could not be sent."));
    }

    @Test
    void describeFailureCoversStatusFamilies() {
        assertTrue(LlmSettingsPresenter.describeFailure(403, 5).contains("API key"));
        assertTrue(LlmSettingsPresenter.describeFailure(404, 5).contains("not found"));
        assertTrue(LlmSettingsPresenter.describeFailure(400, 5).contains("model name"));
        assertTrue(LlmSettingsPresenter.describeFailure(422, 5).contains("model name"));
        assertTrue(LlmSettingsPresenter.describeFailure(429, 5).contains("after 5 attempts"));
        assertTrue(LlmSettingsPresenter.describeFailure(503, 5).contains("HTTP 503"));
        assertTrue(LlmSettingsPresenter.describeFailure(-1, 5).contains("could not reach"));
        assertTrue(LlmSettingsPresenter.describeFailure(302, 5).contains("HTTP 302"));
    }

    @Test
    void defaultConstructorUsesProcessEnvironment() {
        assertNotNull(new LlmSettingsPresenter().providers());
    }

    private static Properties props(String... kv) {
        Properties p = new Properties();
        for (int i = 0; i < kv.length; i += 2) {
            p.setProperty(kv[i], kv[i + 1]);
        }
        return p;
    }
}
