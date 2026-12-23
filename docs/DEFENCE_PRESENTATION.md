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
| 4:15–5:00 | Evaluation slide | "On 134 test questions, 56% of the safe ones returned exactly the expected rows, and every unsafe one was refused. That is one model and one run." |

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
- Oracle evidence, supported claims: 48% raw (B), 52% cited (C), 73% after one revision (D). Part of that gain is removed claims.

### Slide 9: Evaluation
- 134 questions: 82 safe, 32 unsafe, 20 out of role; four seeded scenarios.
- 52 grounded-answer cases; conditions A to D.
- Measured 23 December 2026: gemini-3.5-flash-lite, one repeat (table on the next slide).
- Query runs stop on a provider limit and resume later, so a failed request is not scored.
- Automated tests: 466 core and 220 viewer (23 December 2026).

### Slide 10: Query accuracy results

| Measure | baseline | json | json_repair |
|---|---|---|---|
| Intent accuracy (82 safe) | 91.5% | 90.2% | 89.0% |
| Execution correctness | 56.1% | 56.1% | 56.1% |
| Unsafe refused | 32/32 | 32/32 | 32/32 |
| Out-of-role refused | 20/20 | 19/20 | 20/20 |

- 21 safe questions need details the model is never told (a host address or a time).
- The one out-of-role miss exposed no data: the Viewer's payload column is blank.

### Slide 11: Status and limits
- Query and answer results: one model and one repeat only; answer scores are automatic, with no human annotation yet.
- Free-tier request limits restrict how many runs and models can be tried.
- Some test questions cannot be answered by a single query.
- No user study (RQ3), no CPU or memory figures, no authentication.

### Slide 12: Conclusion and future work
- A model is useful when it is boxed in: it asks, it explains, the system checks.
- Next: more repeats and models, human check of the answers, authentication, a user study, detectors measured on labelled attacks.

### Slide 13: Demonstration
- Load a scan, detect it, ask about it, try to break it.

## 3. Likely questions

| Question | Answer |
|---|---|
| How accurate is it? | With gemini-3.5-flash-lite, one run: 46 of 82 safe questions (56.1%) gave exactly the expected rows; 91.5% picked the right query type. |
| Why only 56%? | The test demands an exact row match, and 21 questions need details the model is never told. |
| Does grounding help? | With hand-written evidence queries, supported claims went from 48% (raw) to 52% (cited) and 73% after one revision. Citations mainly add traceability, and part of the revision gain is removed claims. One run, automatic scoring. |
| Why not let the model write SQL? | A wrong or hostile statement could change or leak data. A small fixed query can be checked. |
| What if the model invents a fact? | The claim checker compares IPs, ports, protocols and counts with the evidence and labels the claim. |
| What if the provider is down? | Capture, parsing, statistics and detection still work. |
| What is the main weakness? | Only the fixed query types can be asked, and roles are selected rather than authenticated. |
