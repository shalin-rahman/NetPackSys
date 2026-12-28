# NetPackSys User Manual

This manual covers everything NetPackSys can do today and what is coming next.
Each feature carries a status tag:

- [Available]: works in the current build.
- [In progress]: usable, but still being finished.
- [Planned]: specified and scheduled, not built yet.

You can read this manual inside the viewer: choose Help > User Manual or press F1.

## 1. What NetPackSys does

NetPackSys is a network packet analyzer and small investigation tool. It:

- captures packets from a network card, or generates realistic simulated traffic when no capture is possible;
- decodes each packet layer by layer: frame, Ethernet link, IP, TCP/UDP, and HTTP, DNS or TLS;
- estimates each packet's nodal delay (processing, transmission, propagation, queuing);
- writes everything to a readable text log and to a SQLite evidence store;
- shows the log in a desktop viewer with packet, statistics, delay, security and question tabs;
- flags port scans and traffic to suspicious ports;
- answers plain-English questions about a capture, with every claim checked against the packets that should support it;
- loads four built-in demo scenarios, and can replay an alert's evidence as an animation;
- measures your internet connection over time and writes an evidence report for your provider (Network Monitor, section 12).

There are two programs:

- The Packet Log Viewer (desktop window, JavaFX). Most users only need this one.
- The command-line analyzer (text prompts in a terminal).

Everything except the Ask tab and the connection test works with no language model and no internet.

## 2. Feature status at a glance

Capture and decoding
- [Available] Live capture on any network interface (needs Administrator rights and Npcap).
- [Available] Simulation Mode: synthetic traffic, no special rights needed.
- [Available] Duration and protocol filter (HTTP, DNS, TLS, TCP, UDP or ALL).
- [Available] Layer decoding: frame, Ethernet/VLAN, IPv4, TCP/UDP, HTTP (with Host), DNS, TLS (SNI).
- [Available] Per-packet delay model with a total nodal delay.
- [Available] Capture failures shown as a short message instead of a silent empty capture.
- [Available] Optional traffic generator that creates small, harmless live traffic during a capture.

Viewer
- [Available] Packets tab: sortable table (numeric sort), filter box, protocol colours, layer tree, encapsulation boxes and a packet-journey delay strip.
- [Available] Statistics tab: protocol breakdown, top talkers, port activity, hosts and delay stats, with charts. No language model needed.
- [Available] Delay Analysis tab: per-frame bottleneck summary and every delay field.
- [Available] Security tab: port-scan and suspicious-port detection with adjustable thresholds, evidence jump and CSV export.
- [Available] Ask tab: plain-English questions with labelled claims and clickable evidence.
- [Available] File menu: Open Log, Reload, Recent files, Load demo scenario, CSV export, View Log File.
- [Available] Evidence replay for an alert or a demo scenario, and the animated answer-pipeline strip.
- [Available] LLM Settings dialog: provider, model, key variable, connection test, applied without a restart.
- [Available] Network Monitor window (Tools menu) and ISP evidence report.
- [Available] User Manual window (this document, F1).

Analysis engine
- [Available] Packet evidence database (SQLite, read-only for queries).
- [Available] Natural-language question to safe, validated query, with optional JSON mode and repair.
- [Available] Grounded answers: claims checked against the evidence and labelled, conditions A to D.
- [Available] Research evaluation tools (query accuracy, grounded answers).
- [In progress] Final evaluation results (clean full runs still to be made).

Not available
- Login or user accounts. Roles are chosen in the Ask tab, not proven.
- A TCP conversation (flow) view.

## 3. Installing and starting

Ready-made Windows package (64-bit, no Java or Maven needed)
1. Download NetPackSys-<version>-windows-x64.zip from https://github.com/shalin-rahman/NetPackSys/releases
2. Extract it to a folder you can write to, such as Documents.
3. Run NetPackSys.exe (the viewer) or NetPackSys-cli.exe (the command line).
4. For live capture only: run install-npcap.cmd. It downloads Npcap from npcap.com, checks its signature and starts the installer. You may also need to run NetPackSys.exe as administrator.

The programs are not code-signed, so Windows may show a warning the first time.

To build from the source instead:

Requirements
- Java 25 (the latest LTS release), and Maven.
- For live capture only: Npcap on Windows (libpcap on Linux/macOS), and Administrator rights.
- For questions to a language model (Ask tab, evaluation tools): an API key for your chosen provider.

First-time setup (from the project folder)
1. Build and install the core engine: mvn -q install -DskipTests
2. Go to the viewer folder: cd ui-fx

Start the viewer
- Simulation only, or to view existing logs: mvn javafx:run
- With live capture: run .\run_admin.ps1 and accept the Windows UAC prompt. It uses the java and mvn found on your PATH.
- One step from the project folder: run_viewer.bat (closes a viewer that is already open, builds the core, starts the viewer).

Start the command-line analyzer (from the project folder)
- mvn package
- java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar

The project's RUNBOOK.md has the full setup steps, the list of dependencies and a demonstration script.

## 4. A tour of the viewer

Menus and toolbar
- File: Open Log (Ctrl+O), Reload (F5), Recent, Load demo scenario, Export packets or alerts (CSV), View Log File, Exit.
- Capture: New Capture (Ctrl+N).
- View: absolute or relative time, animations on or off, Replay demo scenario.
- Tools: LLM Settings, Network Monitor (section 12).
- Help: About, User Manual (F1).
- Toolbar: New Capture, Open Log, Reload, View Log File and the filter box.

Tabs
- Packets: table of packets; select a row to see its layers, delay strip and nested encapsulation boxes. Ctrl+F focuses the filter; Esc clears it. Type an IP, a port, a protocol or text; every term must match.
- Statistics: five views (protocol breakdown, top talkers, port activity, hosts, delay stats) with charts. Double-click a row to jump to its packet or filter the table.
- Delay Analysis: delay figures for the whole log (section 7).
- Security: scan the loaded log for suspicious behaviour (section 8). Double-click an alert to jump to its first evidence frame. A replay button animates the evidence.
- Ask: questions in plain English (below).

Demo scenarios
- File > Load demo scenario: baseline, portScan22 (a port-22 scan), dnsBurst (a DNS flood), slowTls (slow TLS handshakes).
- They show every tab on known, repeatable data without capturing. The window title says "(synthetic data)" and a SYNTHETIC badge shows in the status bar.

Ask tab [Available]
- Type a question such as "Which hosts contacted port 22?".
- The answer is split into facts and interpretations. Each claim has a label:
  - Supported: backed by the evidence.
  - Unsupported: not backed.
  - Contradicted: the evidence says otherwise.
  - Uncheckable: cannot be checked.
- If a fact is marked unsupported or contradicted, the model is asked once to revise the answer. A note above the claims
  says so and lists what was flagged. A revision can remove claims. If it fails, you see the first answer.
- Click a citation like [E2] to jump to that packet in the Packets tab.
- Role selector:
  - Analyst: full detail.
  - Viewer: addresses, ports and protocols only; no packet payload such as HTTP paths or DNS names.
- "How this answer was produced" shows the query that was run and the rows it returned.
- Before the first Analyst question, a privacy prompt explains that packet details will be sent to the LLM provider.
- Honest errors when the provider can't be reached or rate-limits you.

The kinds of question it answers: list packets, list hosts, counts, top talkers, port activity, protocol breakdown and delay statistics. Questions outside these are politely declined. Questions can never change the data, because every query is validated and runs read-only.

On start-up the viewer loads packet_analysis_log.txt from the folder it was started in. If there is no log yet, you will see a friendly message. Run a capture or load a demo scenario.

## 5. Capturing packets [Available]

1. Click New Capture.
2. Choose the Interface:
   - Simulation Mode: generates synthetic packets and works everywhere.
   - A network card: real traffic, needs Administrator rights and Npcap.
3. Duration (sec): how long to capture, for example 10.
4. Protocols: a comma-separated list of HTTP, DNS, TLS, TCP, UDP, or ALL.
   - HTTPS is accepted and treated as TLS.
   - TCP or UDP keeps every packet using that transport. HTTP, DNS or TLS keeps only that application traffic.
5. Output File: where the log is written (default packet_analysis_log.txt).
6. Click Start. When the capture finishes, the log loads into the viewer. "View Log File" opens the raw text in your editor.

What the dialog protects you from
- Start stays disabled until the duration is a whole number of at least 1.
- An existing output file is not overwritten without asking (Replace, Choose another name, or Cancel).
- The connected network card is pre-selected and shown in bold green. With none connected, the first usable card is chosen.
- A failed live capture shows a short message. If you get 0 packets, check Administrator rights, Npcap and the interface choice.
- Quitting during a capture asks for confirmation.
- Tick the traffic generator option if you want the capture to contain some small, harmless live traffic.

## 6. Reading the Packets tab [Available]

Table columns
- No.: frame number in capture order.
- Time: capture timestamp (UTC).
- Source / Destination: IP addresses.
- Protocol: HTTP, DNS, TLS, or the transport (TCP/UDP).
- Length: frame size in bytes.
- Info: a short summary: the HTTP request line, the DNS query name, or the TLS server name (SNI).
- Nodal Delay: total estimated delay for the packet, in milliseconds.

Click a row to see every field of every layer in Packet Details.

Number columns (No., ports, Length, Nodal Delay) sort numerically and are right-aligned. Rows are tinted by protocol.

## 7. Delay Analysis tab [Available]

For each packet, NetPackSys estimates four delay components and adds them up:

- Processing: the real time the analyzer spent decoding the layer.
- Transmission: frame size divided by link rate.
- Propagation: distance divided by signal speed (200,000 km/s).
- Queuing: a small estimate.

The numbers assumed differ by layer. The link layer assumes a 1 Gbps link, 100 m and 0.001 ms of queuing. The network layer assumes a 100 Mbit/s link, a 500 km hop and a random queuing value of about 0.1 to 2.1 ms. The application layers add a small random queuing value. Only the processing part is measured.

The tab has two parts:
- Per-Frame Delay Summary: each packet's totals and which component is the bottleneck.
- All Delay Fields: every delay value from every layer.

These are model estimates for teaching and comparison. They are not measured network latency.

## 8. Security tab [Available]

Scans the packets of the loaded log for two kinds of behaviour.

Port scan
- Vertical scan: one source touches many different ports on one host.
- Horizontal scan: one source contacts many different hosts.

Suspicious traffic
- Any packet to or from a port on the watchlist.

Settings (defaults in brackets)
- Min distinct ports, vertical scan [50]
- Min distinct hosts, horizontal scan [20]
- Window in minutes: how close together the activity must be [10]
- Suspicious-port watchlist [23,445,3389,4444,6667] (Telnet, SMB, RDP, common backdoor, IRC)

Click Run Security Scan. Each alert shows:
- Alert ID and Type.
- Source IP and Target IP.
- Observed Fact: what was counted.
- Explanation: why it matters.
- Confidence: higher when the count is further above the threshold.

Lower the thresholds to see alerts on small or simulated captures.

## 9. LLM Settings [Available]

The language model is used by the Ask tab and the evaluation tools. Choose Tools > LLM Settings... to set:

- Provider: Groq (default), OpenAI, OpenRouter, any OpenAI-compatible server (for example Ollama or LM Studio), Anthropic, or Gemini.
- Model: pick a suggested model or type your own.
- URL: needed only for an OpenAI-compatible server, for example http://localhost:11434/v1/chat/completions.
- API key variable: the name of the environment variable that holds your key. The dialog never asks for the key itself and never stores it.
- Reasoning effort: default, low, medium, high or none.
- Timeout (seconds) and attempts on rate limit.

Test connection sends one tiny request and reports success or a plain-language problem.
Save writes llm.properties and keeps your comments. The change applies without restarting the viewer.

Setting your key (Windows PowerShell, once):
  [Environment]::SetEnvironmentVariable('GROQ_API_KEY','<your key>','User')
Then restart the viewer so it sees the new variable.

Precedence: NPS_LLM_* environment variables override the file. The dialog lists any that are set.
Advanced users can edit llm.properties directly. Start from llm.properties.example.

## 10. Command-line analyzer [Available]

Run it as shown in section 3. It asks three questions:
1. The interface number from the list, or sim for simulation. Pressing Enter takes the suggested adapter shown in the prompt. Type sim for simulation.
2. The duration in seconds. Default 10.
3. The protocols, for example HTTP,DNS or ALL. Default ALL.

It shows a countdown with the processed-packet count, then a final report, and writes packet_analysis_log.txt in the current folder. If no interface can be listed (no Npcap), it switches to simulation automatically.

## 11. The log file

packet_analysis_log.txt is plain text, one block per packet:
- one line per layer: LAYER<tab>Key=Value<tab>Key=Value...
- the layers are FRAME, LINK, optional VLAN, NETWORK, TRANSPORT, APP, then DELAY_SUMMARY;
- a line containing only ---- ends the block.

You can open it in any editor, or load it in the viewer. Logs can be large, so use a search tool rather than scrolling.
Packet contents (HTTP paths, DNS names, server names) come straight from the network. Treat them as untrusted.

## 12. Network Monitor and ISP evidence report [Available]

A lightweight monitor that tells local (Wi-Fi or LAN) faults apart from provider (ISP) faults and writes a Markdown evidence report you can send to your provider. It needs no Administrator rights, no Npcap and no language model.

1. Optional: copy monitor.properties.example to monitor.properties in the project folder and set subscribed_down_mbps and subscribed_up_mbps to your plan. The defaults work without any file.
2. Open Tools > Network Monitor and press Start.
   - Every 60 seconds it pings the gateway and three public addresses, makes a TCP connection, looks up names through three resolvers, and makes one HTTPS request.
   - Closing the window keeps monitoring. Exiting the viewer stops it.
3. The verdict line tells where an open problem is: Local network, ISP (WAN), or DNS. When a provider event starts, a traceroute with 10 pings per hop is saved.
4. Run speed test (manual only) downloads 25 MB and uploads 10 MB and measures latency under load.
5. Generate ISP report (last 24 hours, 7 days or 30 days) writes ~/.netpacksys/reports/isp-report-<from>_to_<to>.md. It holds a summary of downtime, availability, loss, latency and speed against your plan, an exact timeline, hop-by-hop tables, and the gateway health during each event.

Data lives in ~/.netpacksys/monitor.db (SQLite). Rows older than 30 days are deleted automatically.

## 13. Research evaluation tools [Available]

For researchers measuring how well the language-model features work. They call the real LLM provider, so they take time and may cost money.

- Query accuracy: java -cp target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar core.eval.QueryAccuracyEvaluator
  Runs the questions in eval/query-accuracy against seeded scenarios and writes CSV results. If the provider's quota runs out it stops; run it again later to continue.
- Grounded answers: java -cp target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar core.eval.GroundedAnswerEvaluator
  Compares answers with no evidence (A), raw evidence (B), checked, cited evidence (C), and C plus one round of correcting the claims the checker flags (D, which starts from C's answer). Exports a sample for manual annotation. It also stops when the quota runs out; run it again later to continue. [In progress]

Run both from the project folder after mvn package. Method and formulas are in each folder's README.md.

## 14. Troubleshooting

"Log not found" when the viewer starts
- No capture has been made in this folder yet. Run New Capture.

The capture dialog does not open, or live capture gives 0 packets
- Run as Administrator, install Npcap, and pick an active interface. Or use Simulation Mode.

No security alerts
- Small or simulated captures rarely reach the defaults. Lower the thresholds.

Test connection fails in LLM Settings
- Check that the key's environment variable is set, then restart the viewer. Check the model name and, for local servers, the URL.

Ask tab says it cannot reach the provider, or is rate limited
- Open LLM Settings and press Test connection. Free provider accounts have daily and per-minute limits. Wait, or switch to another key or model.

Ask tab refuses a question about the first or last packet time
- The safe query language has no "first or last timestamp" question yet. Use the Packets tab with relative time instead.

Network Monitor shows nothing
- Press Start. The first round takes up to a minute.

## 15. Glossary

- Nodal delay: total time a packet spends at one network node: processing + transmission + propagation + queuing.
- SNI: Server Name Indication, the website name a TLS client asks for.
- Port scan: probing many ports or hosts to find open services.
- Evidence ID [E#]: a numbered packet row an answer cites.
- Grounded answer: an answer whose claims are checked against captured evidence.
- LLM: large language model, the AI service that interprets questions.
- Role: Analyst may query every field. Viewer may not read payload-derived fields such as HTTP paths and DNS names.
- Capture id: the name that groups the packets of one capture in the evidence store.
- Evidence replay: an animation of the packets behind an alert or demo scenario.
