# tools/

Helper scripts for working in this repo from Git Bash (including agent Bash sessions).
Run from the repo root.

## mvn.sh — Maven with the right JDK on PATH

Git Bash doesn't inherit the Windows machine/user `PATH` the way PowerShell does, so a bare `mvn` or
`java` may be missing or stale. `mvn.sh` prepends Maven 3.9.16 and the Temurin JDK 25 `bin` folders, then
`exec`s `mvn` with every argument unchanged.

```bash
bash tools/mvn.sh -q test                              # root (core) tests
bash tools/mvn.sh -q test -Dtest=ConfigTest            # one class
bash tools/mvn.sh -q install -DskipTests               # install core so ui-fx can resolve it
bash tools/mvn.sh -f ui-fx/pom.xml test            # ui-fx tests
bash tools/mvn.sh -f ui-fx/pom.xml verify          # ui-fx + 90% JaCoCo line gate
bash tools/mvn.sh -q test 2>&1 | grep -E "Tests run:|FAIL|ERROR|BUILD"   # keep output small
```

The install paths are hard-coded to this machine (`%USERPROFILE%\tools\apache-maven-3.9.16` and
`%LOCALAPPDATA%\Programs\Eclipse Adoptium\jdk-25.*`). On another machine, edit `MAVEN_BIN`/`JDK_BIN`
or just use `mvn` directly if it is already on `PATH`.

PowerShell equivalent (no script needed):
```powershell
$env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User'); mvn -q test
```

## spec-status.sh — flip a task's status

Updates `Status:` in `specs/<TASK_ID>-*.md` **and** the task's row in the `specs/README.md` Task index,
then prints both lines so you can confirm.

```bash
bash tools/spec-status.sh T12 DONE        # statuses used: TODO | IN_PROGRESS | BLOCKED | DONE
```

It does not touch the spec's *Handoff*; fill that by hand (see `specs/README.md` → Session protocol, step 6).

## Running the Java entry points

There is no wrapper script for these; use Maven's exec plugin (resolves the runtime classpath):

| Entry point | Args (all optional) | Notes |
|---|---|---|
| `core.PacketAnalyzer` | – (interactive console) | Live capture needs Admin + Npcap; picks simulation mode (`sim`) otherwise |
| `core.eval.QueryAccuracyEvaluator` | `[repoRoot=.] [mode=baseline\|json\|json_repair]` | Real LLM calls (see `llm.properties.example`); fails over across listed keys/`fallback.N.*` profiles, logging each switch to stderr |
| `core.eval.GroundedAnswerEvaluator` | `[repoRoot=.] [repeats=3] [caseLimit]` | Real LLM calls; `caseLimit` for a cheap smoke run; same failover (a model switch makes it a mixed-model run, see `eval/grounded-answer/README.md`) |
| `core.eval.AnnotationScorer` | `[in=eval/grounded-answer/results/annotation_sample.csv] [out]` | Offline; scores the filled annotation sheet |

```bash
bash tools/mvn.sh -q compile
bash tools/mvn.sh -q org.codehaus.mojo:exec-maven-plugin:3.1.1:java \
  -Dexec.mainClass=core.eval.GroundedAnswerEvaluator "-Dexec.args=. 1 4"
```

From PowerShell, pass the `-D...` arguments as quoted strings or an array (`$a=@('-q','org.codehaus.mojo:exec-maven-plugin:3.1.1:java','"-Dexec.mainClass=..."','"-Dexec.args=. 1"'); & mvn @a`).
A bare `-Dexec.mainClass=...` gets mis-split into a bogus lifecycle phase. Avoid the `--%` stop-parsing
token if you also redirect output: it passes `*>`/`>` through to Maven as arguments.

Fat jar for the CLI: `bash tools/mvn.sh -q package -DskipTests` builds
`target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar` (main class `core.PacketAnalyzer`).
