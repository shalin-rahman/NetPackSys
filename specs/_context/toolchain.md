# Toolchain & dependency reference (cached context)

Versions are as pinned in `pom.xml` / `ui-fx/pom.xml`; re-check there if a build disagrees.
Links go to the upstream docs for the pinned line. For repo scripts and entry points, see `tools/README.md`.

## Build & runtime

| Tool | Version | Where / how | Docs |
|---|---|---|---|
| JDK | Temurin 25, compiling to Java 25 (`maven.compiler.source/target` 25) | `%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-25.*` | https://adoptium.net/docs/ |
| Maven | 3.9.16 | `%USERPROFILE%\tools\apache-maven-3.9.16`; Bash: `tools/mvn.sh` | https://maven.apache.org/guides/ |
| Npcap | any recent; "WinPcap API-compatible mode" | needed only for live capture (run as Admin); otherwise use `sim` | https://npcap.com/guide/ |
| Git Bash + PowerShell 5.1 | – | no Python on this machine; script with PowerShell/sed | – |

## Core (`/pom.xml`, artifact `org.example:NetPackSys:1.0-SNAPSHOT`)

| Dependency | Version | Used for | Docs |
|---|---|---|---|
| `org.pcap4j:pcap4j-core` + `pcap4j-packetfactory-static` | 1.8.2 | live capture, packet decoding (`core.parser.*`) | https://github.com/kaitoy/pcap4j |
| `org.xerial:sqlite-jdbc` | 3.55.0.0 | evidence store (T01), read-only query execution (T06) | https://github.com/xerial/sqlite-jdbc |
| `com.fasterxml.jackson.core:jackson-databind` | 2.23.1 | LLM request/response JSON, `QuerySpec`, eval `cases.jsonl` | https://github.com/FasterXML/jackson-databind |
| `org.junit.jupiter:junit-jupiter` (test) | 5.10.2 | tests in `src/tests` | https://junit.org/junit5/docs/current/user-guide/ |
| `maven-compiler-plugin` / `maven-surefire-plugin` | 3.11.0 / 3.2.5 | build, tests | https://maven.apache.org/plugins/ |
| `maven-assembly-plugin` | 3.7.1 | `package` → `*-jar-with-dependencies.jar`, main `core.PacketAnalyzer` | https://maven.apache.org/plugins/maven-assembly-plugin/ |
| `exec-maven-plugin` (CLI-invoked, not in pom) | 3.1.1 | running evaluators: `org.codehaus.mojo:exec-maven-plugin:3.1.1:java` | https://www.mojohaus.org/exec-maven-plugin/ |

Expected test noise (not failures): SLF4J "NOP logger" warning (pcap4j), sqlite native-access warning.

## UI (`ui-fx/pom.xml`)

| Dependency | Version | Used for | Docs |
|---|---|---|---|
| `org.openjfx:javafx-controls`, `javafx-graphics` | 25.0.5.1 | viewer UI | https://openjfx.io/javadoc/25/ |
| `javafx-maven-plugin` | 0.0.8 | `mvn javafx:run` (main `PacketLogViewer`) | https://github.com/openjfx/javafx-maven-plugin |
| `org.mockito:mockito-core`, `mockito-junit-jupiter` (test) | 5.11.0 | presenter tests | https://javadoc.io/doc/org.mockito/mockito-core/latest/ |
| `jacoco-maven-plugin` | 0.8.11 | `verify`: ≥ 90% LINE coverage per PACKAGE; excludes `PacketLogViewer*`, `LlmSettingsDialog*`, `UserManualWindow*`, `view/**` | https://www.jacoco.org/jacoco/trunk/doc/maven.html |
| core `org.example:NetPackSys` | 1.0-SNAPSHOT | must be `mvn install`ed from the root first | – |

Expected noise: JaCoCo instrumentation errors on JDK classes.

## LLM providers (`core.llm`, via `LlmClientFactory.fromEnvironment()` only)

Config precedence: `NPS_LLM_*` env vars > `llm.properties` (git-ignored; location: `NPS_LLM_CONFIG`, else
`./llm.properties`, else `../llm.properties`) > provider default. Template with every key: `llm.properties.example`.
Keys only ever come from env vars (`NPS_LLM_API_KEY` or the provider's own variable).

| Provider | Key env var | Wire format | Docs |
|---|---|---|---|
| `GROQ` (default) | `GROQ_API_KEY` | OpenAI chat completions; `reasoning_effort` (default `low` for `openai/gpt-oss-*`) | https://console.groq.com/docs/api-reference |
| `OPENAI` | `OPENAI_API_KEY` | OpenAI chat completions | https://platform.openai.com/docs/api-reference/chat |
| `OPENROUTER` | `OPENROUTER_API_KEY` | OpenAI-compatible | https://openrouter.ai/docs |
| `OPENAI_COMPATIBLE` | optional | OpenAI-compatible at `url` (Ollama, LM Studio, vLLM) | https://github.com/ollama/ollama/blob/main/docs/openai.md |
| `ANTHROPIC` | `ANTHROPIC_API_KEY` | Messages API; effort sent as `output_config.effort` | https://docs.claude.com/en/api/messages |
| `GEMINI` | `GEMINI_API_KEY` | `generateContent`; `{model}` substituted in `url`; effort ignored | https://ai.google.dev/api/generate-content |

Retries: `max_attempts` (default 5) on 429/503/529, honoring `Retry-After`. Free-tier Groq hits 429s on full
eval runs; use `NPS_LLM_MAX_ATTEMPTS=10` and/or a `caseLimit`. Unit tests never touch the network
(`ScriptedLlmClient`, `StubHttpServer`).

Multiple keys and fallback profiles (T04h): `api_key_env=GROQ_API_KEY,GROQ_API_KEY_2` lists key vars, tried in
order after `NPS_LLM_API_KEY`. Unset vars are skipped and a repeated key value is used once. Numbered
`fallback.N.provider|model|api_key_env|url|reasoning_effort|timeout_seconds|max_attempts` entries add profiles,
ordered by N. Each uses its own provider's defaults, and `NPS_LLM_*` vars do not apply to it. A fallback with no
set key var is skipped. `LlmConfig.loadProfiles()` expands all of this to one config per (profile, key).
`LlmClientFactory.fromEnvironment()`/`create(List)` wraps more than one config in `FailoverLlmClient`. That client
moves on after a 429/503/529/401/403 that is still failing once the inner retries are used up, never goes back, and
prints one `LLM: ... switching to ...` line to stderr.
