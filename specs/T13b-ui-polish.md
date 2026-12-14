# T13b — UI polish and usability baseline (ui-fx)
Status: DONE | Depends: T00, T14 | RQ: – (enables RQ3 usability) | Size: M

## Goal
Make the existing viewer look and behave like a standard, professional packet analyzer through small
changes: one stylesheet, a toolbar with a status bar, a packet filter, numeric sorting, and fixes for the
current rough edges. It also prepares the shared pieces (`selectFrame`, CSS classes, coverage excludes)
that T13's Ask panel builds on.

## Scope
- Create: `src/ui-fx/resources/app.css`, `src/ui-fx/resources/nps_icon.png` (copy of root `nps_icon.png`),
  `src/ui-fx/presenter/ViewFormat.java` (pure formatting/filter helpers, no JavaFX types),
  `src/ui-fx/presenter/SecurityScanPresenter.java` (moves the input parsing and detector calls out of the view),
  `src/ui-fx/presenter/UserMessages.java` (exception and result → friendly message; used by every later UI task)
- Modify: `src/ui-fx/PacketLogViewer.java`, `src/ui-fx/pom.xml` (resources dir and JaCoCo excludes only),
  `src/ui-fx/presenter/LogPresenter.java` (`LogData` also carries `skippedBlocks` from `TabRowLogImporter.Result` and `loadMillis`;
  `LogData.error` keeps the `Throwable` so the view can call `UserMessages.fromException`), `src/ui-fx/README.md` (features and architecture notes)
- Create tests: `src/ui-fx/tests/presenter/ViewFormatTest.java`, `src/ui-fx/tests/presenter/SecurityScanPresenterTest.java`,
  `src/ui-fx/tests/presenter/UserMessagesTest.java`; update `LogPresenterTest` for the new `LogData` fields
- Out of scope: the Ask panel (T13), statistics, layer tree, ports and delay breakdown (T13c), demo scenarios (T13d), a dark theme, new core
  logic, any new dependency, a JaCoCo version bump, `run_admin.ps1` (it hardcodes another user's JDK path
  `C:\Users\HabiburRahmanShalin\.jdks\...` and Maven 3.9.11: record this as a follow-up, don't fix it here).
- Run `mvn -q install -DskipTests` at root first.

## Review findings this task addresses (2026-12-13 UI review)
| # | Finding (current code) | Fix in this task |
|---|---|---|
| F1 | Colors are inline `setStyle` hex values; "Run Security Scan" is red, which signals a destructive action | `app.css`, one accent color, `.button-primary` |
| F2 | String columns sort lexicographically: No. `10` sorts before `2`, and Length/Delay sort wrong too | numeric comparator, right-aligned numbers |
| F3 | No way to open a different log; startup hardcodes `packet_analysis_log.txt` relative to the working directory | Open Log… (FileChooser), Reload |
| F4 | No search/filter over packets | filter field (FilteredList over SortedList) |
| F5 | No status: which file, how many packets, what time span | status bar and window title showing the file name |
| F6 | Raw content and delay text use a proportional font | `.mono` class |
| F7 | A load error is written into the Packet Details pane, and the Delay text and alerts from the previous log stay on screen | clear every tab; error goes to the status bar and an Alert |
| F8 | If `Pcaps.findAllDevs()` throws (no Npcap), the capture dialog never opens, so Simulation Mode is unreachable | dialog still opens with Simulation Mode and a hint |
| F9 | A bad Duration silently becomes 10; capture thread is non-daemon (the app can hang on close); progress is a static Alert | validate (Start disabled), daemon thread, indeterminate ProgressBar |
| F10 | Icon is loaded from the cwd-relative path `../../nps_icon.png`, and the FileInputStream is never closed | classpath resource `/nps_icon.png` |
| F11 | Security tab: parsing and validation live in the view (the MVP deviation noted in the README); errors don't say which field; the type shows the enum name; confidence shows as `0.85` | `SecurityScanPresenter`, humanized output |
| F12 | Empty tables show JavaFX's default "No content in table" | meaningful placeholders |
| F14 | No way to export what's on screen | Export CSV for the filtered packets and the alerts |
| F15 | The capture dialog's Protocols field is free text, so typos only fail later | checkboxes (ALL, TCP, UDP, HTTP, DNS, TLS) |
| F16 | No recent-files list; only absolute timestamps | Recent files (last 5), and an absolute/relative time toggle |
| F17 | On first start, with no log yet, the user sees "Error loading log" | an INFO empty state, not an error |
| F18 | Error text is a raw `e.getMessage()` (e.g. `Unexpected error: null`), with no cause and no next step | `UserMessages`: what happened, likely cause, what to do |
| F19 | A failed live capture is only printed to stderr by core (`PacketAnalyzerApp`), so the UI reports "Capture Finished Successfully — 0 packets" | a pre-flight interface check, and a WARNING with likely causes for 0 packets |
| F20 | A capture silently overwrites an existing log (`FileOutputWriter` opens with append=false); closing the window mid-capture gives no warning | confirmations C1 and C2 |
| F21 | Progress isn't shown: logs load on the FX thread (UI freezes on big files); the capture dialog has no countdown | async load, determinate capture progress, a busy status bar |
| F22 | Exceptions in event handlers and background threads go unreported or only to stderr; nothing is logged for support | a global handler and a log file |
| F13 | `mvn verify`'s per-PACKAGE 90% gate can't pass for JavaFX view code (PacketLogViewer is at about 0%) | JaCoCo `<excludes>` for view classes (user decision 2026-12-13) |

## Contract
```java
final class ViewFormat {   // package presenter, all static, no JavaFX imports
  static Comparator<String> numericComparator();      // parses the leading number ("1.5 ms" -> 1.5); blank/non-numeric sort last
  static boolean matches(PacketRecord r, String query); // case-insensitive; whitespace-separated terms ALL must match
                                                        // somewhere in frameNo|srcIp|dstIp|protocol|info; blank query -> true
  static String protocolStyleClass(String protocol);   // "proto-tcp|proto-udp|proto-dns|proto-http|proto-tls", else "proto-other"; null-safe
  static String statusLine(String fileName, int shown, int total, String firstTs, String lastTs);
      // "<file> · <total> packets" + (shown<total ? " (showing <shown>)" : "") + (firstTs!=null ? " · <firstTs> → <lastTs>" : "")
      // total==0 -> "<file> · no packets"
  static String humanize(AlertType t);                 // PORT_SCAN -> "Port scan", SUSPICIOUS_TRAFFIC -> "Suspicious traffic"
  static String percent(double confidence);            // 0.853 -> "85%"
  static String toCsv(List<String> header, List<List<String>> rows); // RFC 4180: quote a field holding , " CR or LF;
                                                                       // double inner quotes; CRLF line ends
  static String relativeTime(String ts, String firstTs); // ISO-8601 instants -> seconds since first, "+12.345678 s";
                                                         // unparseable -> ts unchanged
  static String protocolsCsv(Set<String> checked);       // empty or contains "ALL" -> "ALL", else sorted CSV for Config.parseProtocols
  static long motionMillis(long ms, boolean animationsOn); // animationsOn ? max(ms, 0) : 0  (see "Motion")
}
final class UserMessages {   // package presenter, pure, no JavaFX types
  enum Operation { STARTUP, LOAD_LOG, LIST_INTERFACES, CAPTURE, OPEN_EXTERNAL, EXPORT, SECURITY_SCAN, STATS, ASK }
  enum Level { INFO, SUCCESS, WARNING, ERROR }
  record UserMessage(Level level, String title, String what, String hint, String details) {}
      // title: 2–5 words; what: one sentence saying what failed, in the user's terms; hint: the next step;
      // details: "<SimpleClassName>: <message>", single line, at most 300 chars, never a stack frame ("\tat ")
  static UserMessage fromException(Operation op, Throwable t);
  static UserMessage loadResult(String fileName, int packets, int skippedBlocks, long millis);
  static UserMessage captureResult(long packets, int durationSec, String protocolsCsv, String outFile);
  static String fileSize(long bytes);                  // 0 -> "0 B", 1536 -> "1.5 KB", 2_400_000 -> "2.3 MB" (1024-based, 1 decimal, Locale.ROOT)
}
```
`fromException` walks the cause chain (at most 10 levels, stops on a cycle) and uses the **most specific known** type it
finds. If none is known, the result is ERROR "Unexpected error", with the hint "Details were written to `<log file>`; include them if you report this".

| Found in chain | Level · title | Hint (gist) |
|---|---|---|
| `NoSuchFileException`, `FileNotFoundException` | ERROR · File not found | check the path or pick the file again with Open Log |
| `AccessDeniedException` | ERROR · Permission denied | the file is open in another program, or choose a folder you can write to |
| other `IOException` (not a network one below) | ERROR · Couldn't read/write the file | check the path and free disk space |
| `PcapNativeException`, or an `UnsatisfiedLinkError`/`NoClassDefFoundError` naming pcap/wpcap/Packet | ERROR · Capture driver unavailable | install Npcap (WinPcap-compatible mode), run as Administrator, or use Simulation Mode |
| `SQLException` | ERROR · Evidence database error | reload the log; check free space in the temp folder |
| `LlmException` 401/403 | ERROR · API key rejected | check `NPS_LLM_API_KEY` (User environment), then restart the app |
| `LlmException` 404 | ERROR · Model not found | check `NPS_LLM_MODEL` |
| `LlmException` 429 | WARNING · Rate limit reached | wait about a minute, then ask again |
| `LlmException` 5xx | WARNING · LLM provider unavailable | the provider is having problems; try again later |
| `ConnectException`, `UnknownHostException` | ERROR · Can't reach the LLM provider | check the internet connection or proxy |
| `HttpTimeoutException` | WARNING · LLM took too long | try again or ask a narrower question |
| `IllegalStateException` whose message contains `NPS_LLM_` | ERROR · LLM not configured | names the missing variable, then restart the app |
| `InterruptedException`, `CancellationException` | INFO · Cancelled | – |
| `OutOfMemoryError` | ERROR · Not enough memory | try a smaller log or start with a larger `-Xmx` |

`loadResult`: 0 packets and 0 skipped → WARNING "No packets found", hint "This file doesn't look like a NetPackSys log (tab-row
format)". Skipped > 0 → WARNING "Loaded n packets, skipped k unreadable blocks". Otherwise SUCCESS "Loaded 1,234 packets from
<file> in 0.8 s". `captureResult`: 0 packets → WARNING "Capture finished but recorded no packets", hint "No <protocols> traffic in
<d> s, the wrong interface, or missing capture permission — try ALL, a longer duration, or run as Administrator". Otherwise SUCCESS.

## Feedback, errors and progress (conventions for T13b and every later UI task)
- **Channels, by severity, and nothing else:**
  - Status bar for INFO and SUCCESS (✓ or ℹ, auto-clears after 8 s).
  - Status bar for WARNING (⚠, stays until the next operation; clicking it shows the hint).
  - Inline red text next to the field for input validation (no modal).
  - Error dialog only for an ERROR that stopped the operation the user asked for. It shows title, what and hint, plus a
    collapsed "Details" section (`details` plus a Copy button). A stack trace never appears in the UI.
- **Logging:** java.util.logging `FileHandler` at `%h/.netpacksys/ui.log` (1 MB × 3 rotations). Every caught exception is logged there
  with its stack trace before it becomes a `UserMessage`.
- **Global safety net:** `Thread.setDefaultUncaughtExceptionHandler` (which also covers the FX thread) logs the exception and shows the
  error dialog for `fromException(STARTUP, t)`. The app keeps running.
- **Progress:** anything that can take more than about 200 ms runs in a daemon `Task`. While it runs:
  - the status bar shows a small spinner and the operation name ("Loading packet_analysis_log.txt…");
  - actions that would conflict are disabled, with a tooltip saying why ("Disabled while a capture is running");
  - completion always ends in a message (SUCCESS, WARNING or ERROR). The UI never ends silently.
- **Loading** (startup, Open, Reload, Recent) is async. The table placeholder shows "Loading…" with a `ProgressIndicator`, and the result
  goes to `loadResult`. If the default log is missing at startup, show the INFO empty state, not an error (F17).
- **Capture:**
  - **Pre-flight (live interfaces only):** open the chosen `PcapNetworkInterface` with `openLive(65536, PROMISCUOUS, 10)` and close it
    straight away. If that fails, show the `fromException(CAPTURE, e)` dialog and don't start (F19).
  - **Progress dialog:** a *determinate* `ProgressBar` (elapsed / duration, 1 s `Timeline`) reading "Capturing on <iface> — 7 of 10 s".
    After the duration it switches to indeterminate "Finishing — writing the log file…". It also states "A running capture can't
    be cancelled" (a core limitation; see the README's excluded items).
  - The result goes to `captureResult`. The completion dialog with "View Log File" stays only for SUCCESS; a WARNING uses the warning
    dialog with its hint.
- **Confirmations, only where data is lost or an action can't be undone:**
  - C1: the capture output file already exists → "Replace packet_analysis_log.txt? It's 2.3 MB, last modified 13 Dec 10:42. The
    current log will be overwritten." Buttons: Replace / Choose another name… / Cancel (default).
  - C2: closing the window while a capture runs → "A capture is still running (7 s left). Quit now? The log file may be incomplete."
    Buttons: Keep running (default) / Quit.
  - Export overwrite relies on the FileChooser's own overwrite prompt; don't add a second one.
  - No confirmation for actions that lose nothing (loading another log, running a scan, asking a question), to avoid confirmation fatigue.
- **Wording:** plain language and the user's terms ("log file", "capture", not "IOException"/"Task"). Say what happened, then what to
  do. Never blame the user, and never use "Error: null".

## Motion (conventions for T13b and every later UI task; added 2026-12-13)
Animation is used only to show where something went or how real data unfolds. It never stands in for progress the app can't
measure, and it never decorates.
- **One switch:** View → "Animations" (a `CheckMenuItem`, default on, stored with `java.util.prefs.Preferences`). JavaFX 21 has no
  OS reduced-motion API, so this toggle is the only control. Every duration goes through `ViewFormat.motionMillis(ms, on)`.
  With animations off, a view jumps straight to its final frame: no information may exist only inside an animation.
- **Budgets:** UI feedback ≤ 300 ms (fades, flashes); data reveals ≤ 1.5 s; anything longer is a replay that the user starts
  and can pause (T13f). Use only `Timeline`/`FadeTransition`/`ScaleTransition` from javafx-graphics, with no new dependency.
- **Never block input:** an animation never disables a control, and a new action stops the running animation (`stop()`) and
  jumps to the end state.
- **Applied in T13b:** (1) `selectFrame` flashes the selected row with the `.row-flash` class, then fades it over 600 ms (the only
  feedback over 300 ms, because the user must find the row after a tab switch); (2) status-bar messages fade in over 150 ms, and
  the 8 s auto-clear fades out over 300 ms. Later UI tasks reuse the switch and budgets; T13f adds the data visualizations.

```java
final class SecurityScanPresenter {
  record ScanResult(List<SecurityAlert> alerts, String error /* null when ok */) {}
  ScanResult scan(String minPorts, String minHosts, String windowMinutes, String watchlist, List<PacketEvidence> rows);
      // each numeric field must be a whole number >= 1, otherwise error = "<Field label> must be a whole number ≥ 1"
      // watchlist: comma-separated, blanks/spaces ignored, each entry 1..65535, else error names the bad entry
      // on error: alerts empty and no detector runs
}
```
View rules (PacketLogViewer, not unit-tested and excluded from coverage, so check them manually):
- **Stylesheet:** the Scene loads `/app.css`; PacketLogViewer has no `setStyle(` calls left. Palette: neutral greys,
  one accent (`#1565c0`) for `.button-primary` (New Capture, Run Security Scan, later T13's Ask), and red only for errors.
  Classes: `.mono`, `.status-bar`, `.section-title`, `.proto-*` (subtle row tints, selection color still wins),
  `.badge`, `.badge-ok|warn|error|muted` (defined now; T13 uses them), and `.row-flash` (the accent at low opacity, see "Motion").
- **Menu bar** above the toolbar: File (Open Log…, Recent ▸, Export packets (CSV)…, Exit), Capture (New Capture…), View (Absolute/Relative time, Animations),
  Help (About: app name, version and the core artifact version). Every toolbar action also appears in a menu.
- **Toolbar** (left to right): New Capture (Ctrl+N) · Open Log… (Ctrl+O, `*.txt`) · Reload (F5) · View Log File · spacer ·
  filter field (Ctrl+F, prompt "Filter: IP, protocol, text…", clear button or Esc to clear). Each button has a tooltip.
- **Packets table:** `SortedList(FilteredList(records))` bound to the comparator property; No., Length and Nodal Delay use
  `numericComparator()` and are right-aligned; `CONSTRAINED_RESIZE_POLICY` lets Info take the slack; Info cells show a
  tooltip with the full text; the row factory adds `protocolStyleClass`. Placeholder:
  "No packets loaded — use New Capture (Ctrl+N) or Open Log (Ctrl+O)". Filtering to zero rows shows "No packets match the filter".
- **Shared helper** `void selectFrame(long frameNo)`: switch to the Packets tab; if the row is filtered out, clear the filter;
  then select the row and `scrollTo` it, then flash it (see "Motion"). T13 reuses this helper for citations.
- **Status bar** (bottom) shows `statusLine(...)` and updates on load and on filter change. Window title: `NetPackSys — <file name>`.
- **Details and Delay** text areas use `.mono`; section labels use `.section-title`.
- **Security tab:** calls `SecurityScanPresenter`; an error shows the message inline in red below the form, not as a modal.
  Columns: Type = `humanize`, Confidence = `percent`, right-aligned. A count label reads "N alerts". Placeholders:
  "No alerts yet — run a scan" before a scan, "No alerts for these thresholds" after an empty scan.
  Double-clicking an alert calls `selectFrame(evidenceFrameNos.get(0))`.
- **Capture dialog:** if `findAllDevs` throws, the dialog still opens with only "Simulation Mode" and a muted hint
  "Live interfaces unavailable (Npcap missing or not Administrator)". Start is disabled while Duration isn't a whole
  number ≥ 1. The progress dialog shows an indeterminate `ProgressBar`. The capture thread is a daemon.
- **Load:** a failure clears the packets, details, both delay areas, the alerts and the filter, then shows the error in the
  status bar and an error Alert. The last loaded path is remembered so Reload uses it.
- **Export:** File → "Export packets (CSV)…" writes the *filtered, sorted* rows with the visible columns; the Security tab
  gets "Export alerts (CSV)…". Both go through `toCsv` and a FileChooser, and the status bar confirms "Exported n rows to <file>".
- **Capture dialog protocols:** checkboxes (ALL, TCP, UDP, HTTP, DNS, TLS) feed `protocolsCsv`. Checking ALL clears the others,
  and checking any other box clears ALL.
- **Recent files:** File → Recent (last 5 opened paths, newest first, stored with `java.util.prefs.Preferences`). Picking one
  whose file no longer exists removes it and shows the error in the status bar.
- **Time format:** a toolbar toggle switches between "Absolute" and "Relative" time; relative uses `relativeTime` against the first frame.
- **Icon:** `getResourceAsStream("/nps_icon.png")` inside try-with-resources; if missing, run without an icon.
- **pom:** add `<resources><resource><directory>resources</directory></resource></resources>` (the source dir is `.`).
  In the JaCoCo plugin `<configuration>`, add `<excludes>` for `PacketLogViewer*` and `view/**`.

## Acceptance tests
`ViewFormatTest`
1. `numericComparator`: "2" < "10"; "1.5 ms" < "12 ms"; "" and "n/a" sort after every number.
2. `matches`: blank query → true; "dns 8.8" matches a DNS row to 8.8.8.8 but not a TCP row to 8.8.8.8 (AND); case-insensitive; frameNo "42" matches.
3. `protocolStyleClass`: "TCP"/"tls" map to their classes; "ICMP" and null map to "proto-other".
4. `statusLine`: the full form, the "(showing n)" suffix only when filtered, total 0 → "no packets", null timestamps leave out the range.
5. `humanize` covers both AlertType values; `percent(0.853)` = "85%", `percent(1.0)` = "100%".
6. `toCsv`: a plain row; a field holding `,` and `"` is quoted with doubled quotes; an embedded newline is quoted; a header-only call gives one line.
7. `relativeTime`: the first packet gives "+0.000000 s"; 1.5 s later gives "+1.500000 s"; an unparseable ts comes back unchanged.
   `protocolsCsv`: {} and {"ALL","TCP"} give "ALL"; {"TLS","DNS"} gives "DNS,TLS".
8. `motionMillis`: (300, true) → 300; (300, false) → 0; (-5, true) → 0.

`UserMessagesTest`
1. One case per row of the mapping table (parameterized): the expected level and title. A `RuntimeException` wrapping a
   `NoSuchFileException` maps to "File not found" (cause chain); a self-referencing cause doesn't loop.
2. An unknown exception → "Unexpected error" with the log path in the hint. `details` never contains "\tat " or a newline and
   is at most 300 chars; a null message gives "<Class>: (no message)", never "null".
3. `loadResult`: the 0/0 WARNING, the skipped WARNING, and SUCCESS with "1,234 packets" and "0.8 s".
4. `captureResult`: the 0-packet WARNING mentions the protocols and duration; > 0 gives SUCCESS.
5. `fileSize` boundaries: 0, 1023, 1024, 1536, 2_400_000.

`LogPresenterTest` (updated): a missing file → `LogData.error` keeps a `NoSuchFileException`; a log with one garbage block → `skippedBlocks == 1`.

`SecurityScanPresenterTest` (evidence fixture: one source hitting ≥ 3 ports, plus one packet to port 4444)
1. Valid input with low thresholds → alerts from both detectors, error null.
2. `minPorts = "abc"` → error names "Min distinct ports", and alerts are empty.
3. `windowMinutes = "0"` → error; watchlist `" 23 , ,4444 "` → accepted.
4. Watchlist `"23,70000"` → error names `70000`.

## Done when
- [x] `mvn -q test -Dtest=ViewFormatTest+SecurityScanPresenterTest+UserMessagesTest+LogPresenterTest` green (in `src/ui-fx`)
- [x] `mvn -q test` in `src/ui-fx`: the pre-task total plus every new case (at least 19; UserMessagesTest is parameterized), no failures; root `mvn test` unchanged (156)
- [x] `mvn verify` in `src/ui-fx` passes the 90% gate with the view excluded. If JaCoCo 0.8.11 *errors* on JDK 25
      rather than reporting coverage, stop and ask the user before bumping it (T00 Handoff)
- [x] `grep -c "setStyle(" src/ui-fx/PacketLogViewer.java` = 0
- [x] Manual (`mvn javafx:run`): Open Log works; the filter narrows rows and the status bar shows "(showing n)"; No. sorts 1,2,…,10;
      the capture dialog opens even without Npcap; double-clicking an alert selects its frame; loading a missing file clears every tab;
      the CSV export of a filtered view opens in Excel with the right row count; Recent and the time toggle work
- [x] Manual, feedback: (a) first start with no log → INFO empty state, no error; (b) open a non-NetPackSys .txt → "No packets found";
      (c) start a capture onto an existing log → C1 confirm; Cancel keeps the file; (d) close during a sim capture → C2 confirm;
      (e) the capture dialog counts down 1..10 s then shows "Finishing"; (f) live capture without Npcap/admin → the pre-flight
      dialog names Npcap/Administrator, no capture starts; (g) a thrown test exception in a handler → error dialog, app
      keeps running, stack trace in `~/.netpacksys/ui.log`; (h) no message anywhere shows "null" or a stack frame
- [x] Manual, motion: double-clicking an alert flashes the target row; status messages fade; with View → Animations off, both
      happen instantly, and the setting survives a restart

## Context
`src/ui-fx/PacketLogViewer.java` (read it whole: this task restructures it), `src/ui-fx/presenter/LogPresenter.java`,
`src/ui-fx/model/PacketRecord.java`, `src/ui-fx/pom.xml`, `src/core/security/{SecurityAlert,AlertType}.java`,
and grep for the `PortScanDetector`/`SuspiciousTrafficDetector` constructors, `core.llm.LlmException` (statusCode),
`TabRowLogImporter.Result` (record header) and `src/ui-fx/tests/presenter/LogPresenterTest.java`.

## Handoff
- 2026-12-13 (spec-only session): created from the review of the whole UI (F1–F13), then extended with F14–F16 (CSV export,
  protocol checkboxes, recent files, relative time) after checking every core capability against the UI. Excluded items and
  their reasons are in `specs/README.md` under the T13c/T13d note.
- 2026-12-13 (third pass, same session): the user asked that every operation explain itself. Added F17–F22, `UserMessages`
  (an exception → message mapping table that later UI tasks share), the "Feedback, errors and progress" conventions
  (channels, logging to `~/.netpacksys/ui.log`, global handler, async load, determinate capture progress, confirmations
  C1/C2) and `UserMessagesTest`. The capture pre-flight works around core reporting a failed live capture only to stderr.
- 2026-12-13 (motion pass, spec-only): the user asked for small animations that help users visualize. Added the "Motion"
  conventions (View → Animations toggle, duration budgets, no information that exists only inside an animation),
  `ViewFormat.motionMillis` plus test 8, the `selectFrame` row flash and the status-bar fades. The data visualizations are in T13f.
  Also fixed a missing opening fence before `SecurityScanPresenter`, which had made the rest of this spec render as code.
- 2026-12-14 (implementation session): built per Contract and Scope. New `ViewFormat`, `SecurityScanPresenter`, `UserMessages`
  (all in `presenter/`, no JavaFX types); `LogPresenter.LogData` now carries `skippedBlocks`/`loadMillis` and keeps the raw
  `Throwable` as `error` instead of a formatted `errorMessage` string (updated `LogPresenterTest` and the one caller in
  `PacketLogViewer` accordingly). `src/ui-fx/resources/app.css` and a copy of `nps_icon.png` added; `pom.xml` picks up
  `resources/` and excludes `PacketLogViewer*`, `LlmSettingsDialog*`, `UserManualWindow*`, `view/**` from the JaCoCo check
  (see the three deviations recorded in `src/ui-fx/README.md`'s "T13b decisions where the spec left the exact approach
  open" — wider JaCoCo excludes than the spec listed, LLM Settings/User Manual moved from toolbar into menus, time-format
  toggle implemented as View-menu radio items, and the row flash as a timed highlight rather than a continuous fade).
  `PacketLogViewer.java` was rewritten in place: menu bar, toolbar with filter (Ctrl+F/Esc), numeric-sorted/right-aligned
  columns with protocol row tints, status bar (file status + fading transient message), Open Log/Reload/Recent (last 5,
  `java.util.prefs`), CSV export (packets + alerts), absolute/relative time, capture dialog with protocol checkboxes and
  duration validation, pre-flight interface check (F19), determinate capture progress → "Finishing" indeterminate phase,
  C1 (overwrite) and C2 (quit mid-capture) confirmations, daemon capture/load threads, async loading with an INFO empty
  state when the startup log is missing, a `java.util.logging.FileHandler` at `%h/.netpacksys/ui.log` (1 MB × 3) plus a
  global uncaught-exception handler, and the View → Animations toggle gating all motion via `ViewFormat.motionMillis`.
  - Tests: `ViewFormatTest` 12, `SecurityScanPresenterTest` 4, `UserMessagesTest` 29 (18 parameterized rows + 11 others —
    more than the Contract's mapping table rows because some rows split by statusCode, e.g. 401/403 and 500/503 for
    `LlmException`), `LogPresenterTest`
    4 (2 rewritten, net +0 since 2 old cases were replaced in place). ui-fx total: 52 → **97** (+45). Root unchanged at
    **171** (the 156 baseline named in this file's Done-when predates later tasks; root's own Handoffs show 171 as current).
    `mvn verify` in `src/ui-fx`: all coverage checks met.
  - 2026-12-14 (manual verification pass, with the user, on their machine, elevated via a scratch PowerShell script
    since `run_admin.ps1`'s hardcoded JDK/Maven paths are for a different user — see the known-limitations note):
    all three manual Done-when boxes confirmed — Open Log, numeric sort, filter + "(showing n)", Recent, time toggle,
    Export (packets and alerts CSV, row counts correct), security scan (0-alerts and populated cases), double-click
    alert → flash, missing/non-log file → "No packets found" + cleared tabs, C1 (replace/cancel, file size + mtime
    shown) and C2 (keep running/quit, seconds-left shown) confirmations, Animations toggle persisting across a
    restart, and LLM Settings (Tools menu) saving and reopening with its values (closes T13e's last open item too).
  - Two real bugs found and fixed during that pass, both now covered by the manual checklist above:
    1. `Pcaps.findAllDevs()` throws `UnsatisfiedLinkError`/`NoClassDefFoundError` (not pcap4j's own
       `PcapNativeException`) when the native capture library can't load at all, e.g. Npcap not installed — the
       original `catch (PcapNativeException e)` missed this, so the error reached the global uncaught-exception
       handler and showed "Capture driver unavailable" *instead of* opening the capture dialog, pre-empting F8's
       "dialog still opens with Simulation Mode and a hint". Fixed with an added `catch (Throwable t)` around that
       one call (intentionally broad — documented inline — since nothing from listing interfaces may ever block the
       dialog from opening). This also organically exercised checklist items (f) and (g): the dialog + hint named
       Npcap/Administrator/Simulation Mode and no capture started, and the app kept running afterward with the
       exception logged to `ui.log`.
    2. The capture progress window was `Modality.WINDOW_MODAL`, which blocked all input to the main window —
       including its own title-bar close button — while a capture ran, so C2's "quit while capturing?" confirmation
       (which lives in the main window's `onCloseRequest`) could never fire. Fixed by removing the modality (plain
       owned window); `setBusy(true)` already disables the actions that would conflict with a running capture, so
       nothing else needed to change.
  - For T13: `selectFrame(long)` is package-visible (no `public`/`private`) on `PacketLogViewer`; T13's Ask panel is in
    the default package too, so it can call it directly without a new public API.
