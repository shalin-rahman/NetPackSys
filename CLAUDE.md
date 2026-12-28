# NetPackSys

Java 25 packet analyzer (pcap4j) with a JavaFX log viewer. Two Maven projects, not a multi-module build:
- `/pom.xml` — core engine + CLI (`src/core`, tests in `src/tests`), artifact `org.example:NetPackSys`.
- `ui-fx/pom.xml` — JavaFX viewer; depends on the core artifact, so core must be installed first.

## Commands
- Core tests: `mvn -q test` (root). Single class: `mvn -q test -Dtest=ConfigTest`
- Install core for the UI: `mvn -q install -DskipTests` (root)
- UI tests: `mvn -q test` (in `ui-fx`). Run UI: `mvn javafx:run` (in `ui-fx`)
- `mvn verify` in `ui-fx` enforces 90% JaCoCo line coverage per package.
- Live capture needs Admin + Npcap; use interface `sim` / "Simulation Mode" otherwise.

## Local toolchain (Windows)
- Temurin JDK 25 (compiles for Java 25 via `<release>25</release>`) and Maven 3.9.16 (`%USERPROFILE%\tools`),
  both on the user PATH. Agent shells can start with a stale PATH, so in PowerShell prefix commands with
  `$env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User');`
- There is no Python; use PowerShell, sed or the Edit tool for scripted edits.
- Expected test noise (not failures): SLF4J NOP warning, sqlite native-access warning, JaCoCo
  instrumentation errors on JDK classes in ui-fx.

## Contracts that span both projects
- Log format: `core/formatter/TabRowPacketFormatter` writes it; `ui-fx/processor/TableLogProcessor` parses it.
  Change both together and keep `TableLogProcessor` tolerant of older logs.
- Protocol filter names must match what parsers emit as `AppProto` (`HTTP`, `DNS`, `TLS`) or the
  transport name (`TCP`, `UDP`). `Config` normalizes user input to these names.

## Conventions
- Generated logs (`packet_analysis_log.txt`, `output.txt`) are large; inspect with `head`/`grep`, never read whole.
- Never read `~\AppData\Local\Temp\claude\s\942324395323\scratchpad\report.txt` whole (about 67 KB). Search it, or read only the lines you need.
- Add or update JUnit 5 tests alongside any parser/formatter/filter change.

## Clean build, console and Problems panel
- Leave no new errors or warnings behind: compiler, VS Code Problems panel, test run, or the app's console/terminal
  output. Only the noise listed under "Local toolchain" is allowed.
- After editing, check the touched files' diagnostics (getDiagnostics) and fix what you introduced. Then run the
  tests and read the output for new `WARNING`/`ERROR` lines and stack traces, not just the exit code.
- Fix the cause; don't hide it. No `@SuppressWarnings`, empty catches or silenced logging to make a warning disappear.
- The CLI and UI never show raw exceptions, `e.getMessage()` or stack traces. Bad or missing input (non-numbers,
  blanks, end of input) gets a short message and a default.
- Unused-import warnings: files can hold duplicate imports and the IDE flags only one copy. Delete just the flagged
  line and compile before moving on.
- Keep diffs minimal: don't re-indent or reformat lines you didn't otherwise change.
- "Not on the classpath" is IDE state, not a code problem; verify with Maven instead.
  - On a new file under `src/tests`, it is stale: ask the user to run "Java: Reload Projects".
  - On a `ui-fx` file, it means VS Code hasn't imported `ui-fx/pom.xml` yet: ask the user to run "Java: Reload
    Projects". (It was permanent while the viewer lived in `src/ui-fx`, inside the root's source folder; T19 moved it.)
- Build errors that say "Unresolved compilation problems" come from the IDE's compiler writing into `target/`.
  Rebuild with `mvn clean test`.

## UI work (ui-fx)
- Logic belongs in `presenter/` (plain Java, unit-tested, under the 90% gate); `PacketLogViewer` and `view/` stay thin.
- User-facing errors, progress and confirmations follow `specs/T13b-ui-polish.md` → "Feedback, errors and progress". Messages
  come from `presenter/UserMessages`, never raw `e.getMessage()` or stack traces. (Both arrive with T13b.)
- Core swallows some failures (`LlmException`/`SQLException` are dropped inside `NlQueryService`/`GroundedAnswerService`).
  Don't trust a "success" from them in the UI; see T13 for the workaround. A failed capture throws `CaptureFailedException` (T16).

## LLM layer work (Query Accuracy/Grounded Answer)
- Task specs live in `specs/`; one task per session. Follow `specs/README.md` protocol; read only the spec you were given and its listed Context.
- Session start: before any work, ask the user via AskUserQuestion with detailed options (which task, open decisions).
- Session end: always update the task spec (Status + Handoff) and the Task index in `specs/README.md`; re-update if anything changes.
- Real LLM calls go through `LlmClientFactory.fromEnvironment()`; never construct a provider client directly.
  Provider/model/key/url/timeout/retries/effort come from `NPS_LLM_*` env vars over an optional git-ignored
  `llm.properties` (template: `llm.properties.example`). Default provider is Groq. Keys never go in files.
  `api_key_env` may list several key vars and `fallback.N.*` adds profiles; `FailoverLlmClient` switches on 429/503/529/401/403 (T04h).
  Unit tests use `ScriptedLlmClient` or a local `StubHttpServer`, never the network.

# Compact instructions
When compacting, keep test results, failing assertions, and the list of files changed.

## Documents (docs/) and the project report
- Read `docs/DOCUMENT_PREPARATION_GUIDE.md` before touching `docs/` or the report. It has the file inventory, the rebuild workflow
  and a "when you change X, update Y" table (log format, delay model, tables, LLM settings, tabs, evaluation runs, test counts).
- `docs/Project_Report.docx` is the University template: never edit, overwrite or re-save it. The report master is
  `docs/NetPackSys_Project_Report.docx` (edit in Word). `docs/report_info.txt` + `docs/make_report_pdf.bat` fill the `[TBD: ...]`
  markers and write the `_final` docx/pdf; the master stays unchanged. Diagram sources are in `docs/figures/`.
- Report numbers (tests, evaluation results) must match the repo and `eval/*/results/`. Never invent results or references; use
  `[TBD: ...]`. No accuracy percentage until a clean full run exists (see T18 Handoff and T12).
- After a change that alters behaviour, update `docs/USER_MANUAL.md`, `docs/ARCHITECTURE.md` and the report in the same session,
  then the T18 Handoff if the report changed.
- `.ps1` scripts need `-ExecutionPolicy Bypass`; do not change the system policy. Do not stop Word or other processes you did not start.
