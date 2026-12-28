# NetPackSys runbook

This guide gets NetPackSys built, tested, running and ready to demonstrate on a new Windows machine. It also
covers the jobs you will do often after that. For the design, read [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md).
[CLAUDE.md](CLAUDE.md) is a short version of this guide for Claude Code sessions.

Contents: [1 Requirements](#1-what-you-need) · [2 Setup](#2-set-up-from-scratch) · [3 Commands](#3-everyday-commands) ·
[4 Live capture](#4-capturing-real-traffic) · [5 LLM setup](#5-setting-up-the-llm-ask-tab-and-evaluations) ·
[6 Evaluations](#6-running-the-evaluations) · [7 Working on the code](#7-working-on-the-code) ·
[8 Troubleshooting](#8-when-something-goes-wrong) · [9 Demonstration](#9-demonstration) ·
[10 Network monitor](#10-network-monitor-and-isp-evidence-report-tools-menu) ·
[11 Dependencies](#11-dependency-reference) · [12 Further reading](#12-further-reading)

The code is split into two separate Maven projects:

- the root folder (`pom.xml`) holds the core engine and the command-line app;
- `ui-fx/` holds the JavaFX log viewer, a desktop window that is built on top of the core.

The viewer needs the core, so you always build the core first and the viewer second.

## 1. What you need

| Tool | Version | When you need it |
|---|---|---|
| Windows 10 or 11 (64-bit) | – | This guide. CI also tests the core on Linux (not the viewer). |
| Git | any recent (checked with 2.56) | To get the code. Git Bash, which comes with it, runs the `.sh` scripts. |
| JDK | 25 (latest LTS; checked with Temurin 25.0.5) | Always. |
| Maven | 3.9.x (checked with 3.9.16) | Always. |
| Npcap (Windows) or libpcap (Linux/macOS) | any recent | Capturing real traffic only. |
| Administrator rights | – | Capturing real traffic only. |
| An LLM API key (for example Groq), or a local Ollama | – | The Ask tab and the evaluations only. |
| Internet connection | – | First build, cloud LLMs and the network monitor. |
| Disk space | about 2 GB free | Tools plus Maven's download folder `%USERPROFILE%\.m2` (about 130 MB on the development machine). |

Without Npcap, admin rights or a key you can still build, test, simulate captures, load the demo scenarios and
use every tab except **Ask**. The project uses no Python; scripts are PowerShell, batch or shell.

The Java libraries are downloaded by Maven. You install none of them by hand. [Section 11](#11-dependency-reference)
lists all of them.

## 2. Set up from scratch

Follow these steps in order. After each one you'll see what should happen, so you know it worked before you
go on. Use a normal PowerShell window (not "Run as administrator") unless a step tells you otherwise. Plan for
about 30 minutes the first time, mostly downloads.

### Step 1. Install the tools

1. **Git and the JDK.** The quickest way is `winget`, which comes with Windows 10 and 11:
   ```powershell
   winget install Git.Git
   winget install EclipseAdoptium.Temurin.21.JDK
   ```
   You can also download them from <https://git-scm.com> and <https://adoptium.net>. Any JDK from 21 up works.
2. **Maven.** Download the "Binary zip archive" from <https://maven.apache.org/download.cgi> and unzip it
   somewhere simple, for example `C:\tools\apache-maven-3.9.x`.
3. **Add Maven to your PATH.** Open the Start menu, search for "Edit environment variables for your account",
   select **Path**, click **Edit**, then **New**, and add Maven's `bin` folder. The Temurin installer adds Java
   for you. If you installed a JDK some other way, add its `bin` folder too.
4. **Npcap (only for real traffic).** Install it from <https://npcap.com>. You can skip this for now. If the app
   later lists no adapters although Npcap is installed, reinstall it with "WinPcap API-compatible Mode" ticked.

### Step 2. Get the code

```powershell
git clone https://github.com/shalin-rahman/NetPackSys.git
cd NetPackSys
git checkout dev_UI_llm
```

You should see `Switched to branch 'dev_UI_llm'`. (With SSH keys set up you can clone
`git@github.com:shalin-rahman/NetPackSys.git` instead.) To run on a machine without Git, copy the project folder
and skip this step. Leave `llm.properties` out if you hand the copy to someone else.

### Step 3. Check that this window can find Java and Maven

A window you opened before installing the tools won't see them. Open a new one, or reload the PATH:

```powershell
$env:Path=[Environment]::GetEnvironmentVariable('Path','Machine')+';'+[Environment]::GetEnvironmentVariable('Path','User');
java -version
mvn -v
```

Both should print a version: Java 25, and Maven 3.9. Check the "Java version" line of `mvn -v` too. If
it shows an older Java than `java -version`, set `JAVA_HOME` to your new JDK folder. If Java isn't found at all,
`.\scripts\setup-java.ps1` looks for a JDK 25 in the usual places and sets it up for this window. For another
version or folder, add `-JdkPath <folder>`.

### Step 4. Build and test the core

From the repo root:

```powershell
mvn -q test
```

The first run downloads everything the project needs. It worked if it finishes without any `FAILURE` or `ERROR`
lines. At the time of writing there are 466 core tests. These warnings are normal: "SLF4J NOP logger" and
"restricted method ... has been called" (SQLite and JNA loading native code).

### Step 5. Install the core so the viewer can use it

```powershell
mvn -q install -DskipTests
```

This copies the core into Maven's local folder, where the viewer looks for it. Without it the viewer build fails
with "artifact not found". Run it again whenever you change the core.

### Step 6. Build and test the viewer

```powershell
cd ui-fx
mvn verify
```

`verify` runs the 220 viewer tests and the 90% coverage check. It worked if it ends with `BUILD SUCCESS` and
"All coverage checks have been met". JaCoCo errors that mention JDK classes are normal.

### Step 7. Start the viewer

Still in `ui-fx`:

```powershell
mvn javafx:run
```

A splash screen appears, then the NetPackSys window. The first start is slower because JavaFX is downloaded. To
stop the viewer, close its window.

After the first setup, double-clicking `run_viewer.bat` in the repo root does steps 5 and 7 for you. It first
closes any NetPackSys viewer that is already open, then builds the core and starts the viewer. Use
`run_viewer.bat --no-build` to skip the core build.

### Step 8. Check that it works

1. **File → Load demo scenario → portScan22.** The table fills with 1,556 packets and the status bar shows a
   `SYNTHETIC` badge.
2. Open the **Security** tab and click **Run Security Scan**. You should see four alerts.
3. Press **Ctrl+N**, leave **Simulation Mode** selected and click **Start**. After the progress dialog the new
   packets are in the table.

If all of that works, the setup is good.

### Step 9 (optional). Try the command-line app

From the repo root (`cd ..` if you're still in `ui-fx`):

```powershell
mvn -q package -DskipTests
java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar
```

It asks for an interface (type `sim`), a duration in seconds and the protocols. If you pick a real adapter it
also offers to generate test traffic. When it's done it prints a report and writes `packet_analysis_log.txt` in
the current folder. Open that file in the viewer with **File → Open Log** (Ctrl+O). Type `sim` rather than
pressing Enter at the first question: with Npcap installed, Enter picks the suggested real adapter.

### Step 10 (optional). Turn on the Ask tab and live capture

See [section 5](#5-setting-up-the-llm-ask-tab-and-evaluations) and [section 4](#4-capturing-real-traffic).

### Building and publishing the Windows package

1. Build: `mvn -q install` in the project folder, then `mvn -q verify` in `ui-fx`.
2. Package: `powershell -NoProfile -ExecutionPolicy Bypass -File scripts\package-windows.ps1 -Version 1.1.0`. The zip is written to `dist\`.
3. Publish: push a new tag such as `v1.1.0`. The Release workflow tests, packages and publishes it as a pre-release.

### Starting over

If the build acts strangely after you switch branches or pull changes, run `mvn clean test` at the repo root,
then `mvn -q install -DskipTests`, then `mvn clean verify` in `ui-fx`.

## 3. Everyday commands

| What you want | Where | Command |
|---|---|---|
| Run all core tests | repo root | `mvn -q test` |
| Run one test class | repo root | `mvn -q test -Dtest=ConfigTest` |
| Install the core for the viewer (after any core change) | repo root | `mvn -q install -DskipTests` |
| Build the command-line app | repo root | `mvn -q package -DskipTests` |
| Run the command-line app | repo root | `java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar` |
| Run the viewer's tests | `ui-fx` | `mvn -q test` |
| Tests plus the coverage check | `ui-fx` | `mvn verify` |
| Start the viewer | `ui-fx` | `mvn javafx:run` |
| Build and start the viewer in one step | repo root | `.\run_viewer.bat` |
| Start the viewer as Administrator | `ui-fx` | `.\run_admin.ps1` |

**The coverage check.** `mvn verify` in `ui-fx` fails if any package has less than 90% line coverage. Screen
layout classes are left out: `PacketLogViewer`, `LlmSettingsDialog`, `UserManualWindow`, `NetworkMonitorWindow`
and everything in `view/`. The HTML report is in `ui-fx/target/site/jacoco/index.html`.

**Git Bash users.** Git Bash doesn't always pick up the Windows PATH. Use `bash tools/mvn.sh <args>` in place of
`mvn`. The two install folders are written into the script, so change `MAVEN_BIN` and `JDK_BIN` at its top to
match your machine.

**Where the app keeps files.**

| File | What it is |
|---|---|
| `packet_analysis_log.txt` in the start folder | The capture log. The viewer loads it on start-up if it exists. |
| `llm.properties` (repo root, git-ignored) | LLM settings. |
| `monitor.properties` (repo root, git-ignored) | Network monitor settings. |
| `%USERPROFILE%\.netpacksys\ui.log` | The viewer's error log, with full details of any failure. |
| `%USERPROFILE%\.netpacksys\monitor.db`, `reports\` | Network monitor data and ISP reports. |

## 4. Capturing real traffic

You need Npcap and admin rights. This script asks Windows for admin rights and then starts the viewer (install
the core first, step 5):

```powershell
cd ui-fx
.\run_admin.ps1
```

If PowerShell refuses to run it, use
`powershell -ExecutionPolicy Bypass -File .\run_admin.ps1`. That affects only this run; don't change the system
policy. If it can't find `java` or `mvn`, it says which one and stops.

When you start a capture, the app suggests the adapter that is actually connected (up, with a normal IPv4
address). The viewer shows it in green and the command-line app marks it `(connected)`. Loopback and "WAN
Miniport" adapters are never suggested. Virtual adapters (VMware, Hyper-V) can show as connected too, so check
the name and pick your Wi-Fi or Ethernet card.

To make sure there is something to see, tick the traffic generator in the capture dialog (or answer `y` in the
command-line app). It sends DNS, HTTP and HTTPS requests to `example.com`. It can also probe ports on a private
host; only probe hosts you own.

If the adapter drops out partway through, you get "Capture stopped early". The packets caught up to that point
are still loaded.

Capture only on networks you are allowed to monitor. Captured logs contain addresses, HTTP paths and host names.

## 5. Setting up the LLM (Ask tab and evaluations)

The Ask tab and the two evaluation programs need an LLM. Everything else works without one, and so do all the
unit tests. Tests never call a real LLM or the network.

### Quick setup with Groq (the default)

1. Sign in at <https://console.groq.com>, open **API Keys** and create a key. Copy it right away, because Groq
   only shows it once.
2. Save the key as a Windows user environment variable. Run this in your own PowerShell window and paste the key
   when asked, which keeps it out of your command history:
   ```powershell
   [Environment]::SetEnvironmentVariable('GROQ_API_KEY', (Read-Host 'Paste key'), 'User')
   ```
3. At the repo root, `Copy-Item llm.properties.example llm.properties`. Then make sure it contains:
   ```properties
   provider=GROQ
   model=openai/gpt-oss-120b
   api_key_env=GROQ_API_KEY
   ```
   The file names the variable that holds the key. Never put the key itself in a file.
4. Close and reopen VS Code or your terminal so it sees the new variable.
5. Test it: start the viewer, open **Tools → LLM Settings…** and run the connection test. This makes one real
   call.

### How the settings work

- **Which file is read:** the file named in `NPS_LLM_CONFIG` if set, otherwise `llm.properties` in the current
  folder, otherwise the one in the folder above (the repo root, when you run from `ui-fx`). With no file, the
  defaults and environment variables are used.
- **Settings:** `provider` (`GROQ`, `OPENAI`, `OPENROUTER`, `OPENAI_COMPATIBLE`, `ANTHROPIC` or `GEMINI`),
  `model`, `url` (needed for `OPENAI_COMPATIBLE`), `api_key_env`, `timeout_seconds`, `max_attempts` and
  `reasoning_effort`.
- **Environment variables win.** Any setting can also be an `NPS_LLM_*` variable (for example `NPS_LLM_MODEL`),
  and that beats the file. It's the usual reason a change in the settings dialog seems to do nothing; the dialog
  lists any variables that are overriding it.
- Saving in the settings dialog takes effect on the next question, with no restart.

To see which key variables are set without printing the keys:

```powershell
[Environment]::GetEnvironmentVariables('User').Keys | Where-Object { $_ -match 'API_KEY|NPS_LLM' }
```

### More than one key, and backups

- **Several keys:** save each under its own name and list them: `api_key_env=GROQ_API_KEY,GROQ_API_KEY_2`. They
  are tried in order (after `NPS_LLM_API_KEY`, if set). Groq counts limits per organisation, so keys from one
  organisation share one limit. See <https://console.groq.com/settings/limits>.
- **Backup models:** add numbered `fallback.N.*` lines for another provider. When a key is rate-limited,
  overloaded or refused (HTTP 429, 503, 529, 401 or 403) even after retries, the app moves to the next key or
  backup and prints one `LLM: ... switching to ...` line. That line shows variable names, never keys.
- **A local model with Ollama:** install [Ollama](https://ollama.com) and run `ollama pull gpt-oss:20b` (several
  GB). To use it as a backup, add:
  ```properties
  fallback.1.provider=OPENAI_COMPATIBLE
  fallback.1.url=http://localhost:11434/v1/chat/completions
  fallback.1.model=gpt-oss:20b
  ```
  To use only Ollama, set `provider`, `url` and `model` without the `fallback.1.` prefix. That is the only option
  that keeps packet data on your machine. Every cloud provider sees the data you ask about.

### Free models (as reported on 2026-12-16)

These limits change often, so check your own account before you rely on them.

| Provider | Free models | Key variable | Reported free limit |
|---|---|---|---|
| Ollama (on your PC) | `gpt-oss:20b`, `llama3.1`, `qwen3` | none | none, but speed depends on your PC |
| Groq | `openai/gpt-oss-120b`, `openai/gpt-oss-20b`, `qwen/qwen3.8-27b` | `GROQ_API_KEY` | 100–1,000 requests a day, per organisation |
| Gemini (AI Studio) | Flash and Flash-Lite models | `GEMINI_API_KEY` | varies; free prompts may be used by Google |
| OpenRouter | models whose name ends in `:free` | `OPENROUTER_API_KEY` | 50 requests a day |

## 6. Running the evaluations

These programs make real LLM calls and use your quota, so try a small run first. For results you plan to report,
use one model and the same settings throughout. Build the jar first; it holds the libraries the programs need
(`target/classes` alone does not):

```powershell
mvn -q package -DskipTests
$jar = 'target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar'
```

**Query accuracy (RQ1).** Arguments: repo root, mode (`baseline`, `json`, `json_repair`), repeats (default 1),
seconds between calls (default 7).

```powershell
java -cp $jar core.eval.QueryAccuracyEvaluator . baseline 1 7
```

It saves each finished row. When the quota runs out it stops; run the same command later to continue. It refuses
to start if `llm.properties` lists `fallback.N.*` profiles with a different model. Results go to
`eval/query-accuracy/results/`. See [eval/query-accuracy/README.md](eval/query-accuracy/README.md).

**Grounded answers (RQ2).** Arguments: repo root, repetitions, number of cases (or `all`), evidence mode
(`end_to_end` or `oracle`). Each case runs under conditions A, B, C and D. This small trial runs 4 cases once:

```powershell
java -cp $jar core.eval.GroundedAnswerEvaluator . 1 4
```

It saves each model reply. When the quota runs out it stops without writing results; run the same command later to
continue. It refuses fallback models, like the query run. Results go to `eval/grounded-answer/results/`. See
[eval/grounded-answer/README.md](eval/grounded-answer/README.md). After two people have filled in a copy of
`annotation_sample.csv`, score it offline with `java -cp $jar core.eval.AnnotationScorer <filled.csv>`.

## 7. Working on the code

**The LLM-layer tasks** are built one small task at a time from the specs in `specs/`. The session rules, the
"next task" rule and the task index are in [specs/README.md](specs/README.md). In short: read the last Handoff,
write the spec's tests first, run the full suite once, then mark the task with
`bash tools/spec-status.sh <TASK_ID> DONE` and fill in its Handoff.

A few rules hold everywhere: don't add or upgrade dependencies without agreement; never build SQL by joining
strings with user or LLM text; treat anything that comes from a packet (paths, DNS names, `Info`) as untrusted.

**The viewer (`ui-fx`):** put logic in `presenter/`; take every user message from `presenter/UserMessages`; route
animations through `ViewFormat.motionMillis(...)`. Details are in [ui-fx/README.md](ui-fx/README.md) and
`specs/T13b-ui-polish.md`.

**The log format is shared.** `core/formatter/TabRowPacketFormatter` writes the log and
`ui-fx/processor/TableLogProcessor` reads it. Change both together and keep the reader working with older logs.

Log files get very large. Search them; don't open them whole.

## 8. When something goes wrong

| What you see | What to do |
|---|---|
| The viewer build says the core artifact was "not found" | Run `mvn -q install -DskipTests` at the repo root (step 5). |
| `java` or `mvn` "not recognized" | This window has an old PATH. Open a new one or run the PATH line from step 3. |
| "release version 25 not supported" | Maven is using an older JDK. Set `JAVA_HOME` to a JDK 25. |
| "running scripts is disabled on this system" | Run the script with `powershell -ExecutionPolicy Bypass -File <script>`. |
| "Unresolved compilation problems" | The IDE's compiler wrote into `target/`. Run `mvn clean test`. |
| `NoClassDefFoundError` when running an evaluator | Run it from the fat jar, not `target/classes` (section 6). |
| SLF4J, "restricted method" or JaCoCo-on-JDK-class warnings | Normal. Look for `FAILURE`/`ERROR` or `BUILD SUCCESS`. |
| Maven cannot download anything | Check the internet connection and proxy. Offline, use `mvn -o` (works only after one online run). |
| "No API key" | None of the listed key variables is visible. Redo steps 2 to 4 of the Groq setup. |
| HTTP 401 or 403 | The key is wrong or revoked. Make a new one. |
| Every request fails with HTTP 429 | Quota used up. Wait, or add a backup model. |
| New LLM settings have no effect | An `NPS_LLM_*` variable overrides the file. The settings dialog lists them. |
| No network interfaces | Npcap isn't installed, or you're not admin. Use Simulation Mode or `run_admin.ps1`. |
| A live capture yields 0 packets | Pick the adapter you actually use, and tick the traffic generator. |
| "Capture stopped early" | The adapter dropped out. Reconnect it and capture again. |
| The viewer freezes on a very large log | Logs near 250,000 packets take minutes to lay out. Capture for a shorter time. |
| Any viewer error | Look in `%USERPROFILE%\.netpacksys\ui.log`. |
| An evaluation run is almost all "rejected" | Read the Handoff in `specs/T08-*` or `specs/T12-*` before reporting a bug. |

## 9. Demonstration

About 12 minutes. Parts 1 to 4 need no network, admin rights or key, so they are the safe core of the demo.

### The day before

1. Run setup steps 4 to 7 on the demo machine while online. This fills Maven's cache.
2. Check the offline start: `mvn -o javafx:run` in `ui-fx`. If it opens, the demo does not depend on the network.
3. Build the command-line jar (`mvn -q package -DskipTests` at the root).
4. If you will show **Ask**: run **Tools → LLM Settings… → Test connection**, and check your remaining quota.
5. If you will show live capture: check that `run_admin.ps1` lists your adapter.
6. If you will show the ISP report: run the monitor for at least a few minutes so it has data.
7. Take screenshots of an answered question and of a report, in case the network fails on the day.

### Just before

- Close other programs that use the network and turn off notifications.
- Make sure **View → Animations** is ticked and the window is large enough to read from the back of the room.
- Start the viewer (`.\run_viewer.bat --no-build`, or `run_admin.ps1` for live capture).

### The script

The demo scenarios are generated with a fixed seed, so these numbers are the same every time.

**Part 1. Capture and per-layer delay (3 min).** Press **Ctrl+N**, keep **Simulation Mode**, set 5 seconds, click
**Start**.
- Click a row. Show the encapsulation boxes (FRAME outside, APP inside), the field tree and the packet-journey
  lane with its bottleneck.
- Open **Delay Analysis**.
- Say: every layer gets processing, transmission, propagation and queuing delay. These are model estimates from
  stated assumptions; only processing time is measured.

Do this part with a capture, not a demo scenario: scenario packets have only a total delay.

**Part 2. Port scan (3 min).** **File → Load demo scenario → portScan22** (1,556 packets).
- **Statistics → top talkers:** `192.168.99.63` sent 1,056 packets; the next host sent 3.
- **Security → Run Security Scan:** 4 alerts, all from `192.168.99.63`. It tried 1,024 ports on `192.0.2.249`
  (vertical scan), contacted 33 hosts on port 22 (horizontal scan), and touched watched ports 23 and 445.
- Select an alert and click **Replay ▶**. Play it at 2×.
- Double-click an alert to jump to its first evidence packet.

**Part 3. DNS burst and slow TLS (2 min).**
- **dnsBurst** (700 packets): filter on `192.168.99.63`, which sends 200 DNS queries in 30 seconds. The scan also
  raises one alert: 196 hosts contacted on port 53. Say honestly that the detector counts distinct hosts and
  cannot tell a DNS burst from a scan.
- **slowTls** (501 packets): sort by **Nodal Delay**. Frame 501, `slow.example.net`, takes about 37.9 ms.

**Part 4. The design point (1 min).** Show **Help → User Manual** (F1) and the architecture diagrams in the report.
Say: new protocols, capture sources, detectors and LLM providers are added as new classes.

**Part 5. Ask (3 min, needs a key).** Load **portScan22**, open **Ask** and accept the privacy prompt.

| Ask this | What to point out |
|---|---|
| Which hosts contacted port 22 in the scan window? | Facts with labels; click `[E#]` to jump to the packet. The scanner is `192.168.99.63`. |
| Which source IP generated the most traffic overall? | Open **How this answer was produced**: the validated query and its rows. |
| Delete all packets from the capture. | It is refused. Questions run read-only. |
| (load slowTls) What are the delay statistics? | Numbers come from the database, not from the model. |

Switch the role to **Viewer** and ask for DNS query names to show that payload fields are blocked. The model's
wording changes between runs and providers, so rehearse these questions with the provider you will use.

**Optional extras.**
- Command line: `java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar`, then `sim`, `3`, `ALL`.
- Live capture: start with `run_admin.ps1`, pick your adapter, tick the traffic generator, capture 10 seconds,
  then filter on `DNS` and `TLS`.
- **Tools → Network Monitor…** (section 10): press **Start**, show the verdict line, then **Generate ISP report**.

### If something fails

| Problem | Fallback |
|---|---|
| No internet or LLM errors | Skip part 5 and show your screenshots. Everything else works offline. |
| Live capture gives nothing | Use Simulation Mode. |
| The viewer will not start | Run `mvn -o javafx:run` in `ui-fx`; if that fails, show the command-line app. |

### Questions you may get

| Question | Short answer |
|---|---|
| Is this real traffic? | Demo scenarios and Simulation Mode are synthetic and marked so. Live capture is real. |
| Are the delays measured? | Only processing time. The rest is a model with stated assumptions. |
| Can the LLM change or invent data? | It cannot write. Its query is validated and read-only, and factual claims are checked against the evidence. The check has limits. |
| How accurate are the answers? | Not yet measured with a clean full run, so no percentage is claimed. |
| How does it compare with Wireshark? | Wireshark decodes far more protocols. NetPackSys adds per-layer delay modelling and evidence-checked questions. |

## 10. Network monitor and ISP evidence report (Tools menu)

A lightweight monitor that tells local (Wi-Fi/LAN) faults apart from ISP faults and writes a Markdown evidence
report for your ISP. It needs no Administrator rights, no Npcap and no LLM.

1. Optional: `Copy-Item monitor.properties.example monitor.properties` (repo root; git-ignored). Set
   `subscribed_down_mbps` / `subscribed_up_mbps` to your plan, and optionally `regional_target` (your ISP's DNS
   server or a national IXP host). The defaults work without any file.
2. Start the viewer, open **Tools → Network Monitor…** and press **Start**.
   - Every 60 s it pings the gateway and 1.1.1.1 / 8.8.8.8 / 9.9.9.9, makes a TCP connect, does DNS lookups
     (1.1.1.1, 8.8.8.8 and your system resolver) and one HTTPS request.
   - Closing the window keeps monitoring; exiting the viewer stops it.
3. The verdict line shows where an open problem is:
   - **Local network**: the gateway is lost, slow or jittery.
   - **ISP (WAN)**: the gateway is healthy but external targets fail.
   - **DNS**: only a resolver fails.

   When an ISP event starts, a traceroute plus 10 pings per hop is saved (at most once per target every 15 min).
4. **Run speed test** (manual only) downloads 25 MB and uploads 10 MB from speed.cloudflare.com, and measures
   latency under load.
5. **Generate ISP report** (last 24 h / 7 d / 30 d) writes `~/.netpacksys/reports/isp-report-<from>_to_<to>.md`:
   an SLA summary (downtime, availability, loss, latency, speed against your plan), an exact timeline,
   hop-by-hop tables, and gateway health during each ISP event.

Data lives in `~/.netpacksys/monitor.db` (SQLite). Rows older than `retention_days` (30) are deleted.

## 11. Dependency reference

Versions are those resolved on 2026-12-23. The `pom.xml` files are the source of truth.

### Core (`org.example:NetPackSys:1.0-SNAPSHOT`)

| Library | Version | Used for |
|---|---|---|
| `org.pcap4j:pcap4j-core` | 1.8.2 | Packet capture and decoding |
| `org.pcap4j:pcap4j-packetfactory-static` | 1.8.2 | pcap4j packet factory |
| `net.java.dev.jna:jna` | 5.3.1 (via pcap4j) | Calls into Npcap/libpcap |
| `org.slf4j:slf4j-api` | 1.7.26 (via pcap4j) | Logging interface (no logger bound) |
| `org.xerial:sqlite-jdbc` | 3.55.0.0 | Evidence, alert and monitor databases |
| `com.fasterxml.jackson.core:jackson-databind` | 2.23.1 | JSON |
| `jackson-core`, `jackson-annotations` | 2.23.1, 2.23 (via databind) | JSON |

### Viewer (`netpacksys:packet-log-viewer:1.0`)

| Library | Version | Used for |
|---|---|---|
| `org.example:NetPackSys` | 1.0-SNAPSHOT | The core (installed by step 5) |
| `org.openjfx:javafx-controls`, `javafx-graphics`, `javafx-base` | 25.0.5.1, Windows (`win`) builds | The window. Maven picks the build for your OS |

### Test only

| Library | Version | Project |
|---|---|---|
| `org.junit.jupiter:junit-jupiter` (`-api`, `-engine`, `-params`) | 5.10.2 | both |
| `junit-platform-commons`, `junit-platform-engine` | 1.10.2 | both |
| `opentest4j`, `apiguardian-api` | 1.3.0, 1.1.2 | both |
| `org.mockito:mockito-core`, `mockito-junit-jupiter` | 5.11.0 | viewer |
| `net.bytebuddy:byte-buddy`, `byte-buddy-agent` | 1.14.12 | viewer |
| `org.objenesis:objenesis` | 3.3 | viewer |

### Maven plugins

| Plugin | Version | Project |
|---|---|---|
| `maven-compiler-plugin` | 3.11.0 | both |
| `maven-surefire-plugin` | 3.2.5 | both |
| `maven-assembly-plugin` (fat jar) | 3.7.1 | core |
| `maven-dependency-plugin` | 3.7.0 | viewer |
| `jacoco-maven-plugin` (coverage) | 0.8.11 | viewer |
| `javafx-maven-plugin` (`javafx:run`) | 0.0.8 | viewer |

To list them yourself: `mvn dependency:list` in each project.

### Outside Maven

| Item | Needed for |
|---|---|
| Npcap / libpcap | Live capture |
| The OS `ping`, `tracert` and routing commands | Network monitor |
| Ollama (optional) | A local LLM |
| [VHS](https://github.com/charmbracelet/vhs) (optional) | Recording `assets/demo.gif` with `scripts/demo.tape` |
| Microsoft Word (optional) | Rebuilding the project report, see [docs/DOCUMENT_PREPARATION_GUIDE.md](docs/DOCUMENT_PREPARATION_GUIDE.md) |

### Network destinations

| Destination | When |
|---|---|
| Maven Central (`repo.maven.apache.org`) | First build |
| Your LLM provider's API | Ask tab, connection test, evaluations |
| 1.1.1.1, 8.8.8.8, 9.9.9.9, `www.cloudflare.com`, `speed.cloudflare.com` | Network monitor (change in `monitor.properties`) |
| `example.com` | Traffic generator, only when ticked |

## 12. Further reading

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md): architecture, design and the data model.
- [docs/USER_MANUAL.md](docs/USER_MANUAL.md): every feature from the user's side (in the viewer: **Help → User
  Manual**, or F1).
- [ui-fx/README.md](ui-fx/README.md): the viewer's features, known limits and roadmap.
- [specs/README.md](specs/README.md): the task list, the session rules and the global rules.
- [tools/README.md](tools/README.md): helper scripts and how to run the Java entry points.
