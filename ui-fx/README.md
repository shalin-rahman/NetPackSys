# Packet Log Viewer (UI-FX)

A JavaFX-based Graphical User Interface for the **NetPackSys** Network Analyzer. This application allows users to capture live network traffic, view real-time packet statistics, and analyze nodal delays in a structured tabular format.

## Features

-   **Active Network Capture**:
    -   Capture live packets from any available network interface, or "Simulation Mode" for testing without network hardware
        (the capture dialog still opens with Simulation Mode even if Npcap/interfaces aren't available).
        The dialog pre-selects the connected adapter (routable IPv4, up), shown bold green with "— connected"
        (`core.capture.AdapterRanking`, T20c); with none connected it falls back to the first capturable adapter.
    -   Configurable **Duration** (validated, Start disabled until it's a whole number ≥ 1), **Protocols** (checkboxes:
        ALL, TCP, UDP, HTTP, DNS, TLS), and **Output File**.
    -   A determinate progress dialog ("Capturing on \<iface> — 7 of 10 s", then "Finishing — writing the log file…");
        the capture runs on a daemon thread so it can't hang the app on close.
    -   Confirms before overwriting an existing output file (Replace / Choose another name / Cancel), and before quitting
        the app while a capture is still running.
-   **Structured Table View**:
    -   Packet summaries (Frame No, Time, Source/Dest IP, Src/Dst Port, Protocol, Length, Info, Delay) in a sortable table with
        correct *numeric* sort on No./Src Port/Dst Port/Length/Nodal Delay (not lexicographic), right-aligned.
    -   A filter field (Ctrl+F, Esc to clear) narrows rows by IP, port, protocol (application or TCP/UDP) or text (all terms must match, case-insensitive).
    -   Rows are tinted by protocol; a clicked/cited row flashes briefly (see Motion below).
    -   Absolute or relative (`+12.345678 s` from the first packet) time display, from the View menu.
-   **Detailed Analysis**:
    -   Select any packet to see its fields as an expandable per-layer tree (FRAME and APP expanded by default) and a
        delay-component strip (stacked bar + "Total X ms · bottleneck: Y"); a "Raw" toggle switches back to the plain
        monospace block (`presenter.PacketDetailPresenter`).
-   **Packet visuals** (T13f, `presenter.VisualModels` + `view.PacketVisuals`): above the tree, nested encapsulation boxes
    (FRAME outermost, APP innermost, with a one-line summary each) appear outer to inner; clicking one selects and
    expands that layer in the tree. Below it, a packet-journey lane `[src] Processing · Queuing · Transmission ·
    Propagation [dst]` replaces the stacked delay bar: widths are to scale (a non-zero segment is at least 3% wide), a dot
    travels it in 1.5 s, the bottleneck is underlined and pulses once in the warning color, and ↻ replays it.
-   **Answer pipeline strip** (T13f, `view.PipelineStrip`, Ask tab under the result badge): Question › Query › Validated ›
    Rows › Evidence › Claims checked, green when done, red where the answer stopped, grey after it, each with its detail
    as a tooltip. Clicking Query, Validated or Rows opens "How this answer was produced" at that part.
-   **Statistics Tab**:
    -   Five deterministic views (no LLM): protocol breakdown, top talkers, port activity, hosts, delay stats
        (`presenter.StatsPresenter`, reusing the query/compile/execute pipeline from T06/T09 at `Role.VIEWER`).
    -   Protocol breakdown counts TCP/UDP packets with no recognised application protocol as `TCP`/`UDP`.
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
-   **File menu**: Open Log… (Ctrl+O, `*.txt`), Reload (F5), Recent (last 5), Load demo scenario ▸, Export packets/alerts (CSV), View Log File, Exit.
-   **Demo scenarios** (File → Load demo scenario ▸ baseline / portScan22 / dnsBurst / slowTls): loads core's seeded
    `ScenarioDatasets` (seed 42, so a demo always looks the same) without a capture, via `presenter.ScenarioAdapter`.
    The rows feed the table and the Security, Statistics and Ask tabs exactly as a loaded log would (capture id `demo:<name>`).
    Synthetic data is always marked: the window title reads "Demo: <name> (synthetic data)", a `SYNTHETIC` badge shows in
    the status bar, and Reload / View Log File are disabled because there is no file.
-   **User Manual** (Help menu or F1):
    -   Opens the repository's `docs/USER_MANUAL.md` (copied onto the classpath by `pom.xml`), with a contents list and one section at a time.
-   **Feedback, errors and progress**:
    -   A status bar shows the loaded file/packet count and a transient message (success/info auto-clear after 8 s; warnings and
        errors stay and show their hint on click). Long operations (load, capture) run off the FX thread with visible progress.
    -   Every error a user sees comes from `presenter.UserMessages` — a plain-language title, what happened and what to do next,
        never a raw exception message or stack trace; full details are logged to `%h/.netpacksys/ui.log` (1 MB × 3 rotations) and
        available in an error dialog's collapsed "Details" section.
    -   A global uncaught-exception handler (covering the FX thread) logs and reports instead of silently dying.
    -   A live capture that fails partway (T16) shows a "Capture stopped early" warning with the packet count, and loads
        the partial log; it suggests checking the network adapter, even when nothing was recorded yet. A capture that
        can't start shows the cause's error (for example "Capture driver unavailable").
-   **Evidence replay** (T13g, `presenter.ReplayModel` + `view.ReplayPane`): Security → "Replay ▶" on a selected alert, or
    View → "Replay demo scenario" while a demo is loaded, opens a non-modal window. The hub (most frequent source) sits in
    the center with the targets on a circle (grouped by host past 24). Each packet's line flashes in its protocol color,
    and there are Play/Pause (Space), 0.5×–4× speed, a scrubber and a progress line. A replay runs at most 20 s at 1× and
    covers at most the first 500 packets. Clicking a target selects its first packet. Loading other data closes the window.
-   **LLM Settings** (Tools menu; T13e, T13i): edits the same `llm.properties` that the Ask client reads
    (`LlmConfig.locateFile`: `NPS_LLM_CONFIG`, else `./`, else the repo root `../`). A save rebuilds the Ask client,
    so the next question uses the new settings without a restart. A comma-separated `api_key_env` list and `fallback.N.*`
    profiles (T04h) survive a save; the key status shows the first set variable in the list. The Ask client fails over
    across them (`LlmClientFactory.fromEnvironment()`).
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

### T13d decisions where the spec left the exact approach open
-   **Demo rows carry no per-layer delays.** `ScenarioDatasets` sets only `totalDelayMs`, so the synthetic block has a
    `DELAY_SUMMARY` but no `ProcessingDelay`/… fields. The delay strip shows the total and no breakdown, and the Delay
    Analysis tab says so. Inventing component delays would be fake data.
-   **Table order**: demo records are sorted by timestamp, then frame number (the scenario lists the background rows
    first and the anomaly rows after them), so relative time starts at the earliest packet.
-   **Success message** comes from a new `UserMessages.demoLoaded` (CLAUDE.md: messages come only from `UserMessages`).
    That is one file outside T13d's listed Scope, plus one `UserMessagesTest` case.
-   **APP fields** are written sorted by key, and any tab or newline inside a value becomes a space, so the block stays one
    line per layer. A missing value is left out, never written as `null`.

### T13f decisions where the spec left the exact approach open
-   **Evidence chip detail** says "first rows only", not "first N only": the cap (50) lives in core's `EvidenceBundle` and
    isn't in `AskViewModel`, and T13f may not change either.
-   **Failure details**: Validated → "N issues"; anything whose rejection text starts with "Evidence database error" →
    "Evidence database error"; a REJECTED answer with no query → "No query produced"; any other ERROR → "LLM error".
    An LLM failure after the rows were fetched therefore stops at "Claims checked".
-   **Bottleneck without motion**: the bottleneck segment is also underlined in the warning color, so with Animations
    off (no pulse) the information is still on screen.
-   The old T13c delay-strip code in `PacketLogViewer` (`updateDelayStrip`/`growSegment`) was removed; the journey lane
    keeps its "Total X ms · bottleneck: Y" line.

## Known limitations (as of 2026-12-16)
-   Opening a very large log (about 250k packets) makes the window stop responding for a few minutes while the
    Delay Analysis tab lays out one text line per packet; it then recovers. Logs up to about 20k packets load in seconds.
-   A running capture can't be cancelled (a core limitation — `PacketAnalyzerApp.run()` has no cancellation hook).

## Roadmap (specs in `/specs`, run in this order)
| Spec | Adds |
|---|---|
| [T13](../specs/T13-ui-ask-panel.md) | **Ask** tab: questions about the capture, answers split into facts and interpretations with label badges, clickable `[E#]` citations, Viewer/Analyst role, "How this answer was produced", honest LLM error messages, a privacy confirmation before payload is sent to the LLM. Done. |
| [T13c](../specs/T13c-ui-analysis-views.md) | **Statistics** tab (protocol breakdown, top talkers, port activity, hosts, delay stats with charts; no LLM needed), port columns, per-layer field tree, per-packet delay breakdown. Done. |
| [T13d](../specs/T13d-ui-demo-scenarios.md) | File → Load demo scenario (baseline, portScan22, dnsBurst, slowTls), marked as synthetic data. Done. |
| [T13f](../specs/T13f-ui-packet-answer-visuals.md) | Animated packet journey, encapsulation boxes, answer-pipeline strip. Done. |
| [T13g](../specs/T13g-ui-evidence-replay.md) | Replay of an alert's or demo scenario's evidence in its own window. Done. |
| [T13i](../specs/T13i-llm-settings-apply.md) | LLM Settings and the Ask client read the same `llm.properties`; a save applies without restart. Done. |
| [T16](../specs/T16-capture-failure-propagation.md) | A capture that fails partway is reported ("Capture stopped early") and its partial log is loaded. Done. |
| [T20b](../specs/T20b-ui-review-fixes.md) | While a log, demo, capture or statistics view loads, Open, Reload, Recent and Load demo scenario are disabled; a stale load or statistics result is dropped; `run_admin.ps1` uses `java`/`mvn` from PATH; LLM config errors name the bad setting. Done. |
| [T20c](../specs/T20c-auto-select-connected-interface.md) | New Capture pre-selects the connected adapter (bold green, "— connected"); the CLI suggests it. Done. |

### UI conventions for new work
-   Logic goes in `presenter/` (plain Java, unit-tested, under the 90% coverage gate). `view/` classes and `PacketLogViewer` stay thin.
-   User-facing feedback follows T13b's "Feedback, errors and progress" section:
    -   the status bar for info, success and warnings; inline text for input mistakes;
    -   a dialog only for errors that stop an operation;
    -   no stack traces on screen (`presenter.UserMessages` maps exceptions to plain-language messages);
    -   confirmations only where data could be lost or sent off the machine.
-   Motion follows T13b's "Motion" section: everything goes through `ViewFormat.motionMillis(ms, animationsOn)`, honoring
    the View → Animations toggle; nothing may be shown only inside an animation.
