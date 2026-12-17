# NetPackSys User Manual

This manual covers everything NetPackSys can do today and what is coming next.
Each feature carries a status tag:

- [Available]: works in the current build.
- [In progress]: usable, but still being finished.
- [Planned]: specified and scheduled, not built yet.

You can read this manual inside the viewer: click "User Manual" in the toolbar or press F1.

## 1. What NetPackSys does

NetPackSys is a network packet analyzer. It:

- captures packets from a network card, or generates realistic simulated traffic when no capture is possible;
- decodes each packet layer by layer: frame, Ethernet link, IP, TCP/UDP, and HTTP, DNS or TLS;
- estimates each packet's nodal delay (processing, transmission, propagation, queuing);
- writes everything to a readable text log;
- shows the log in a desktop viewer with packet, delay and security views;
- flags port scans and traffic to suspicious ports;
- (planned) answers plain-English questions about a capture, with every claim linked to the packets that support it.

There are two programs:

- The Packet Log Viewer (desktop window, JavaFX). Most users only need this one.
- The command-line analyzer (text prompts in a terminal).

## 2. Feature status at a glance

Capture and decoding
- [Available] Live capture on any network interface (needs Administrator rights and Npcap).
- [Available] Simulation Mode: synthetic traffic, no special rights needed.
- [Available] Duration and protocol filter (HTTP, DNS, TLS, TCP, UDP or ALL).
- [Available] Layer decoding: frame, Ethernet/VLAN, IPv4, TCP/UDP, HTTP, DNS, TLS (SNI).
- [Available] Per-packet delay model with a total nodal delay.

Viewer
- [Available] Packets tab: packet table plus full details of the selected packet.
- [Available] Delay Analysis tab: per-frame bottleneck summary and every delay field.
- [Available] Security tab: port-scan and suspicious-port detection with adjustable thresholds.
- [Available] New Capture dialog, and View Log File to open the raw log.
- [Available] User Manual window (this document).
- [In progress] LLM Settings dialog: choose the language-model provider and test the connection.
- [Planned] Menus, toolbar shortcuts, packet filter, numeric sorting, status bar, Open Log, Recent files, CSV export, friendlier errors and progress (T13b).
- [Planned] Ask tab: questions in plain English, answers with clickable evidence citations (T13).
- [Planned] Statistics tab with charts, port columns, layer tree and delay bar (T13c).
- [Planned] Load demo scenario (T13d).

Analysis engine (no screen yet)
- [Available] Packet evidence database (SQLite, read-only for queries).
- [Available] Natural-language question to safe, validated query.
- [Available] Grounded answers: claims checked against the evidence and labelled.
- [Available] Research evaluation tools (query accuracy, grounded answers).
- [In progress] Grounded answer evaluation results.

## 3. Installing and starting

Requirements
- Java 21 or newer, and Maven.
- For live capture only: Npcap on Windows (libpcap on Linux/macOS), and Administrator rights.
- For questions to a language model (planned Ask tab, evaluation tools): an API key for your chosen provider.

First-time setup (from the project folder)
1. Build and install the core engine: mvn -q install -DskipTests
2. Go to the viewer folder: cd src/ui-fx

Start the viewer
- Simulation only, or to view existing logs: mvn javafx:run
- With live capture: run .\run_admin.ps1 and accept the Windows UAC prompt.
  Note: this script currently contains a fixed JDK path from another machine. If it fails, open a terminal as Administrator and run mvn javafx:run instead.

Start the command-line analyzer (from the project folder)
- mvn package
- java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar

## 4. A tour of the viewer

Top toolbar
- New Capture: opens the capture dialog (section 5).
- LLM Settings...: chooses the language model (section 9).
- User Manual: opens this manual (F1 also works).

Tabs
- Packets: table of packets; select a row to see its full details below.
- Delay Analysis: delay figures for the whole log (section 7).
- Security: scan the loaded log for suspicious behaviour (section 8).

On start-up the viewer loads packet_analysis_log.txt from the folder it was started in. If there is no log yet, you will see a "log not found" message. Run a capture to create one.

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

Things to know today (fixes are planned in T13b):
- An existing output file is overwritten without asking.
- An invalid duration silently becomes 10 seconds.
- If Npcap is missing, the capture dialog may not open at all. Install Npcap or use the command-line analyzer with sim.
- A failed live capture can look like a successful capture with 0 packets. If you get 0 packets, check Administrator rights, Npcap, and the interface choice.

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

Known limitation: columns currently sort as text, so frame 10 sorts before frame 2. Numeric sorting is planned (T13b).

## 7. Delay Analysis tab [Available]

For each packet, NetPackSys estimates four delay components and adds them up:

- Processing: the real time the analyzer spent decoding the layer.
- Transmission: frame size divided by link rate (a 1 Gbps link is assumed).
- Propagation: distance divided by signal speed (100 m at 200,000 km/s is assumed).
- Queuing: a small fixed estimate (0.001 ms per link).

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

## 9. LLM Settings [In progress]

The language model is used by the planned Ask tab and the evaluation tools. Click LLM Settings... to set:

- Provider: Groq (default), OpenAI, OpenRouter, any OpenAI-compatible server (for example Ollama or LM Studio), Anthropic, or Gemini.
- Model: pick a suggested model or type your own.
- URL: needed only for an OpenAI-compatible server, for example http://localhost:11434/v1/chat/completions.
- API key variable: the name of the environment variable that holds your key. The dialog never asks for the key itself and never stores it.
- Reasoning effort: default, low, medium, high or none.
- Timeout (seconds) and attempts on rate limit.

Test connection sends one tiny request and reports success or a plain-language problem.
Save writes llm.properties and keeps your comments.

Setting your key (Windows PowerShell, once):
  [Environment]::SetEnvironmentVariable('GROQ_API_KEY','<your key>','User')
Then restart the viewer.

Precedence: NPS_LLM_* environment variables override the file. The dialog lists any that are set.
Advanced users can edit llm.properties directly. Start from llm.properties.example.

## 10. Command-line analyzer [Available]

Run it as shown in section 3. It asks three questions:
1. The interface number from the list, or sim for simulation. Pressing Enter chooses sim.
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

## 12. Coming next

T13b: polish and usability [Planned]
- Menu bar (File, Capture, View, Help) and a toolbar: New Capture (Ctrl+N), Open Log (Ctrl+O), Reload (F5), View Log File.
- Filter box (Ctrl+F) over IP, protocol and text; Esc clears it.
- Numeric sorting and right-aligned numbers.
- Status bar with file name, packet count and time span.
- Recent files (last 5); absolute or relative time.
- Export the visible packets, or the alerts, to CSV.
- Clear, friendly messages: what happened, the likely cause, what to do.
- Progress while loading or capturing, with a countdown.
- Confirmation before overwriting a log or quitting during a capture.
- A support log at ~/.netpacksys/ui.log.

T13: Ask tab [Planned]
- Type a question such as "Which hosts contacted port 22?".
- The answer is split into facts and interpretations. Each claim has a label:
  - Supported: backed by the evidence.
  - Unsupported: not backed.
  - Contradicted: the evidence says otherwise.
  - Uncheckable: cannot be checked.
- Click a citation like [E2] to jump to that packet in the Packets tab.
- Role selector:
  - Analyst: full detail.
  - Viewer: addresses, ports and protocols only; no packet payload such as HTTP paths or DNS names.
- "How this answer was produced" shows the query that was run and the rows it returned.
- Before the first Analyst question, a privacy prompt explains that packet details will be sent to the LLM provider.
- Honest errors when the provider can't be reached or rate-limits you.

The kinds of question it answers: list packets, list hosts, counts, top talkers, port activity, protocol breakdown and delay statistics. Questions outside these are politely declined. Questions can never change the data, because every query is validated and runs read-only.

T13c: analysis views [Planned]
- Statistics tab with five views:
  - Protocol breakdown (pie chart).
  - Top talkers (bar chart).
  - Port activity (bar chart).
  - Hosts.
  - Delay statistics.
- No language model is needed for these.
- Src Port and Dst Port columns in the packet table.
- Packet details as an expandable tree, one node per layer.
- A delay bar showing the four components and the bottleneck.

T13d: demo scenarios [Planned]
- File > Load demo scenario: baseline, portScan22 (a port-22 scan), dnsBurst (a DNS flood), slowTls (slow TLS handshakes).
- Shows the Security, Ask and Statistics features on known traffic without capturing. Marked as synthetic data.

## 13. Research evaluation tools [Available]

For researchers measuring how well the language-model features work. They call the real LLM provider, so they take time and may cost money.

- Query accuracy: java -cp target/classes core.eval.QueryAccuracyEvaluator
  Runs the questions in eval/query-accuracy against seeded scenarios and writes CSV results.
- Grounded answers: java -cp target/classes core.eval.GroundedAnswerEvaluator
  Compares answers with no evidence (A), raw evidence (B), checked, cited evidence (C), and C plus one round of correcting the claims the checker flags (D). Exports a sample for manual annotation. [In progress]

Run both from the project folder after mvn compile. Method and formulas are in each folder's README.md.

## 14. Troubleshooting

"Log not found" when the viewer starts
- No capture has been made in this folder yet. Run New Capture.

The capture dialog does not open, or live capture gives 0 packets
- Run as Administrator, install Npcap, and pick an active interface. Or use Simulation Mode.

Frame 10 appears before frame 2
- Text sorting is a known limitation. Numeric sorting is planned (T13b).

The window freezes while loading
- Big logs load on the screen thread today. Wait, or capture for a shorter time. Background loading is planned (T13b).

No security alerts
- Small or simulated captures rarely reach the defaults. Lower the thresholds.

Test connection fails in LLM Settings
- Check that the key's environment variable is set, then restart the viewer. Check the model name and, for local servers, the URL.

## 15. Glossary

- Nodal delay: total time a packet spends at one network node: processing + transmission + propagation + queuing.
- SNI: Server Name Indication, the website name a TLS client asks for.
- Port scan: probing many ports or hosts to find open services.
- Evidence ID [E#]: a numbered packet row an answer cites.
- Grounded answer: an answer whose claims are checked against captured evidence.
- LLM: large language model, the AI service that interprets questions.
