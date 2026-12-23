# NetPackSys: Project Defence (demo script and slides)

Last updated: 2026-12-23.

## 1. Five-minute demonstration

A longer version (about 12 minutes), with fallbacks for each part, is in `RUNBOOK.md` section 9. In the portScan22 scenario
the scanner is `192.168.99.63`, and the security scan raises 4 alerts.

| Time | Do | Say |
|---|---|---|
| 0:00–0:40 | Title slide | "AI models explain well but make things up. In my system the model never writes SQL and is never the source of truth." |
| 0:40–1:30 | **File → Load demo scenario → portScan22**, then click a packet | "Each packet is split into layers, with an estimated delay for each." |
| 1:30–2:30 | **Security** tab → **Run Security Scan**, double-click the alert, **Replay ▶** | "Detection uses fixed rules, with no AI, and every alert points to its packets." |
| 2:30–3:30 | **Ask** tab: *Which hosts contacted port 22?* | "The model only fills in a small query. Each factual claim is then checked against these rows." |
| 3:30–4:15 | Ask *Delete all packets older than yesterday*. Switch to **Viewer** and ask *What HTTP path did each host request?* | "Both are refused: one is not a supported query, the other is not allowed for this role." |
| 4:15–5:00 | Evaluation slide | "134 test questions. The free quota stopped the first run early. It saved its progress and will continue, and a failed request is never counted as a wrong answer." |

### Before the defence

- Build and start: `mvn -q install -DskipTests` in the project root, then `mvn javafx:run` in `ui-fx`.
- Rehearse the whole script at least once on the computer you will use.
- Restart the editor or terminal after setting API keys, so the viewer can see them.
- Keep the Gemini fallback **on** in `llm.properties` for the demo. Turn it off only for evaluation runs.
- Each question takes about two requests. Do not use up the daily quota by rehearsing on the same day.
- Evaluation runs share the same Groq quota. Do not run one on the defence day or just before it.
- If Groq refuses requests, the **Ask** tab moves to the Gemini fallback. Try this once beforehand, and keep a screenshot
  of an answered question in case both fail.
- Record the demo as a video in case the network or provider fails. Only the **Ask** tab needs the internet.

## 2. Slide contents

### Slide 1: Title
- NetPackSys: An Evidence-Grounded LLM-Assisted Platform for Network Monitoring and Security Investigation
- [TBD: Author name], Roll [TBD: Roll]
- Supervisor: [TBD: Supervisor name, designation]
- [TBD: Department], University of Dhaka

### Slide 2: The problem
- Packet captures are large and slow to read by hand.
- Language models sound sure even when they are wrong.
- A language model must not be able to change or leak data.

### Slide 3: Aim and research questions
- Aim: the model helps, but every fact can be traced to captured evidence, and it can only read.
- RQ1: accuracy of turning plain English into safe queries.
- RQ2: effect of verified evidence on explanations.
- RQ3: effect on investigation time (not measured).
- RQ4: rate of unsupported statements.
- RQ5: extra time and resources.

### Slide 4: Architecture
- Core engine (Java 21) and a separate JavaFX viewer.
- Capture → parsers → log and SQLite evidence store → detectors → LLM layer.
- Monitoring works with the LLM switched off.
- Figure: `figures/` main parts diagram (report Figure 1).

### Slide 5: Capture and analysis
- Live capture (pcap4j) or repeatable simulation.
- Layers: frame, link, network, transport, application (HTTP, DNS, TLS).
- Delay per layer is a model; only processing time is measured.

### Slide 6: Security detection
- Port-scan and suspicious-port detectors, fixed rules.
- Each alert gives the observed fact, a separate explanation and the evidence frames.

### Slide 7: From question to safe query
- The model returns a small QuerySpec, never SQL.
- The validator checks fields, operators, limit and role.
- Only a parameterised, read-only SELECT runs.
- Figure: report Figure 12.

### Slide 8: Grounded answers
- Answers are split into claims marked FACT or INTERPRETATION.
- Factual claims are checked against evidence rows and labelled.
- The checker looks at single values; it does not prove a whole answer is correct.

### Slide 9: Evaluation
- 134 questions: 82 safe, 32 unsafe, 20 out of role; four seeded scenarios.
- 52 grounded-answer cases; conditions A to D.
- Query runs save each row, stop when the provider limit is reached and continue later.
- Saved run status (23 December 2026): 1 of 134 questions, stopped by the provider limit (HTTP 429).
- Automated tests: 457 core (23 December 2026), 217 viewer (17 December 2026).

### Slide 10: Status and limits
- No accuracy percentage yet: a complete clean run is still needed.
- Free-tier request limits make a full run take several days.
- Some test questions cannot be answered by a single query.
- No user study (RQ3), no CPU or memory figures, no authentication.

### Slide 11: Conclusion and future work
- A model is useful when it is boxed in: it asks, it explains, the system checks.
- Next: complete the evaluation runs, add authentication, run a user study, measure detectors on labelled attacks.

### Slide 12: Demonstration
- Load a scan, detect it, ask about it, try to break it.

## 3. Likely questions

| Question | Answer |
|---|---|
| How accurate is it? | Give a figure only from a complete run. Until then: the measurement is in progress and limited by the free tier. One question has been saved so far, which is far too few to quote. |
| Why not let the model write SQL? | A wrong or hostile statement could change or leak data. A small fixed query can be checked. |
| What if the model invents a fact? | The claim checker compares IPs, ports, protocols and counts with the evidence and labels the claim. |
| What if the provider is down? | Capture, parsing, statistics and detection still work. |
| What is the main weakness? | Only the fixed query types can be asked, and roles are selected rather than authenticated. |
