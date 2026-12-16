# NetPackSys — Developer Runbook

Step-by-step instructions for getting NetPackSys building, tested and running on a new machine, and
for the day-to-day development workflows the project uses. See [README.md](README.md) for the
architecture/design write-up and [CLAUDE.md](CLAUDE.md) for the condensed version Claude Code sessions
follow.

## 1. Prerequisites

| Tool | Version | Why |
|---|---|---|
| JDK | 21+ (project targets Java 21; Temurin JDK 25 is known to work via `<release>21</release>`) | Compiles both Maven projects. |
| Maven | 3.9.x | Builds/tests both projects. |
| Npcap (Windows) / libpcap (Linux/macOS) | any recent | Only needed for **live** packet capture; "Simulation Mode" needs neither. |
| Administrator / root privileges | — | Only for live capture. Not needed for build, tests, or Simulation Mode. |

No Python is used anywhere in this repo; scripted edits/tooling are PowerShell or POSIX shell.

## 2. First-time setup

1. Clone the repo.
2. Put the JDK and Maven on `PATH`:
   - **Generic PowerShell helper**: `.\scripts\setup-java.ps1` auto-detects a JDK 21 install in common
     Windows locations (or pass `-JdkPath` explicitly) and sets `JAVA_HOME`/`PATH` for the current
     session, then prints `java -version` / `mvn -v` so you can confirm it worked.
   - **If Maven/JDK are already installed but not on this shell's `PATH`** (common right after
     install, or in a fresh terminal): prefix commands with
     ```powershell
     $env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User');
     ```
   - **Git Bash**: Windows machine/user `PATH` doesn't carry into Git Bash the same way. Use
     `tools/mvn.sh <args>` instead of a bare `mvn` — it's a one-line wrapper that puts Maven + the JDK on
     `PATH` for that shell before running `mvn "$@"`. (It currently hardcodes one developer's install
     paths under `%USERPROFILE%\tools` — edit `tools/mvn.sh`'s `MAVEN_BIN`/`JDK_BIN` to match your own
     machine if those paths don't exist on yours.)
3. Verify: `mvn -v` and `java -version` should both resolve.

## 3. Building & testing — core (`/pom.xml`)

Run from the repo root.

```bash
mvn -q test                       # all core tests
mvn -q test -Dtest=ConfigTest     # a single test class
mvn -q install -DskipTests        # installs the core artifact locally so ui-fx can depend on it
mvn package                       # builds the runnable jar
java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar
```

**Install core before touching ui-fx** — the two are separate Maven projects, not a multi-module build,
and `ui-fx/pom.xml` depends on the core artifact (`org.example:NetPackSys`) by Maven coordinates, not
by a relative path. Skipping `mvn -q install -DskipTests` is the most common cause of a confusing
"artifact not found" when building the UI for the first time, or after a core-side dependency/version bump.

**Expected test noise (not failures)**, seen in console output: an SLF4J "no-operation (NOP) logger"
warning, a SQLite native-access warning, and (in `ui-fx`'s `mvn verify`) JaCoCo instrumentation errors on
JDK classes. None of these indicate a test failure — check the `Tests run:` / `BUILD SUCCESS` lines, not
the presence of warnings.

## 4. Building & testing — the UI (`ui-fx/pom.xml`)

Run from `ui-fx` (after step 3's `mvn -q install -DskipTests` at the root).

```powershell
cd ui-fx
mvn -q test           # presenter unit tests (plain Java, no JavaFX runtime needed)
mvn verify             # also enforces the 90% JaCoCo line-coverage gate, per package
mvn javafx:run         # runs the viewer in Simulation Mode, no elevation needed
```

The 90% JaCoCo gate applies **per package**; `PacketLogViewer`, `LlmSettingsDialog`, `UserManualWindow`
and everything under `view/` are excluded (thin JavaFX wiring, checked by hand instead — see
[ui-fx/README.md](ui-fx/README.md#architecture)). New logic belongs in `presenter/` (plain Java,
unit-tested) so it's covered by the gate; keep `PacketLogViewer`/`view/` thin.

## 5. Live capture (optional)

Live capture needs Administrator privileges and Npcap (Windows) / libpcap (other OSes); without them,
use interface `sim` ("Simulation Mode") instead, which needs no special privileges and produces
deterministic synthetic traffic.

Both the CLI and the viewer suggest the connected adapter (one that is up with a routable IPv4 address):
the CLI marks it `(connected)` and offers its number as the suggestion, the viewer pre-selects it in green.
Loopback and WAN Miniport adapters are never suggested.

```powershell
cd ui-fx
.\run_admin.ps1       # self-elevates (UAC prompt), then runs mvn clean javafx:run
```

**Known gotcha**: `run_admin.ps1` currently hardcodes another developer's `JAVA_HOME` and an older local
Maven path. If it can't find Java/Maven on your machine, either edit those two lines to your own install
paths, or just run `mvn clean javafx:run` yourself from an already-elevated PowerShell/terminal instead.

## 6. LLM layer configuration

The LLM-backed features (NL query, grounded answers, the UI's Ask tab, evaluation harnesses) go through
one provider-agnostic `LlmClient`, built by `LlmClientFactory.fromEnvironment()` — never construct a
provider client directly in new code.

1. Copy the template: `llm.properties.example` → `llm.properties` (git-ignored; never commit a copy with
   a real key in it — **keys never go in this file**, only the name of the env var that holds one).
2. Edit `llm.properties`: `provider` (`GROQ` default, or `OPENAI` / `OPENROUTER` / `OPENAI_COMPATIBLE` /
   `ANTHROPIC` / `GEMINI`), `model`, optionally `url` (required for `OPENAI_COMPATIBLE`, e.g. a local
   Ollama server), `api_key_env` (which env var holds the key — defaults to `NPS_LLM_API_KEY`, then the
   provider's standard variable name, e.g. `GROQ_API_KEY`), `timeout_seconds`, `max_attempts` (429/503/529
   retry count), `reasoning_effort`.
3. Set the actual key as an environment variable (User scope on Windows is convenient — e.g.
   `NPS_LLM_API_KEY` or the provider-specific name) — **not** in any file.
4. Every setting above can also be set as an `NPS_LLM_*` env var, which **overrides** the file — useful
   for a one-off run with a different model/provider without editing `llm.properties`. The running
   viewer's Tools → "LLM Settings…" dialog can edit the file and run a connection test, and warns which
   `NPS_LLM_*` env vars are currently overriding it.
   **Which file is read** (`LlmConfig.locateFile`, shared by the app and the dialog): `NPS_LLM_CONFIG` if set
   (it must exist), else `./llm.properties`, else `../llm.properties` (the repo root, when running from
   `ui-fx`), else `./llm.properties` (absent, so defaults and env vars only). A save in the dialog takes
   effect on the viewer's next Ask, with no restart.
   **Several keys / fallback models (T04h).** `api_key_env` may be a comma-separated list
   (`api_key_env=GROQ_API_KEY,GROQ_API_KEY_2`), tried in order after `NPS_LLM_API_KEY`. Numbered `fallback.N.*`
   entries (`provider`, `model`, `api_key_env`, optional `url`/`reasoning_effort`/`timeout_seconds`/`max_attempts`)
   add further profiles, tried by number once the primary's keys are used up. Each uses its own provider's
   defaults. When a key gets 429/503/529/401/403 even after its retries, calls switch to the next key or profile
   for the rest of the process and log one `LLM: ... switching to ...` line to stderr (env var names only). The
   settings dialog edits only the primary profile. It keeps a key list and the `fallback.*` lines when it saves.
5. Unit tests never call a real LLM or the network — they use `ScriptedLlmClient` or a local
   `StubHttpServer`. A real call only happens when you explicitly run the app, a settings-dialog
   connection test, or an evaluation harness's `main()` by hand.

**Windows PATH/env gotcha for agent/scripted sessions**: a `User`-scope environment variable set via
PowerShell (e.g. `setx`, or the System Properties dialog) does not automatically appear in an
already-running Git Bash session. Either start a fresh shell, or pull it in explicitly for just that
command, e.g. in PowerShell: `$env:NPS_LLM_API_KEY=[Environment]::GetEnvironmentVariable('NPS_LLM_API_KEY','User')`.

### Groq key setup (step by step)

1. Sign in at <https://console.groq.com>, open **API Keys** (<https://console.groq.com/keys>) and create a key.
   Copy it then; the console doesn't show it again.
2. Save it as a **User-scope** environment variable. Either use Windows' "Edit environment variables for your
   account" dialog, or run this in your own PowerShell window and paste the key at the prompt, which keeps it out
   of the command history:
   ```powershell
   [Environment]::SetEnvironmentVariable('GROQ_API_KEY', (Read-Host 'Paste key'), 'User')
   ```
3. Create the config, if you haven't: `Copy-Item llm.properties.example llm.properties` at the repo root, then set:
   ```properties
   provider=GROQ
   model=openai/gpt-oss-120b
   api_key_env=GROQ_API_KEY
   ```
4. Close and reopen VS Code (or your terminal) so it sees the new variable.
5. Check the names that are set, without printing any key:
   ```powershell
   [Environment]::GetEnvironmentVariables('User').Keys | Where-Object { $_ -match 'API_KEY|NPS_LLM' }
   ```
   An `NPS_LLM_MODEL`, `NPS_LLM_PROVIDER` or similar in that list overrides `llm.properties`.
6. Test it: run the viewer, open Tools → "LLM Settings…" and run the connection test. It makes one real call.

**More than one key.** Add each under its own name (`GROQ_API_KEY_2`, `GROQ_API_KEY_3`, ...) and list them:
`api_key_env=GROQ_API_KEY,GROQ_API_KEY_2,GROQ_API_KEY_3`. If `NPS_LLM_API_KEY` is set, it is tried first.

**Extra keys don't always add quota.** Groq applies rate limits
[at the organization level](https://console.groq.com/docs/rate-limits), so keys from one organization share one
limit, and switching between them gains nothing once it is used up. Your own limits are at
<https://console.groq.com/settings/limits>. If they are too low for a run, move to a higher Groq plan, split the
run across days, or add a `fallback.N.*` profile for another provider (that makes a mixed-model run; see
`eval/grounded-answer/README.md`).

**Smoke run before a long evaluation** (real calls, uses quota; the arguments are those used for T12: repo root,
repetitions, case limit):

```bash
bash tools/mvn.sh -q compile exec:java -Dexec.mainClass=core.eval.GroundedAnswerEvaluator -Dexec.args=". 1 4"
```

| What you see | What it means |
|---|---|
| "No API key" error | None of the listed variables is visible to this process. Redo steps 4 and 5. |
| `LLM: ... failed with HTTP 429; switching to ...` | That key is limited, and the next one is in use. |
| `HTTP 401` or `403` | The key is wrong or revoked. Create a new one. |
| Every entry fails with 429 | The quota is used up (see "Extra keys don't always add quota"). Wait for the reset or add a fallback. |

### Free models

Reported as of 2026-12-16, mostly by third-party sites. Limits and model names change often, so confirm them in
your own account before relying on them.

| Provider | Free models | Key env var | Reported free limit | Catch |
|---|---|---|---|---|
| Ollama (runs on your PC) | `gpt-oss:20b`, `llama3.1`, `qwen3` | none | no quota | Speed depends on your hardware. |
| [Groq](https://console.groq.com/settings/limits) | `openai/gpt-oss-120b`, `openai/gpt-oss-20b`, `qwen/qwen3.8-27b` | `GROQ_API_KEY` | 100 to 1,000 requests/day (sources disagree) | Shared across your organization. |
| Gemini ([AI Studio](https://aistudio.google.com)) | Flash and Flash-Lite models | `GEMINI_API_KEY` | varies by model | Free-tier prompts may be used to improve Google's products. |
| [OpenRouter](https://openrouter.ai/models) | model names ending in `:free` | `OPENROUTER_API_KEY` | 50 requests/day | The list of free models changes. |

Cerebras and SambaNova also serve `gpt-oss-120b`. Cerebras may be a time-limited trial that needs a card, and
SambaNova's free tier is reported as only 20 requests/day. Packet data goes to whichever provider answers; Ollama
is the only option here that keeps it on your machine.

**Groq with a local Ollama backup** (install [Ollama](https://ollama.com), then run `ollama pull gpt-oss:20b`, a
download of several GB). Add to `llm.properties`:

```properties
fallback.1.provider=OPENAI_COMPATIBLE
fallback.1.url=http://localhost:11434/v1/chat/completions
fallback.1.model=gpt-oss:20b
```

For evaluation results (T08/T12), use one model and no fallback, so the rows stay comparable.

## 7. LLM-layer spec-driven development workflow

The Query Accuracy / Grounded Answer work (`core.llm.*`, `core.eval.*`) is built one task at a time
against Markdown specs in `specs/`, not in one pass. This matters for anyone picking up that work:

1. Read `specs/README.md`'s **Task index** and the **Handoff** of the last `DONE` task.
2. `specs/README.md`'s **Next-task ordering** rule picks the next task deterministically (critical path
   first, then the lowest-ID ready side branch) — don't guess or ask which of several ready tasks to do.
3. Start a **fresh session per task**; load only the spec's own `## Context` list (never `docs/`,
   generated logs, `target/`, or other specs wholesale).
4. Tests first: write the spec's *Acceptance tests* exactly as given, confirm they fail, then implement
   until green.
5. Verify narrow → wide: `tools/mvn.sh test -Dtest=<TaskTests>` first, then the full `tools/mvn.sh test`
   once; compare the total against the previous Handoff's baseline (a drop is a regression).
6. Close out with `tools/spec-status.sh <TASK_ID> DONE|IN_PROGRESS|BLOCKED` (flips `Status:` in the spec
   and its Task-index row in one step), then hand-edit the spec's own `## Handoff` section — test counts,
   decisions, deviations, open questions for the next session. The next session reads the Handoff, not
   chat history.
7. A packaged `spec-task` Claude Code skill wraps this whole protocol plus the two `tools/` scripts; see
   `.claude/skills/spec-task/SKILL.md`, or just follow `specs/README.md` directly.

Global rules worth repeating here (full list in `CLAUDE.md` and `specs/README.md`): dependency versions
are fixed (don't add/bump one — write a new task spec if one seems genuinely needed); no SQL string
concatenation with user/LLM-derived text (`PreparedStatement` parameters only); packet-derived strings
(HTTP Path, DNS Query, SNI, `Info`, any `app_fields` value) are untrusted data; unit tests never call a
real LLM or the network.

## 8. UI development conventions (`ui-fx`)

- New logic goes in `presenter/` (plain Java, unit-tested, held to the 90% JaCoCo gate);
  `PacketLogViewer` and `view/` stay thin JavaFX wiring.
- User-facing errors, progress and confirmations follow `specs/T13b-ui-polish.md` → "Feedback, errors and
  progress": the status bar for info/success/warnings, inline text for input mistakes, a dialog only for
  errors that stop an operation, and text that always comes from `presenter/UserMessages` — never a raw
  `e.getMessage()` or a stack trace on screen.
- Motion goes through `ViewFormat.motionMillis(ms, animationsOn)`, honoring the View → Animations toggle;
  nothing may be shown *only* inside an animation.
- Core swallows some failures silently (`LlmException`/`SQLException` are dropped inside
  `NlQueryService`/`GroundedAnswerService`), so don't trust a bare "success" from them in the UI; see
  `specs/T13-ui-ask-panel.md` for the workaround (`RecordingLlmClient`). A failed live capture is no longer
  swallowed (T16): `PacketAnalyzerApp.run()` throws `CaptureFailedException` with the packet count reached,
  after the partial log is flushed, and `UserMessages` turns it into "Capture stopped early".
- `ui-fx/README.md` carries the full current feature list, known limitations, and the UI roadmap
  table (which spec adds what, in what order).

## 9. Log format contract (spans both projects)

`core/formatter/TabRowPacketFormatter` writes the tab-row log; `ui-fx/processor/TableLogProcessor` parses
it independently (no shared dependency). **Change both together**, and keep `TableLogProcessor` tolerant
of older log versions. Protocol filter names must match what parsers emit as `AppProto` (`HTTP`, `DNS`,
`TLS`) or the transport name (`TCP`, `UDP`); `Config` normalizes user-facing aliases (e.g. `HTTPS` → `TLS`)
to these names.

Generated logs (`packet_analysis_log.txt`, `output.txt`) are large — inspect with `head`/`grep`, never
open the whole file in an editor or load it wholesale.

## 10. Troubleshooting quick reference

| Symptom | Likely cause / fix |
|---|---|
| `ui-fx` build fails with the core artifact "not found" | Run `mvn -q install -DskipTests` at the repo root first (§3). |
| `mvn`/`java` not found in a new shell | PATH wasn't picked up this session — see §2's PowerShell prefix or `tools/mvn.sh`. |
| A `User`-scope env var (e.g. `NPS_LLM_API_KEY`) is empty in Bash/Git Bash | It was set after that shell started, or in a different shell type — see §6's gotcha. |
| `run_admin.ps1` can't find Java/Maven | It hardcodes another developer's paths — edit them or run `mvn clean javafx:run` from an elevated shell yourself (§5). |
| SLF4J/SQLite warnings, or JaCoCo errors on JDK classes in `ui-fx` | Expected noise, not a failure (§3) — check `Tests run:`/`BUILD SUCCESS`. |
| LLM Settings saved, but Ask still uses the old model | Check for an `NPS_LLM_*` env var overriding the file (the dialog lists them); env vars win over `llm.properties`. |
| "Capture stopped early" after a live capture | The adapter or driver failed mid-run; the packets captured before that are loaded, but the log is incomplete. Check that the adapter is connected and enabled, then re-run the capture. |
| Live capture doesn't see any interfaces | Npcap isn't installed, or you're not elevated — use interface `sim` (Simulation Mode) instead. |
| An `IN_PROGRESS` LLM-layer task's real run came back almost entirely "rejected" | Known, tracked finding — read the relevant task's Handoff in `specs/` before assuming it's a new bug (see `specs/T08-*`/`specs/T12-*`). |

## 11. Where to go next

- [README.md](README.md) — architecture, design patterns, SOLID principles, domain model.
- [docs/USER_MANUAL.md](docs/USER_MANUAL.md) — end-user feature documentation (also shown in the viewer
  via Help → User Manual / F1).
- [specs/README.md](specs/README.md) — the LLM-layer task index, session protocol, and global rules.
- [ui-fx/README.md](ui-fx/README.md) — full UI feature list, architecture, known limitations, and
  the UI roadmap table.
- [CLAUDE.md](CLAUDE.md) — the condensed version of this runbook that Claude Code sessions follow.
