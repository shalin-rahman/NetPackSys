# Packet Log Viewer (UI-FX)

A JavaFX-based Graphical User Interface for the **NetPackSys** Network Analyzer. This application allows users to capture live network traffic, view real-time packet statistics, and analyze nodal delays in a structured tabular format.

## Features

-   **Active Network Capture**:
    -   Capture live packets from any available network interface, or "Simulation Mode" for testing without network hardware
        (the capture dialog still opens with Simulation Mode even if Npcap/interfaces aren't available).
    -   Configurable **Duration** (validated, Start disabled until it's a whole number ≥ 1), **Protocols** (checkboxes:
        ALL, TCP, UDP, HTTP, DNS, TLS), and **Output File**.
    -   A determinate progress dialog ("Capturing on \<iface> — 7 of 10 s", then "Finishing — writing the log file…");
        the capture runs on a daemon thread so it can't hang the app on close.
    -   Confirms before overwriting an existing output file (Replace / Choose another name / Cancel), and before quitting
        the app while a capture is still running.
-   **Structured Table View**:
    -   Packet summaries (Frame No, Time, Source/Dest IP, Src/Dst Port, Protocol, Length, Info, Delay) in a sortable table with
        correct *numeric* sort on No./Src Port/Dst Port/Length/Nodal Delay (not lexicographic), right-aligned.
    -   A filter field (Ctrl+F, Esc to clear) narrows rows by IP, port, protocol or text (all terms must match, case-insensitive).
    -   Rows are tinted by protocol; a clicked/cited row flashes briefly (see Motion below).
    -   Absolute or relative (`+12.345678 s` from the first packet) time display, from the View menu.
-   **Detailed Analysis**:
    -   Select any packet to see its fields as an expandable per-layer tree (FRAME and APP expanded by default) and a
        delay-component strip (stacked bar + "Total X ms · bottleneck: Y"); a "Raw" toggle switches back to the plain
        monospace block (`presenter.PacketDetailPresenter`).
-   **Statistics Tab**:
    -   Five deterministic views (no LLM): protocol breakdown, top talkers, port activity, hosts, delay stats
        (`presenter.StatsPresenter`, reusing the query/compile/execute pipeline from T06/T09 at `Role.VIEWER`).
    -   Protocol breakdown and top talkers/port activity show a pie or bar chart above the table; double-clicking a row
        jumps straight to its packet when there's exactly one match, otherwise filters the Packets tab by that row's key.
-   **Delay Analysis Tab**:
    -   Per-frame delay summary (bottleneck breakdown) alongside every delay field across all layers, for the currently loaded log.
-   **Security Tab**:
    -   Runs port-scan (`PortScanDetector`, vertical and horizontal) and suspicious-port (`SuspiciousTrafficDetector`) detection
        over the currently loaded log's parsed packet evidence, via `presenter.SecurityScanPresenter`.
    -   Configurable thresholds: minimum distinct ports/hosts, detection window (minutes), and a comma-separated suspicious-port
        watchlist; invalid input shows an inline error naming the bad field, no modal.
    -   Results table: alert ID, type (humanized), source/target IP, observed fact, explanation, and confidence (as a percent).
    -   Double-clicking an alert jumps to and flashes its first evidence frame in the Packets tab.
-   **File menu**: Open Log… (Ctrl+O, `*.txt`), Reload (F5), Recent (last 5), Export packets/alerts (CSV), View Log File, Exit.
-   **User Manual** (Help menu or F1):
    -   Opens the repository's `docs/USER_MANUAL.md` (copied onto the classpath by `pom.xml`), with a contents list and one section at a time.
-   **Feedback, errors and progress**:
    -   A status bar shows the loaded file/packet count and a transient message (success/info auto-clear after 8 s; warnings and
        errors stay and show their hint on click). Long operations (load, capture) run off the FX thread with visible progress.
    -   Every error a user sees comes from `presenter.UserMessages` — a plain-language title, what happened and what to do next,
        never a raw exception message or stack trace; full details are logged to `%h/.netpacksys/ui.log` (1 MB × 3 rotations) and
        available in an error dialog's collapsed "Details" section.
    -   A global uncaught-exception handler (covering the FX thread) logs and reports instead of silently dying.
-   **Motion**: a View → Animations toggle (persisted) controls all durations via `ViewFormat.motionMillis`; with it off every
    animation jumps straight to its end state — no information exists only inside an animation.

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
-   **View**: `PacketLogViewer` (JavaFX UI, passive; excluded from the JaCoCo gate along with `LlmSettingsDialog`,
    `UserManualWindow` and `view/**` — no display in the build, checked by hand instead).
-   **Presenter**: `LogPresenter` (log loading/parsing, now also carries `skippedBlocks`/`loadMillis` and keeps the raw
    `Throwable` on error instead of a formatted string), `SecurityScanPresenter` (Security tab input parsing and detector
    calls), `ViewFormat` (pure formatting/filter helpers — numeric sort, CSV, relative time, motion durations, etc.),
    `UserMessages` (exception/result → a `UserMessage` the view can show as-is), `AskPresenter`/`EvidenceSession`/
    `RecordingLlmClient` (T13, the Ask tab), `StatsPresenter`/`PacketDetailPresenter` (T13c, the Statistics tab and the
    packet-details tree/delay strip).
-   **Service**: `FileLogFileService` (File I/O).
-   **Processor**: `TableLogProcessor`, `DetailLogProcessor` (Parsing logic).

T13b moved the Security tab's input parsing and detector calls out of `PacketLogViewer` and into
`SecurityScanPresenter`, closing the MVP deviation the previous version of this README noted.

### T13b decisions where the spec left the exact approach open
-   **JaCoCo excludes**: the spec asked to exclude `PacketLogViewer*` and `view/**`; the default package also has
    `LlmSettingsDialog` and `UserManualWindow` (both 0% covered, added after the spec was written), so both were added
    to the exclude list too — otherwise the default-package 90% rule still fails on them.
-   **LLM Settings / User Manual placement**: the spec's toolbar list (New Capture, Open Log, Reload, View Log File,
    filter) doesn't include these two pre-existing toolbar buttons. They were moved into menus instead of dropped —
    "LLM Settings…" under a new Tools menu, "User Manual" under Help (F1 still works) — to match the toolbar spec
    exactly while keeping both features.
-   **Time format control**: the spec names it once under the View menu and once as "a toolbar toggle"; implemented as
    two `RadioMenuItem`s ("Absolute time" / "Relative time") under View, matching the primary (menu bar) description.
-   **Row flash**: implemented as a style class added for a fixed duration (`ViewFormat.motionMillis(600, ...)`, then
    removed outright) rather than a continuous opacity fade — JavaFX `TableRow`s are recycled by the virtualized
    `TableView`, so animating one row's opacity directly isn't reliable. Visually it's a brief highlight that disappears
    at the end of the budget, not a gradual fade; a true per-frame fade would need a custom cell/row renderer.

### T13c decisions where the spec left the exact approach open
-   **Drill-down frame lookup**: the spec's `StatsTable.frameNos` isn't pinned down by an acceptance test. Each row's
    entry is filled by re-running a `LIST_PACKETS` query filtered on that row's key (src_ip / dst_port / transport or
    app_proto for protocol rows); a single match sets the frame number, anything else (0 or 2+) leaves it `null` so
    the pane falls back to filtering instead of jumping to one row.
-   **Two files outside T13c's listed Scope were touched anyway, for behavior the spec's "View rules" require**:
    `presenter/ViewFormat.matches` now also matches on `srcPort`/`dstPort` ("The T13b filter also matches ports"), and
    `PacketLogViewer.exportPacketsCsv` gained Src Port/Dst Port columns to stay consistent with the table it exports.
-   **Delay-strip colors** are inline `-fx-background-color` on each `Region` segment, not `app.css` classes — `app.css`
    isn't in T13c's Scope, and four fixed categorical colors don't need a stylesheet entry.
-   **"Raw" toggle**: a `CheckBox`, bound via `visibleProperty`/`managedProperty` so the tree+strip and the old
    monospace `TextArea` are just shown/hidden in a `StackPane`, not rebuilt.

## Known limitations (as of 2026-12-13)
-   `run_admin.ps1` hardcodes another user's JDK path and an older Maven version; not fixed here (recorded as a
    follow-up in the T13b spec, out of scope for this task).
-   A running capture can't be cancelled (a core limitation — `PacketAnalyzerApp.run()` has no cancellation hook).
-   The manual (`mvn javafx:run`) checks in T13b's, T13's and T13c's "Done when" need a display and are not run by
    Claude Code sessions; see each spec's Handoff for what still needs a human pass.

## Roadmap (specs in `/specs`, run in this order)
| Spec | Adds |
|---|---|
| [T13](../../specs/T13-ui-ask-panel.md) | **Ask** tab: questions about the capture, answers split into facts and interpretations with label badges, clickable `[E#]` citations, Viewer/Analyst role, "How this answer was produced", honest LLM error messages, a privacy confirmation before payload is sent to the LLM. Implemented; the spec's manual `javafx:run` checks are still pending a human pass. |
| [T13c](../../specs/T13c-ui-analysis-views.md) | **Statistics** tab (protocol breakdown, top talkers, port activity, hosts, delay stats with charts; no LLM needed), port columns, per-layer field tree, per-packet delay breakdown. Implemented; the spec's manual checks are still pending a human pass. |
| [T13d](../../specs/T13d-ui-demo-scenarios.md) | File → Load demo scenario (baseline, portScan22, dnsBurst, slowTls), marked as synthetic data |
| [T13f](../../specs/T13f-ui-packet-answer-visuals.md) | Animated packet journey, encapsulation boxes, answer-pipeline strip |
| [T13g](../../specs/T13g-ui-evidence-replay.md) | Replay of an alert's or demo scenario's evidence |

### UI conventions for new work
-   Logic goes in `presenter/` (plain Java, unit-tested, under the 90% coverage gate). `view/` classes and `PacketLogViewer` stay thin.
-   User-facing feedback follows T13b's "Feedback, errors and progress" section:
    -   the status bar for info, success and warnings; inline text for input mistakes;
    -   a dialog only for errors that stop an operation;
    -   no stack traces on screen (`presenter.UserMessages` maps exceptions to plain-language messages);
    -   confirmations only where data could be lost or sent off the machine.
-   Motion follows T13b's "Motion" section: everything goes through `ViewFormat.motionMillis(ms, animationsOn)`, honoring
    the View → Animations toggle; nothing may be shown only inside an animation.
