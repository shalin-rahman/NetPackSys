# Packet Log Viewer (UI-FX)

A JavaFX-based Graphical User Interface for the **NetPackSys** Network Analyzer. This application allows users to capture live network traffic, view real-time packet statistics, and analyze nodal delays in a structured tabular format.

## Features

-   **Active Network Capture**: 
    -   Capture live packets from any available network interface.
    -   "Simulation Mode" for testing without network hardware.
    -   Configurable **Duration**, **Protocols** (e.g., TCP, HTTP, TLS), and **Output File**.
-   **Structured Table View**: 
    -   Displays packet summaries (Frame No, Time, Source/Dest IP, Protocol, Length, Info, Delay) in a sortable table.
-   **Detailed Analysis**:
    -   Select any packet to view its full raw content and detailed breakdown.
-   **Delay Analysis Tab**:
    -   Per-frame delay summary (bottleneck breakdown) alongside every delay field across all layers, for the currently loaded log.
-   **Security Tab**:
    -   Runs port-scan (`PortScanDetector`, vertical and horizontal) and suspicious-port (`SuspiciousTrafficDetector`) detection over the currently loaded log's parsed packet evidence.
    -   Configurable thresholds: minimum distinct ports/hosts, detection window (minutes), and a comma-separated suspicious-port watchlist.
    -   Results table: alert ID, type, source/target IP, observed fact, explanation, and confidence.
-   **User Manual** (toolbar button or F1):
    -   Opens the repository's `docs/USER_MANUAL.md` (copied onto the classpath by `pom.xml`), with a contents list and one section at a time.
-   **Log Management**:
    -   Automatically loads the latest capture.
    -   "View Log File" button to open the raw text log in your system editor.

## Requirements

-   **Java 21+**
-   **Maven**
-   **Npcap** (for Windows) or **libpcap** (for Linux/macOS) installed for live capture.
-   **Administrator Privileges** are required for live network capture.

## Running the Application

### Option 1: Live Capture (Recommended)
To capture packets from a real network interface, you must run the application as Administrator. A helper script is provided:

```powershell
.\run_admin.ps1
```
*Accept the UAC prompt to launch the analyzer with elevated privileges.*

### Option 2: Maven (Development/Simulation)
If you only need to run "Simulation Mode" or view existing logs:

```powershell
mvn clean javafx:run
```

## Architecture

Refactored using **SOLID** principles and the **Model-View-Presenter (MVP)** pattern:
-   **Model**: `PacketRecord` (Immutable data carrier).
-   **View**: `PacketLogViewer` (JavaFX UI, passive).
-   **Presenter**: `LogPresenter` (Orchestrates logic).
-   **Service**: `FileLogFileService` (File I/O).
-   **Processor**: `TableLogProcessor`, `DetailLogProcessor` (Parsing logic).

Note: the Security tab calls `core.security.PortScanDetector`/`SuspiciousTrafficDetector` directly from
`PacketLogViewer` (the View) over the `List<PacketEvidence>` rows `LogPresenter.LogData` now also carries
(parsed via `TabRowLogImporter`), rather than through a presenter method — a deviation from the MVP split
above, done ahead of a dedicated spec for this UI surface.
T13b moves this into a `SecurityScanPresenter`.

## Known limitations (as of 2026-12-13)
These are in the current code; each one is fixed by the spec in brackets.
-   Table columns sort as text, so No. 10 sorts before 2 (T13b).
-   No Open Log, filter or status bar; on startup the viewer only loads `packet_analysis_log.txt` from the working directory (T13b).
-   A capture overwrites an existing log without asking, and there's no countdown while it runs (T13b).
-   Without Npcap, the capture dialog doesn't open at all, so Simulation Mode can't be reached (T13b).
-   A failed live capture is reported as "Capture Finished Successfully — 0 packets", because core only prints the failure
    to the console (T13b adds a pre-flight interface check and a warning for 0 packets).
-   Error messages show the raw exception text; logs load on the UI thread, so big files freeze the window (T13b).

## Roadmap (specs in `/specs`, run in this order)
| Spec | Adds |
|---|---|
| [T13b](../../specs/T13b-ui-polish.md) | Stylesheet, menu bar and toolbar, packet filter, numeric sorting, status bar, Open Log / Recent / Reload, CSV export, relative time; friendly errors (`UserMessages`), progress for every long operation, confirmations before overwriting a log or quitting mid-capture, `~/.netpacksys/ui.log`; JavaFX view classes excluded from the JaCoCo gate |
| [T13](../../specs/T13-ui-ask-panel.md) | **Ask** tab: questions about the capture, answers split into facts and interpretations with label badges, clickable `[E#]` citations, Viewer/Analyst role, "How this answer was produced", honest LLM error messages, a privacy confirmation before payload is sent to the LLM |
| [T13c](../../specs/T13c-ui-analysis-views.md) | **Statistics** tab (protocol breakdown, top talkers, port activity, hosts, delay stats with charts; no LLM needed), port columns, per-layer field tree, per-packet delay breakdown |
| [T13d](../../specs/T13d-ui-demo-scenarios.md) | File → Load demo scenario (baseline, portScan22, dnsBurst, slowTls), marked as synthetic data |

### UI conventions for new work
-   Logic goes in `presenter/` (plain Java, unit-tested, under the 90% coverage gate). `view/` classes and `PacketLogViewer` stay thin.
-   User-facing feedback follows T13b's "Feedback, errors and progress" section:
    -   the status bar for info, success and warnings; inline text for input mistakes;
    -   a dialog only for errors that stop an operation;
    -   no stack traces on screen;
    -   confirmations only where data could be lost or sent off the machine.
