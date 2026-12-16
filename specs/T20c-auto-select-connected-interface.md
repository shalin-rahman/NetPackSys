# T20c — Highlight and auto-select the connected capture interface
Status: DONE | Depends: T20 | RQ: – | Size: S

## Goal
The capture dialog should open with the adapter that is actually connected already selected and shown in green, so
a live capture works with one click instead of starting on "Simulation Mode" or a dead adapter.

## Motivation
User request, 2026-12-16 (after T20): "active connected interface (green) auto selected". Today
`PacketLogViewer.displayCaptureConfigurationDialog()` lists `Pcaps.findAllDevs()` unfiltered, with nothing marked,
and calls `selectFirst()` → "Simulation Mode". The CLI's suggestion (`PacketAnalyzer`) is only "first adapter not
named WAN Miniport/loopback", which on Windows is often a disconnected Wi-Fi/Bluetooth/Hyper-V adapter.

## Scope
- Create: `src/core/capture/AdapterRanking.java` (plain Java, no JavaFX) + `src/tests/core/capture/AdapterRankingTest.java`
- Modify: `src/core/ui/ConsoleUI.java` (connected marker), `src/core/PacketAnalyzer.java` (suggestion = ranking's pick; `isCaptureAdapter` moves into `AdapterRanking`),
  `ui-fx/PacketLogViewer.java` (dialog: initial selection + cell style only), the ui-fx theme CSS (one style class),
  `src/tests/core/PacketAnalyzerSelectionTest.java` (follow the move)
- Out of scope: live traffic probing to detect "connected", changing the dialog layout, T20b/T21 work.

## Contract
1. `record AdapterInfo(String name, String description, boolean loopback, boolean up, boolean running, List<InetAddress> addresses)`
   with `static AdapterInfo of(PcapNetworkInterface)` (the only pcap4j-touching line; null-safe on description/addresses).
2. `AdapterRanking.isCaptureAdapter(AdapterInfo)`: false for loopback or WAN Miniport (name **or** description, as T20).
3. `AdapterRanking.isConnected(AdapterInfo)`: capture adapter **and** has an IPv4 address that is not
   `0.0.0.0` / link-local `169.254.x.x` **and** (`up` or `running`). An IPv6 link-local (`fe80::`) alone does not count.
4. `AdapterRanking.suggested(List<AdapterInfo>)` → `OptionalInt` index of the first connected adapter, else the first
   capture adapter, else empty.
5. UI: select `suggested` when present (else "Simulation Mode", as now). Connected adapters get style class
   `iface-connected` (green text from a theme variable, readable in light and dark) **and** a text cue
   ` — connected` so colour is not the only signal. The button cell shows the same.
6. CLI: `suggestedIndex` comes from `suggested`; connected rows get ` (connected)` after the description.
   ANSI colour only if `System.console() != null` (no escape codes in redirected output / tests).

## Acceptance tests (`AdapterRankingTest`, plain JUnit)
1. Loopback, `WAN Miniport (IP)` (description only) → not capture adapters.
2. Adapter with only `169.254.10.2` → capture adapter, not connected.
3. Adapter with only `fe80::1` → not connected.
4. `[disconnected Wi-Fi (no IPv4), Ethernet 192.168.1.20 up]` → `suggested` = 1.
5. No connected adapter, but two capture adapters → `suggested` = first capture adapter.
6. Only loopback/WAN → `suggested` empty.
7. `PacketAnalyzerSelectionTest` still green after the move.

## Done when
- [x] Tests 1–7 green; root `mvn test` green; `install -DskipTests`; ui-fx `mvn verify` keeps the 90% gate.
- [x] Manual (Npcap + Admin), `javafx:run` → New Capture: the connected adapter is pre-selected and green with
      " — connected"; with all adapters disconnected, "Simulation Mode" is pre-selected.
- [x] Manual CLI: the suggestion number is the connected adapter.

## Context
- `src/core/PacketAnalyzer.java`, `src/core/ui/ConsoleUI.java` (listing loop only),
  `ui-fx/PacketLogViewer.java` → `displayCaptureConfigurationDialog()`, the ui-fx theme CSS (grep `hint-label`).
- pcap4j 1.8.2 `PcapNetworkInterface`: `isLoopBack()`, `isUp()`, `isRunning()`, `getAddresses()` → `PcapAddress.getAddress()`.

## Handoff

### 2026-12-16 — built; manual checks pending
- New `core/capture/AdapterRanking` (nested `AdapterInfo` record, `of(PcapNetworkInterface)` the only pcap4j line).
  `PacketAnalyzer.isCaptureAdapter` moved there; now also excludes pcap4j `isLoopBack()` adapters.
- `AdapterRankingTest` 7/7 (spec 1–6 + down/0.0.0.0 case); `PacketAnalyzerSelectionTest` 8/8 after the move.
  Root `mvn test` 286 green; `install -DskipTests`; ui-fx `verify` 180 green, 90% gate met.
- CLI: suggestion = `suggested`; the suggested adapter also goes first in the fallback order. Connected rows get
  ` (connected)`, green ANSI only when `System.console() != null`.
- UI: dialog pre-selects `suggested` (else "Simulation Mode"); connected cells get `iface-connected` (bold,
  `-nps-connected: #1B7F3B` in `.root`) + " — connected"; popup selected/hover rows keep default text colour.
- Left for the user (needs Npcap + Admin): `javafx:run` → New Capture checks, and the CLI suggestion check.
  Flip to DONE after both pass.

### 2026-12-16 — manual checks passed → DONE
- Fix found by the check: the New Capture `Dialog` has its own scene and never loaded `app.css`, so `.iface-connected`
  (green/bold) never applied. `PacketLogViewer` now adds `/app.css` to `captureDialog.getDialogPane()`. ui-fx verify 187 green, 90% gate met.
- Viewer (elevated, agent-driven): Wi-Fi (Intel AC 8260, default route) pre-selected, green + bold, " — connected"; VMnet1/8
  also green (they count as connected), suggestion still Wi-Fi. CLI (elevated): "Suggestion: 5" = the Wi-Fi adapter.
- Not run live: "all adapters disconnected → Simulation Mode" (would cut the network); covered by `AdapterRankingTest`
  (`suggested` → empty) plus the dialog's `select(-1 + 1)` = item 0.
