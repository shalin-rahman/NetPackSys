# NetPackSys

Java 21 packet analyzer (pcap4j) with a JavaFX log viewer. Two Maven projects, not a multi-module build:
- `/pom.xml` — core engine + CLI (`src/core`, tests in `src/tests`), artifact `org.example:NetPackSys`.
- `src/ui-fx/pom.xml` — JavaFX viewer; depends on the core artifact, so core must be installed first.

## Commands
- Core tests: `mvn -q test` (root). Single class: `mvn -q test -Dtest=ConfigTest`
- Install core for the UI: `mvn -q install -DskipTests` (root)
- UI tests: `mvn -q test` (in `src/ui-fx`). Run UI: `mvn javafx:run` (in `src/ui-fx`)
- `mvn verify` in `src/ui-fx` enforces 90% JaCoCo line coverage per package.
- Live capture needs Admin + Npcap; use interface `sim` / "Simulation Mode" otherwise.

## Local toolchain (Windows)
- Temurin JDK 25 (compiles to Java 21 via `<release>21</release>`) and Maven 3.9.16 (`%USERPROFILE%\tools`),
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
- Add or update JUnit 5 tests alongside any parser/formatter/filter change.

## LLM layer work (Query Accuracy/Grounded Answer)
- Task specs live in `specs/`; one task per session. Follow `specs/README.md` protocol; read only the spec you were given and its listed Context.
- Session start: before any work, ask the user via AskUserQuestion with detailed options (which task, open decisions).
- Session end: always update the task spec (Status + Handoff) and the Task index in `specs/README.md`; re-update if anything changes.

# Compact instructions
When compacting, keep test results, failing assertions, and the list of files changed.
