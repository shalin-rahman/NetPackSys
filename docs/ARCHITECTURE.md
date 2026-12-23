# Abstract

This report presents the design and implementation of **NETPACKSYS**, a Java network packet
analyzer built around object-oriented design principles, and its companion JavaFX log viewer.
The system captures (or simulates) live network traffic, decomposes each packet through a
layered parsing pipeline, computes per-layer nodal delays, persists results to both a
human-readable log and a queryable SQLite evidence store, screens traffic for suspicious
patterns, and lets a user ask natural-language questions about a capture that are answered
through an LLM pipeline grounded in — and verified against — the captured evidence. The report
walks through the architecture, the design patterns and SOLID principles applied across its two
Maven projects, and the testing strategy that keeps both in sync.

---

# Objective

The objective of NETPACKSYS is a modular, testable network analysis platform that:
- Captures live packets (via pcap4j) or generates them deterministically in a simulation mode,
  so the pipeline is runnable and testable without administrator rights or a live network.
- Decomposes each packet through an open, extensible chain of layer and application parsers.
- Computes and reports processing/transmission/propagation/queuing delay at the packet level.
- Produces a durable, reproducible log (console + file) and a structured evidence store that
  later analysis (statistics, security detection, LLM querying) can read without re-parsing logs.
- Detects suspicious traffic patterns (port scans, high-volume senders) from the same evidence.
- Answers natural-language questions about a capture through an LLM, constrained to a validated,
  read-only query plan and — for explanations — verified claim-by-claim against the evidence
  before being shown to a user, so the system never presents an ungrounded LLM guess as fact.
- Keeps the above behind interfaces, so a Strategy, Factory or Adapter can be swapped (simulated
  vs. live capture, a different LLM provider, a different detector) without touching callers.

---

# System Overview

NETPACKSYS is two independent Maven projects, not a multi-module build:

| Project | Artifact | Role |
|---|---|---|
| `/pom.xml` (`src/core`, `src/tests`) | `org.example:NetPackSys` | Capture, parsing, delay analysis, logging, evidence store, security detection, LLM query/grounding layer, CLI entry point. |
| `ui-fx/pom.xml` (`ui-fx`) | `netpacksys:packet-log-viewer` | JavaFX desktop viewer for the logs the core produces; depends on the core artifact, so core is built and `mvn install`ed first. |

The two projects communicate through a **contract, not a shared dependency graph upward**: the
core's `TabRowPacketFormatter` defines the tab-row log format, and the UI's `TableLogProcessor`
parses it independently, tolerant of older log versions. This keeps the UI from depending on the
core's internal classes, only on the text format they agree on.

---

# Domain Model

The domain is modeled with small, immutable `record` types wherever a value has no identity or
behaviour of its own beyond its data — favouring composition and value semantics over inheritance:

```java
// src/core/Config.java — immutable run configuration, normalizes user-facing aliases
public record Config(String iface, String usedNetwork, int durationSec,
                      Set<String> protocols, String outFile) {
    public Config {
        // "HTTPS" is a user-friendly alias; parsers emit "TLS", so it is normalized here.
        if (protocols != null && protocols.contains("HTTPS")) { /* ... */ }
    }
}

// src/core/DelayInfo.java — one layer's contribution to a packet's nodal delay
public record DelayInfo(double processingDelay, double transmissionDelay,
                         double propagationDelay, double queuingDelay, String calculation) {
    public double totalDelay() { return processingDelay + transmissionDelay + propagationDelay + queuingDelay; }
}

// src/core/evidence/PacketEvidence.java — one packet's queryable, persisted row
public record PacketEvidence(String captureId, long frameNo, Instant ts,
        String srcIp, String dstIp, Integer srcPort, Integer dstPort,
        String transport, String appProto, int length, Double totalDelayMs,
        String info, Map<String, String> appFields) { }
```

`PacketContext` (the one mutable domain object) carries a packet's state as it is handed down the
parser chain — the per-layer field maps, the running payload slice, and the accumulated
`DelayInfo` per layer — and exposes the aggregates (`getTotalNodalDelay()`, etc.) that the
formatter and the evidence writer both read.

---

# Object-Oriented Design & Patterns

## Strategy — swappable behaviour behind one interface

The codebase leans on **Strategy** everywhere a behaviour has more than one legitimate
implementation. Each interface below has its contract reduced to a single method, and callers
depend only on the interface:

```java
// src/core/capture/CaptureService.java
public interface CaptureService extends AutoCloseable {
    void startCapture(PacketHandler handler, int maxSeconds) throws Exception;
}
```
Implemented by `PcapCaptureService` (live, pcap4j-backed) and `SimulatedCaptureService`
(deterministic synthetic traffic via `SyntheticPacketFactory`). `PacketAnalyzerApp` chooses
between them with one `if` on `Config.iface()` and otherwise treats both identically — the rest
of the pipeline (processor, parsers, formatter, writers) never knows which one is running.

```java
// src/core/parser/LayerParser.java
public interface LayerParser { void parse(PacketContext ctx); }
```
`FrameParser → LinkParser → NetworkParser → TransportParser` are composed as an ordered
`List<LayerParser>` in `PacketAnalyzerApp` and run in sequence by `PacketProcessor.process()` —
each parser reads the payload left by the one before it and narrows it further, which is a
**Chain of Responsibility** laid over the same Strategy interface.

```java
// src/core/parser/ApplicationParserRegistry.java
public final class ApplicationParserRegistry {
    private final List<ApplicationParser> parsers = List.of(new HttpParser(), new TlsParser(), new DnsParser());
    public void parse(PacketContext ctx, TransportInfo t) {
        for (ApplicationParser parser : parsers) {
            if (parser.canParse(ctx, t)) { /* dispatch, stop at first match */ }
        }
        // falls back to an explicit "UNKNOWN" application layer
    }
}
```
This is the same chain idea at the application layer, each `ApplicationParser` (`HttpParser`,
`TlsParser`, `DnsParser`) deciding for itself whether it recognizes the transport-layer payload
via `canParse(...)`, so adding a new protocol means adding one class, not editing a dispatcher.

`PacketFormatter` (→ `TabRowPacketFormatter`), `OutputWriter` (→ `ConsoleOutputAccumulator`,
`FileOutputWriter`) and `SecurityDetector` (→ `PortScanDetector`, `SuspiciousTrafficDetector`)
follow the same shape: one narrow interface, interchangeable implementations, and a composing
class (`PacketProcessor`, `SecurityScanPresenter`) that depends only on the interface.

## Factory + Adapter — the LLM provider boundary

```java
// src/core/llm/LlmClientFactory.java
public static LlmClient create(LlmConfig config) {
    return switch (config.provider()) {
        case GROQ, OPENAI, OPENROUTER, OPENAI_COMPATIBLE -> new OpenAiCompatibleLlmClient(config);
        case ANTHROPIC -> new AnthropicLlmClient(config);
        case GEMINI -> new GeminiLlmClient(config);
    };
}
```
`LlmClientFactory.fromEnvironment()` is the single construction point for every real LLM call in
the system (`NlQueryService`, `GroundedAnswerService`, the UI settings dialog); nothing
constructs a provider client directly. Each concrete client is an **Adapter**: it translates the
common `LlmRequest`/`LlmResponse` shape to a specific vendor's HTTP/JSON wire format, so the
pipelines that consume `LlmClient` are provider-agnostic. Tests substitute a `ScriptedLlmClient`
or a local `StubHttpServer`, never the network — the same seam that lets production swap
providers lets tests swap in determinism.

When `llm.properties` lists several API keys (`api_key_env=A,B`) or `fallback.N.*` profiles, `fromEnvironment()`
wraps one client per (profile, key) in a `FailoverLlmClient` (a **Decorator** over the same `LlmClient` interface).
When the active key or model is rate-limited, overloaded or rejected, the next call goes to the next key or profile,
and it stays there. Callers can't tell the difference (T04h).

## Pipeline / Facade — orchestrating multi-step LLM workflows

```java
// src/core/llm/query/NlQueryService.java
// One call: natural-language question + role -> validated, executed, read-only result.
public NlQueryOutcome ask(String question, Role role, String captureId) { ... }
```
`NlQueryService` is a **Facade** over `QueryCompiler`, `QueryValidator` and `ReadOnlyExecutor`:
the LLM's raw text output is compiled into a `QuerySpec`, validated against an `AccessPolicy`
(e.g. a `VIEWER` role is denied payload-derived fields such as `info` and `app.*`, an `ANALYST`
is not), and only then executed read-only against the SQLite evidence store. A rejected or
invalid plan never reaches the database.

```java
// src/core/llm/grounding/GroundedAnswerService.java
// One call: question -> evidence (via the query-accuracy pipeline) -> explanation
// under a chosen condition -> verified claims.
public ExplanationOutcome explain(String question, Role role, String captureId, Condition condition) { ... }
```
`GroundedAnswerService` composes `NlQueryService` (to get evidence), `PromptBuilder` (to build a
prompt grounded in that evidence, under one of four experimental conditions A/B/C/D used by the
evaluation harness; D is C plus one revision of the claims the verifier flags) and `ClaimVerifier` before
returning an `ExplanationOutcome`. Every condition answers as JSON claims, each labelled FACT or
INTERPRETATION. `ClaimVerifier` checks each FACT claim's IPs, ports, protocols and counts
against the evidence twice:
- `verify` searches only the evidence items the claim cites;
- `verifyContent` ignores citations and searches the whole bundle, so ungrounded answers can be scored the
  same way.

Each claim gets one label: supported, unsupported, contradicted or uncheckable.
The LLM is never trusted on its own; its output is treated as a hypothesis to verify, not a fact.
The check only matches those four kinds of values one at a time: it does not check whether two of them
appear in the same row, and it does not judge relevance. Domain names, timestamps and sizes are not checked
at all. See `eval/grounded-answer/README.md` → *Current scope and limitations*.

## Repository — the evidence and alert stores

`SqliteEvidenceStore` and `SqliteAlertStore` are DAO-style repositories: they own all SQL and
JDBC resource handling for packet evidence and security alerts respectively, and hand back
domain records (`PacketEvidence`, `SecurityAlert`) to callers that never see a `ResultSet`.
`TabRowLogImporter` is the bridge that turns a text log back into the same `PacketEvidence` rows,
so the evidence store can be populated from a log file as well as from a live run.

## Model–View–Presenter — the JavaFX viewer

`ui-fx` keeps all decision logic in `presenter/` (plain Java, unit-tested, held to a 90%
JaCoCo line-coverage gate) and leaves `PacketLogViewer` and `view/` as thin JavaFX wiring:

- `LogPresenter` loads a log file through `LogFileService`, runs it through several
  `LogProcessor<T>` strategies (`SummaryLogProcessor`, `DetailLogProcessor`, `DelayLogProcessor`,
  `TableLogProcessor`) in parallel-by-concern, and returns one `LogData` bundle the view renders.
- `SecurityScanPresenter` drives the security-detection view the same way, over the same
  evidence rows the core's `SecurityDetector`s consume.
- `UserMessages` is the single source of user-facing text (errors, progress, confirmations), so
  the view never shows a raw exception message or a stack trace.
- `ScenarioAdapter` turns core's seeded `ScenarioDatasets` into viewer rows (demo scenarios),
  `VisualModels` computes the packet-journey lane, encapsulation boxes and answer-pipeline steps, and
  `ReplayModel` builds the timeline for the evidence replay. Each is pure and static, and the matching
  `view/` classes (`PacketVisuals`, `PipelineStrip`, `ReplayPane`) only animate what they return.

This separation is what makes `mvn verify`'s 90%-coverage gate meaningful: the logic worth
testing is concentrated in presenters that don't need a JavaFX runtime to unit-test.

---

# Concurrency Model

Packet capture and packet processing are decoupled: a single capture thread hands each packet to
`StructuredBatchExecutor`, which submits it to `Executors.newVirtualThreadPerTaskExecutor()` so
thousands of lightweight per-packet processing tasks can run concurrently without one
OS thread per packet. A `Phaser` tracks in-flight tasks so `shutdownAndAwait()` can block until
every submitted packet has finished processing before the run reports its final count and closes
the log file — giving the batch a structured, all-or-nothing completion point without hand-rolled
`CountDownLatch` bookkeeping.

```java
// src/core/StructuredBatchExecutor.java
public <T> Future<T> submitBatchTask(Callable<T> task) {
    phaser.register();
    Future<T> future = executor.submit(() -> { try { return task.call(); } finally { phaser.arriveAndDeregister(); } });
    tasks.add(future);
    return future;
}
public void shutdownAndAwait() {
    phaser.arriveAndAwaitAdvance();
    executor.shutdown();
    /* ... bounded awaitTermination, then shutdownNow as a fallback ... */
}
```

---

# Security Detection

`SecurityDetector` implementations (`PortScanDetector`, `SuspiciousTrafficDetector`) run over the
same `List<PacketEvidence>` the query layer reads, each with its own, independently tunable
thresholds (e.g. `PortScanDetector`'s distinct-port/distinct-host counts over a sliding time
window), and emit `SecurityAlert`s that are persisted via `SqliteAlertStore` and surfaced in the
UI by `SecurityScanPresenter`. Because detectors only depend on `PacketEvidence`, a new detector
needs no change to capture, parsing or storage.

---

# Technologies Used

1. **Language**: Java 21 (compiled with Temurin JDK 25 via `<release>21</release>`).
2. **Capture**: pcap4j (`pcap4j-core`, `pcap4j-packetfactory-static`).
3. **Concurrency**: `Executors.newVirtualThreadPerTaskExecutor()`, `Phaser`-coordinated structured
   batch completion, `AtomicLong` counters.
4. **Persistence**: SQLite (`org.xerial:sqlite-jdbc`) for the evidence and alert stores.
5. **LLM layer**: Jackson (`jackson-databind`) for JSON; a provider-agnostic `LlmClient`
   abstraction over Groq/OpenAI-compatible, Anthropic and Gemini HTTP APIs, with key/model failover.
6. **UI**: JavaFX 21 (`javafx-controls`, `javafx-graphics`) with an MVP split (`presenter/`,
   `view/`, `model/`, `processor/`, `service/`).
7. **Testing**: JUnit 5 across both projects (64 core test classes, 21 viewer test classes; 466 and 220 passing tests on 2026-12-23); JaCoCo enforces 90% line coverage per package in `ui-fx`.
8. **Patterns applied**: Strategy, Chain of Responsibility, Factory, Adapter, Facade/Pipeline,
   Repository, Model–View–Presenter, record-based immutable domain modeling.

---

# SOLID Principles in Practice

| Principle | Where it shows up |
|---|---|
| **S**ingle Responsibility | Capture, parsing, delay math, formatting, writing and persistence are each one interface/class; `PacketProcessor` only orchestrates them. |
| **O**pen/Closed | New protocols (`ApplicationParser`), capture sources (`CaptureService`), LLM providers (`LlmClient`), or detectors (`SecurityDetector`) are added as new classes, not by editing existing dispatch logic. |
| **L**iskov Substitution | `PcapCaptureService` and `SimulatedCaptureService` are fully interchangeable behind `CaptureService`; likewise any `LlmClient` adapter behind the pipelines that consume it. |
| **I**nterface Segregation | Interfaces are one-method contracts (`LayerParser.parse`, `OutputWriter.writeRows`, `SecurityDetector.detect`) — no fat interfaces forcing unused methods on implementers. |
| **D**ependency Inversion | `PacketProcessor`, `NlQueryService` and `GroundedAnswerService` depend on interfaces/constructor-injected collaborators, never on concrete provider or capture classes; `LlmClientFactory` is the one place concretions are chosen. |

---

# Architecture & Directory Structure

- **`src/core/`** — capture (`capture/`), parsing (`parser/`), delay/output (`formatter/`,
  `output/`), evidence persistence (`evidence/`), security detection (`security/`), the LLM
  query/grounding layer (`llm/`, `llm/query/`, `llm/grounding/`), evaluation harnesses (`eval/`),
  the network monitor (`monitor/`, T26), the traffic generator (`capture/TrafficGenerator`, T21),
  and the CLI entry point (`PacketAnalyzer`, `PacketAnalyzerApp`).
- **`src/tests/`** — JUnit 5 tests for the above, package-mirrored.
- **`ui-fx/`** — JavaFX log viewer: `model/`, `processor/`, `presenter/`, `service/`, plus
  `PacketLogViewer`, `LlmSettingsDialog`, `UserManualWindow` and a `tests/presenter/` suite.
- **`specs/`** — one Markdown spec per task (`T00`…`T26`, plus sub-tasks), each with a Status and
  Handoff section, indexed in `specs/README.md`; the LLM layer and UI work are built task-by-task
  against these specs rather than in one pass.

---

# User Manual

See [docs/USER_MANUAL.md](USER_MANUAL.md) for every current and planned feature. The viewer
also shows it: choose **Help → User Manual** or press F1.

A staged update reflecting the current implementation, pending merge into `docs/USER_MANUAL.md`, is in
[USER_MANUAL_DRAFT.md](../USER_MANUAL_DRAFT.md) (see that file's header for why it's separate for now).

---

# Developer Runbook

[RUNBOOK.md](../RUNBOOK.md) has step-by-step instructions for everything in this section and more:
first-time setup, building/testing both projects in the right order, running live capture, configuring
the LLM layer, the spec-driven development workflow for the Query Accuracy/Grounded Answer work, UI
conventions, troubleshooting, a demonstration script and the full dependency list.

---

# Building & Testing

## Core module
```bash
mvn -q test                       # all core tests
mvn -q test -Dtest=ConfigTest     # a single test class
mvn -q install -DskipTests        # install core so ui-fx can depend on it
mvn package
java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar
```

## JavaFX viewer (ui-fx)
```powershell
cd ui-fx
mvn -q test          # presenter unit tests
mvn verify           # also enforces the 90% JaCoCo line-coverage gate
mvn javafx:run        # run the viewer (Simulation Mode without elevation)
.\run_admin.ps1       # run elevated, for live capture (Admin + Npcap required)
```
Live capture needs Administrator privileges and Npcap; use interface `sim` / "Simulation Mode"
otherwise.

### UI work status
The UI roadmap (polish and friendly errors, the LLM "Ask" panel, statistics views, demo
scenarios, animated visuals, evidence replay, LLM settings, capture-failure reporting) is tracked in
specs `T13`–`T13i` and `T16`. All of it is implemented and checked in the running app. The LLM query-accuracy and grounded-answer
evaluation work is tracked in `T08`-`T12` and `T22`-`T25`. As of 2026-12-21, T22 to T25 are done: all four conditions (A to D) are scored with the same
automatic check, oracle evidence and the revise step exist, and the Ask tab uses the revise step. T12's full run was done on 2026-12-23 (one model, one repeat);
its human annotation is still open. The query-accuracy evaluator saves each finished row and resumes after a quota
stop (`ResumableQueryRun`), and all 82 safe questions now have expected rows. See
[specs/README.md](../specs/README.md) for the full, current task index and status, and
[ui-fx/README.md](../ui-fx/README.md#roadmap-specs-in-specs-run-in-this-order) for a UI-only
summary and known limitations.

---

# Network Monitor

`core.monitor` (T26) is a separate, LLM-free tool opened from the viewer's **Tools** menu. `MonitorScheduler` runs a
probe round every 60 seconds through `RoundProber` (pings, TCP connect, DNS, HTTPS) using the `ProbeActions` interface,
`EventTracker` and `AnomalyDetector` decide whether a problem is local, ISP or DNS, `PathSnapshotter` saves a
traceroute when an ISP event starts, and `IspReportGenerator` writes a Markdown report. Everything is stored in
`~/.netpacksys/monitor.db` (`SqliteMonitorStore`). The viewer talks to it only through the `MonitorControl` interface and
`NetworkMonitorPresenter`.

---

# Diagrams and the project report

The full set of diagrams (layers, deployment, use cases, workflows, sequence, ERDs, class diagrams, design patterns, SOLID
and OOP review) is in the project report, `NetPackSys_Project_Report.docx`. How to prepare and rebuild it is in
[DOCUMENT_PREPARATION_GUIDE.md](DOCUMENT_PREPARATION_GUIDE.md). The editable draw.io source of the older class diagram is
`NetPackSys.drawio`.

## Query evaluation across days

`ResumableQueryRun` wraps the LLM client in a `ProviderGuard` (Decorator) that spaces the calls and notes when the
provider is unavailable. Each finished row is appended to a progress file, so a run stopped by a quota continues later
without scoring the failed request. See `eval/query-accuracy/README.md`.
