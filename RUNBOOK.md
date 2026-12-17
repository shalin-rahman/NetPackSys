# NetPackSys runbook

This guide gets NetPackSys built, tested and running on a new Windows machine. It also covers the jobs you
will do often after that. If you want to know how the system is designed, read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
[CLAUDE.md](CLAUDE.md) is a short version of this guide for Claude Code sessions.

The code is split into two separate Maven projects:

- the root folder (`pom.xml`) holds the core engine and the command-line app;
- `ui-fx/` holds the JavaFX log viewer, a desktop window that is built on top of the core.

The viewer needs the core, so you always build the core first and the viewer second.

## 1. What you need

| Tool | Version | Do I need it? |
|---|---|---|
| Git | any recent | Yes, to get the code. |
| JDK | 21 or newer (Temurin JDK 25 works; the code is compiled for Java 21) | Yes. |
| Maven | 3.9.x | Yes. |
| Npcap (Windows) or libpcap (Linux/macOS) | any recent | Only for capturing real traffic. |
| Administrator rights | – | Only for capturing real traffic. |
| An LLM API key (for example Groq) | – | Only for the Ask tab and the evaluations. |

You can do everything else without Npcap, admin rights or a key. "Simulation Mode" makes fake but repeatable
traffic, and the demo scenarios load ready-made data. The repo uses no Python; scripts are PowerShell or shell.

## 2. Run this branch from scratch

Follow these steps in order. After each one you'll see what should happen, so you know it worked before you
go on. Use a normal PowerShell window (not "Run as administrator") unless a step tells you otherwise.

**Before you start.** Plan for about 30 minutes the first time, most of it spent on downloads. You need an
internet connection and about 2 GB of free disk space for the tools and Maven's download folder
(`%USERPROFILE%\.m2`).

### Step 1. Install the tools

You need three things: Git, a JDK (Java 21 or newer) and Maven 3.9.

1. **Git and the JDK.** The quickest way is `winget`, which comes with Windows 10 and 11:
   ```powershell
   winget install Git.Git
   winget install EclipseAdoptium.Temurin.21.JDK
   ```
   You can also download them yourself from <https://git-scm.com> and <https://adoptium.net>. Any JDK from 21
   up works. The project builds Java 21 code even with a newer JDK.
2. **Maven.** Download the "Binary zip archive" from <https://maven.apache.org/download.cgi> and unzip it
   somewhere simple, for example `C:\tools\apache-maven-3.9.x`.
3. **Add Maven to your PATH.** Open the Start menu, search for "Edit environment variables for your account",
   select **Path**, click **Edit**, then **New**, and add Maven's `bin` folder (for example
   `C:\tools\apache-maven-3.9.x\bin`). The Temurin installer adds Java for you. If you installed a JDK some
   other way, add its `bin` folder here too.
4. **Npcap (only for real traffic).** If you want to capture from a real network card later, install Npcap
   from <https://npcap.com>. You can skip this for now.

### Step 2. Get the code and switch to this branch

Pick a folder for the code, then run:

```powershell
git clone git@github.com:shalin-rahman/NetPackSys.git
cd NetPackSys
git checkout dev_UI_llm
```

You should see `Switched to branch 'dev_UI_llm'`. If the clone asks about SSH keys and you haven't set any
up, use the web address instead: `git clone https://github.com/shalin-rahman/NetPackSys.git`.

### Step 3. Check that this window can find Java and Maven

A window you opened before installing the tools won't see them. Close it and open a new one, or run this line
to reload the PATH in the same window:

```powershell
$env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User');
```

Then check:

```powershell
java -version
mvn -v
```

Both should print a version: Java 21 or newer, and Maven 3.9. Look at the "Java version" line in the `mvn -v`
output too. If it shows an older Java than `java -version`, set `JAVA_HOME` to your new JDK folder.
If Java isn't found at all, `.\scripts\setup-java.ps1` looks for a JDK in the usual places and sets it up for
this window. If your JDK is somewhere else, add `-JdkPath <folder>`.

### Step 4. Build and test the core

From the repo root (the `NetPackSys` folder):

```powershell
mvn -q test
```

The first run downloads everything the project needs, so give it a few minutes. It worked if it finishes
without any `FAILURE` or `ERROR` lines. You may see two warnings, one about an "SLF4J NOP logger" and one
about SQLite "native access". Both are normal.

### Step 5. Install the core so the viewer can use it

```powershell
mvn -q install -DskipTests
```

This copies the core into Maven's local folder, where the viewer looks for it. Don't skip it. Without it, the
viewer build in the next step fails with "artifact not found". Run it again whenever you change the core.

### Step 6. Build and test the viewer

```powershell
cd ui-fx
mvn -q test
```

Just like in step 4, it worked if you see no `FAILURE` lines. You may also see JaCoCo errors that mention JDK
classes. Those are normal too.

### Step 7. Start the viewer

Still in `ui-fx`:

```powershell
mvn javafx:run
```

The NetPackSys window opens. The first start is slower because JavaFX is downloaded. To stop the viewer,
close its window, or press Ctrl+C in the terminal.

### Step 8. Try it with no network setup

In the viewer:

1. Choose **File → Load demo scenario → portScan22**. The table fills with packets, and the window title
   says "(synthetic data)".
2. Open the **Security** tab. You should see a port-scan alert.
3. Open **Statistics** for a summary of the traffic.
4. Press **Ctrl+N** (New Capture), leave **Simulation Mode** selected and start. After a short fake capture,
   the table shows the new packets.

If all of that works, the branch is running correctly. The steps below are optional.

### Step 9 (optional). Try the command-line app

From the repo root (run `cd ..` if you're still in `ui-fx`):

```powershell
mvn -q package -DskipTests
java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar
```

When it asks for an interface, type `sim`. Press Enter to accept the suggested answers for the other
questions. When it's done, it writes `packet_analysis_log.txt` in the current folder. You can open that file
in the viewer with **File → Open Log** (Ctrl+O).

### Step 10 (optional). Turn on the Ask tab

This needs an LLM key. Follow [section 5](#5-setting-up-the-llm-ask-tab-and-evaluations), then restart the
viewer and load a demo scenario. Open **Ask**, type a question such as "Which host sent the most packets?" and
press **Send**.

### Step 11 (optional). Capture real traffic

This needs Npcap and admin rights. See [section 4](#4-capturing-real-traffic).

### Starting over

If the build acts strangely after you switch branches or pull new changes, run `mvn clean test` at the repo
root, then `mvn -q install -DskipTests`, then `mvn clean test` in `ui-fx`. This removes old build output
and builds everything fresh.

## 3. Everyday commands

| What you want | Where | Command |
|---|---|---|
| Run all core tests | repo root | `mvn -q test` |
| Run one test class | repo root | `mvn -q test -Dtest=ConfigTest` |
| Install the core for the viewer (after any core change) | repo root | `mvn -q install -DskipTests` |
| Build the command-line app | repo root | `mvn package` |
| Run the command-line app | repo root | `java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar` |
| Run the viewer's tests | `ui-fx` | `mvn -q test` |
| Run the viewer's tests and the coverage check | `ui-fx` | `mvn verify` |
| Start the viewer | `ui-fx` | `mvn javafx:run` |
| Start over after odd build errors | either | `mvn clean test` |

**The command-line app** asks a few questions when it starts: which network interface to use (a number, or
`sim` for Simulation Mode), how many seconds to capture (default 10), and which protocols to keep (default
`ALL`). With a real adapter, it also asks whether to generate some test traffic. Press Enter to accept a
suggestion. It writes what it sees to `packet_analysis_log.txt` in the current folder. You can open that file
in the viewer with **File → Open Log**.

**The coverage check.** `mvn verify` in `ui-fx` fails if any package has less than 90% line coverage. A few
files are left out on purpose because they are only screen layout: `PacketLogViewer`, `LlmSettingsDialog`,
`UserManualWindow` and everything in `view/`. You may also see JaCoCo errors about JDK classes during this run.
Those are normal.

**Git Bash users.** Git Bash doesn't always pick up the Windows PATH. Use `bash tools/mvn.sh <args>` in place
of `mvn`. It adds Maven and the JDK to the PATH first. The two install folders are written into the script,
so change `MAVEN_BIN` and `JDK_BIN` at its top to match your machine.

## 4. Capturing real traffic

You need Npcap and admin rights. The easy way to get both is this script, which asks Windows for admin rights
and then starts the viewer:

```powershell
cd ui-fx
.\run_admin.ps1
```

If it can't find `java` or `mvn`, it tells you which one and stops. Fix your PATH (step 1 above) and run it
again.

When you start a capture, the app suggests the adapter that is actually connected (it is up and has a normal
IPv4 address). The viewer shows it in green; the command-line app marks it `(connected)`. Loopback and
"WAN Miniport" adapters are never suggested.

If the adapter drops out partway through, you get a "Capture stopped early" message. The packets caught up to
that point are still loaded, but the log is incomplete.

## 5. Setting up the LLM (Ask tab and evaluations)

The Ask tab and the two evaluation programs need an LLM. Everything else works without one, and so do all the
unit tests. Tests never call a real LLM or the network.

### Quick setup with Groq (the default)

1. Sign in at <https://console.groq.com>, open **API Keys** and create a key. Copy it right away, because
   Groq only shows it once.
2. Save the key as a Windows user environment variable. Run this in your own PowerShell window and paste the
   key when asked, which keeps it out of your command history:
   ```powershell
   [Environment]::SetEnvironmentVariable('GROQ_API_KEY', (Read-Host 'Paste key'), 'User')
   ```
3. At the repo root, make your own settings file from the template:
   `Copy-Item llm.properties.example llm.properties`. Then make sure it contains:
   ```properties
   provider=GROQ
   model=openai/gpt-oss-120b
   api_key_env=GROQ_API_KEY
   ```
   The file names the variable that holds the key. Never put the key itself in a file. `llm.properties` is
   ignored by Git, but keep keys out of it anyway.
4. Close and reopen VS Code or your terminal so it sees the new variable.
5. Test it: start the viewer, open **Tools → LLM Settings…** and run the connection test. This makes one real
   call.

### How the settings work

- **Which file is read:** the file named in `NPS_LLM_CONFIG` if you set it, otherwise `llm.properties` in the
  current folder, otherwise the one in the folder above (the repo root, when you run from `ui-fx`). With no
  file at all, the defaults and environment variables are used.
- **Settings you can change:** `provider` (`GROQ`, `OPENAI`, `OPENROUTER`, `OPENAI_COMPATIBLE`, `ANTHROPIC` or
  `GEMINI`), `model`, `url` (needed for `OPENAI_COMPATIBLE`, such as a local Ollama), `api_key_env`,
  `timeout_seconds`, `max_attempts` (how many times to retry when the provider is busy) and `reasoning_effort`.
- **Environment variables win.** Any setting can also be set as an `NPS_LLM_*` variable (for example
  `NPS_LLM_MODEL`), and that beats the file. This is handy for a one-off run. It's also the usual reason a
  change in the settings dialog seems to do nothing; the dialog lists any variables that are overriding it.
- Saving in the settings dialog takes effect on the next question. You don't need to restart.

To see which key variables are set without printing the keys:

```powershell
[Environment]::GetEnvironmentVariables('User').Keys | Where-Object { $_ -match 'API_KEY|NPS_LLM' }
```

### More than one key, and backups

- **Several keys:** save each under its own name and list them: `api_key_env=GROQ_API_KEY,GROQ_API_KEY_2`.
  They are tried in order (after `NPS_LLM_API_KEY`, if that's set). Keep in mind that Groq counts its limits per
  organisation, so keys from the same organisation share one limit. Your limits are at
  <https://console.groq.com/settings/limits>.
- **Backup models:** add numbered `fallback.N.*` lines for another provider. When a key is rate-limited,
  overloaded or refused (HTTP 429, 503, 529, 401 or 403) even after retries, the app moves to the next key or
  backup and prints one `LLM: ... switching to ...` line. That line shows variable names, never keys.
- **A local backup with Ollama:** install [Ollama](https://ollama.com), run `ollama pull gpt-oss:20b` (a
  download of several GB), then add:
  ```properties
  fallback.1.provider=OPENAI_COMPATIBLE
  fallback.1.url=http://localhost:11434/v1/chat/completions
  fallback.1.model=gpt-oss:20b
  ```
  Ollama is also the only option that keeps packet data on your own machine. Every cloud provider sees the
  data you ask about.

### Free models (as reported on 2026-12-16)

These limits change often, so check your own account before you rely on them.

| Provider | Free models | Key variable | Reported free limit |
|---|---|---|---|
| Ollama (on your PC) | `gpt-oss:20b`, `llama3.1`, `qwen3` | none | none, but speed depends on your PC |
| Groq | `openai/gpt-oss-120b`, `openai/gpt-oss-20b`, `qwen/qwen3.8-27b` | `GROQ_API_KEY` | 100–1,000 requests a day, shared per organisation |
| Gemini (AI Studio) | Flash and Flash-Lite models | `GEMINI_API_KEY` | varies; free prompts may be used by Google |
| OpenRouter | models whose name ends in `:free` | `OPENROUTER_API_KEY` | 50 requests a day |

## 6. Running the evaluations

These programs make real LLM calls and use up your quota, so try a small run first. For results you plan to
report, use one model and no backups, so every row comes from the same model. Each evaluation folder has a
README with the details.

**Query accuracy (RQ1)**, from the repo root, in Git Bash:

```bash
bash tools/mvn.sh compile
java -cp target/classes core.eval.QueryAccuracyEvaluator . baseline   # or json, or json_repair
```

Results go to `eval/query-accuracy/results/`. See [eval/query-accuracy/README.md](eval/query-accuracy/README.md).

**Grounded answers (RQ2).** This is a small trial run: the arguments are the repo root, the number of
repetitions, how many cases to run and (optionally) the evidence mode, `end_to_end` or `oracle`. Each case
runs under conditions A, B, C and D (D adds at most one revision call).

```bash
bash tools/mvn.sh -q compile exec:java -Dexec.mainClass=core.eval.GroundedAnswerEvaluator -Dexec.args=". 1 4"
```

Results go to `eval/grounded-answer/results/`. See [eval/grounded-answer/README.md](eval/grounded-answer/README.md).

## 7. Working on the code

**The LLM-layer tasks** (`core.llm.*`, `core.eval.*`) are built one small task at a time from the specs in
`specs/`:

1. Open the task list in [specs/README.md](specs/README.md) and read the Handoff (the hand-over
   notes) of the last finished task.
2. Its "next task" rule tells you which task comes next. You don't need to choose.
3. Start a fresh session for each task, and read only the files that the task's spec lists under Context.
4. Write the spec's tests first and watch them fail, then write the code until they pass.
5. Run that task's tests first, then the full suite once. The total should not drop below the last Handoff's
   count.
6. Mark the task with `tools/spec-status.sh <TASK_ID> DONE` (or `IN_PROGRESS`/`BLOCKED`), then fill in its
   Handoff. The next person reads the Handoff, not your chat history.

A few rules hold everywhere: don't add or upgrade dependencies; never build SQL by joining strings with user
or LLM text (use `PreparedStatement` parameters); treat anything that comes from a packet (paths, DNS names,
`Info`) as untrusted.

**The viewer (`ui-fx`):**

- Put logic in `presenter/`. That's plain Java with unit tests, and the coverage check covers it. Keep
  `PacketLogViewer` and `view/` thin.
- All messages for the user come from `presenter/UserMessages`. Never show a raw error message or stack trace.
  How messages, errors and progress should look is in `specs/T13b-ui-polish.md`.
- Animations go through `ViewFormat.motionMillis(...)` so that **View → Animations** can turn them off.
  Nothing important may appear only inside an animation.
- Some core services quietly swallow LLM and database errors, so don't trust a plain "success" from them.
  `specs/T13-ui-ask-panel.md` explains the workaround.

**The log format is shared by both projects.** `core/formatter/TabRowPacketFormatter` writes the log and
`ui-fx/processor/TableLogProcessor` reads it. If you change one, change the other in the same commit, and
keep the reader working with older logs. Protocol filter names must be `HTTP`, `DNS`, `TLS`, `TCP` or `UDP`.

Log files such as `packet_analysis_log.txt` get very large. Look at them with `head` or `grep`; don't open
them whole.

## 8. When something goes wrong

| What you see | What to do |
|---|---|
| The viewer build says the core artifact was "not found" | Run `mvn -q install -DskipTests` at the repo root first (step 5). |
| `java` or `mvn` "not recognized" | This window has an old PATH. Open a new one or run the PATH line from step 3. |
| "Unresolved compilation problems" | VS Code's own compiler wrote into `target/`. Run `mvn clean test`. |
| SLF4J or SQLite warnings, JaCoCo errors about JDK classes | Normal. Look for `FAILURE`/`ERROR` lines or `BUILD SUCCESS` instead. |
| A key variable is empty in Git Bash | It was set after that window opened. Open a new one, or for one command: `$env:NPS_LLM_API_KEY=[Environment]::GetEnvironmentVariable('NPS_LLM_API_KEY','User')` in PowerShell. |
| "No API key" | None of the listed key variables is visible. Redo steps 4 and 5 of the Groq setup. |
| HTTP 401 or 403 | The key is wrong or has been revoked. Make a new one. |
| Every request fails with HTTP 429 | You've used up your quota. Wait for it to reset, or add a backup model. |
| You saved new LLM settings, but nothing changed | An `NPS_LLM_*` variable is overriding the file. The settings dialog lists them. |
| No network interfaces show up | Npcap isn't installed, or you're not running as admin. Use Simulation Mode, or `run_admin.ps1`. |
| "Capture stopped early" | The adapter dropped out. Check that it's connected and turned on, then capture again. |
| `run_admin.ps1` says java/mvn not found | Install them and add them to your PATH, then run it again. |
| An evaluation run comes back almost all "rejected" | This may be a known issue. Read the Handoff in `specs/T08-*` or `specs/T12-*` before you report a new bug. |

## 9. Further reading

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): architecture, design and the data model.
- [docs/USER_MANUAL.md](docs/USER_MANUAL.md): every feature from the user's side (also in the viewer under
  **Help → User Manual**, or F1).
- [ui-fx/README.md](ui-fx/README.md): the viewer's features, known limits and roadmap.
- [specs/README.md](specs/README.md): the LLM-layer task list, the session rules and the global rules.
- [CLAUDE.md](CLAUDE.md): the short version of this guide for Claude Code sessions.

## 10. Network monitor and ISP evidence report (Tools menu)

A lightweight monitor that tells local (Wi-Fi/LAN) faults apart from ISP faults and writes a Markdown evidence
report for your ISP. It needs no Administrator rights, no Npcap and no LLM (task T26).

1. Optional: `copy monitor.properties.example monitor.properties` (repo root; git-ignored). Set
   `subscribed_down_mbps` / `subscribed_up_mbps` to your plan, and optionally `regional_target` (your ISP's DNS
   server or a national IXP host). The defaults work without any file.
2. Start the viewer (`mvn javafx:run` in `ui-fx`), then open **Tools → Network Monitor…** and press **Start**.
   - Every 60 s it pings the gateway and 1.1.1.1 / 8.8.8.8 / 9.9.9.9, makes a TCP connect, does DNS lookups
     (1.1.1.1, 8.8.8.8 and your system resolver) and one HTTPS request.
   - Closing the window keeps monitoring; exiting the viewer stops it.
3. The verdict line shows where an open problem is:
   - **Local network**: the gateway is lost, slow or jittery.
   - **ISP (WAN)**: the gateway is healthy but external targets fail.
   - **DNS**: only a resolver fails.

   When an ISP event starts, a traceroute plus 10 pings per hop is saved (at most once per target every 15 min).
4. **Run speed test** (manual only) downloads 25 MB and uploads 10 MB from speed.cloudflare.com, and measures latency
   under load.
5. **Generate ISP report** (last 24 h / 7 d / 30 d) writes `~/.netpacksys/reports/isp-report-<from>_to_<to>.md`. It
   holds:
   - an SLA summary: downtime, availability, loss, average/p95/peak latency, and speed against your plan;
   - an exact-timestamp timeline;
   - hop-by-hop path tables;
   - gateway health during each ISP event, the proof that the local network was fine.

Data lives in `~/.netpacksys/monitor.db` (SQLite). Rows older than `retention_days` (30) are deleted automatically.
