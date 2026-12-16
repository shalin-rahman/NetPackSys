# NetPackSys User Manual — staged draft (current implementation, 2026-12-15)

> **Why this file exists here and not in `docs/USER_MANUAL.md`:** this session's auto-mode rules deny
> reading anything under `docs/**`, and both editing and overwriting a file require reading it first — so
> the real manual (`docs/USER_MANUAL.md`) could not be opened or safely merged into in this session. This
> draft was written from the current source (`ui-fx/PacketLogViewer.java`, `ui-fx/README.md`, and
> the relevant `specs/T13*`/`T16` files) rather than from the existing manual, so **it may duplicate or
> disagree with sections already in `docs/USER_MANUAL.md`** — treat it as material to merge, not a
> drop-in replacement. Once the `docs/**` restriction is lifted (or a session without it is used), diff
> this against `docs/USER_MANUAL.md` and fold in what's missing/changed, then delete this file.

## Introduction

NetPackSys is a Java network packet analyzer with a JavaFX viewer. It captures live traffic (or
simulates it, no network/admin privileges required), decomposes each packet through a layered parser
chain, computes per-layer delay, and persists everything to both a text log and a queryable evidence
store. The viewer lets you browse captured packets, see statistics and security alerts, and ask
natural-language questions about a capture that are answered by an LLM and checked against the actual
evidence before being shown to you — the system never shows an LLM guess as if it were a fact.

## Getting Started

Run the viewer with `mvn javafx:run` from `ui-fx` (Simulation Mode works with no setup), or
`.\run_admin.ps1` for live capture (needs Administrator + Npcap). See the repo's `RUNBOOK.md` for full
setup steps. On launch you'll see a brief splash screen (skippable if you disable animations), then an
empty viewer — use **File → Open Log…**, **Capture → New Capture…**, or **File → Load demo scenario** to
get data on screen.

## Capturing Traffic

**Capture → New Capture…** opens a dialog where you choose:
- An **interface** — any detected network adapter, or **Simulation Mode** (always available, even
  without Npcap or elevated privileges; produces deterministic synthetic traffic). The dialog opens on
  the adapter that is actually connected (it has a real IPv4 address), shown in **bold green** with
  "— connected"; with no connected adapter it opens on the first capturable adapter, or Simulation Mode.
- **Duration** in seconds (validated — must be a whole number ≥ 1; Start stays disabled until it is).
- **Protocols** to keep: ALL, TCP, UDP, HTTP, DNS, TLS (checkboxes).
  ALL also keeps other IPv4 traffic such as ICMP (ping), which has no ports.
- An **output file** path.

While capturing, a progress dialog shows "Capturing on \<iface> — N of M s", then "Finishing — writing
the log file…". The capture runs on a background thread, so the app stays responsive and can't hang on
close. If the chosen output file already exists, you're asked to Replace / Choose another name / Cancel.
Closing the app mid-capture asks for confirmation.

If a live capture fails partway (for example the adapter is unplugged or disabled), you get a **"Capture
stopped early"** warning that says how many packets were captured. Those packets are loaded, but the log is
incomplete. Check the network adapter and capture again. You get the same warning if it fails before any packet
is recorded. If the capture can't start at all, you get an error that explains why (for example
"Capture driver unavailable").

## Opening and Reloading Logs

**File → Open Log…** (Ctrl+O) opens a `.txt` log. **Reload** (F5) re-reads the currently open file.
**File → Recent** lists the last 5 opened files. **File → View Log File** opens the raw log in your
system's default text viewer.

While a log, a demo scenario, a capture or a Statistics view is loading, **Open Log…**, **Reload**,
**Recent** and **Load demo scenario** are greyed out until it finishes, so one load can't replace another
halfway. The status bar shows what is running.

## Packets Table

The main **Packets** tab shows a sortable table: Frame No, Time, Source/Destination IP, Source/
Destination Port, Protocol, Length, Info, and Nodal Delay. Numeric columns (No., ports, length, delay)
sort numerically, not lexicographically. Rows are tinted by protocol.

- **Filter** (Ctrl+F to focus, Esc to clear): narrows rows by IP, port, protocol, or any text; every
  space-separated term must match (case-insensitive), matching across all visible columns including
  ports.
- **Absolute / Relative time** (View menu, radio buttons): relative shows `+12.345678 s` from the first
  packet in the capture.
- Selecting (or jumping to, e.g. from Statistics or Security) a row briefly flashes it so you can find it
  even in a long table.

## Packet Details

For plain-HTTP requests the APP layer includes `Host`, the site that was requested.

Selecting a row shows:
- An **expandable per-layer field tree** (FRAME, LINK, NETWORK, TRANSPORT, APP — FRAME and APP expanded
  by default). A **Raw** toggle switches to the original plain-text block instead.
- **Encapsulation boxes** — nested boxes from FRAME (outermost) to APP (innermost), each with a one-line
  summary; clicking one selects and expands that layer in the tree above.
- A **packet-journey lane**: `[src] Processing · Queuing · Transmission · Propagation [dst]`, segments
  sized to scale (a non-zero segment is always at least 3% wide so it's visible), with a dot animating
  along it over ~1.5s and the bottleneck segment underlined/highlighted. Turning off **View → Animations**
  shows the same information with no motion — nothing is shown only inside an animation.

## Statistics Tab

Five deterministic views, computed locally — **no LLM call is made for this tab**: protocol breakdown,
top talkers, port activity, hosts, and delay statistics. Protocol breakdown and top talkers/port activity
show a pie or bar chart above their table. Double-clicking a row jumps straight to the matching packet
when there's exactly one match, otherwise filters the Packets tab down to that row's key (e.g. a protocol
or source IP).
Protocol breakdown counts TCP and UDP packets with no recognised application protocol (HTTP, DNS, TLS) as
`TCP` or `UDP`.

## Delay Analysis Tab

A per-frame delay summary (which stage was the bottleneck) next to every delay field recorded across all
layers, for the currently loaded capture.

## Security Tab

Runs two detectors over the loaded capture's evidence:
- **Port-scan detection** (vertical: many ports on one host; horizontal: one port across many hosts).
- **Suspicious-traffic detection** against a configurable watchlist.

Thresholds (minimum distinct ports/hosts, detection time window in minutes, a comma-separated suspicious
port list) are editable above the results table; an invalid value shows an inline error naming the bad
field — no modal dialog. Results show alert ID, humanized alert type, source/target IP, the observed
fact, a plain-language explanation, and a confidence percentage. Double-clicking a row jumps to and
flashes that alert's first packet in the Packets tab. **Export alerts (CSV)…** and **Replay ▶** sit above
the results table; Replay animates the alert's packets (see "Evidence Replay" below) and is enabled only
once an alert row is selected.

## Ask Tab (natural-language Q&A)

Type a question about the loaded capture and pick a role (**Viewer** or **Analyst** — Analyst can see
payload-derived fields like DNS queries, HTTP paths and TLS SNI; Viewer cannot). Before anything is sent
to the LLM you're asked to confirm, since evidence from the capture leaves the machine. The answer comes
back split into **facts** (checked against the evidence, each with a label badge — supported,
unsupported, contradicted, or uncheckable) and **interpretation**, with clickable `[E#]` citations that
jump to and flash the cited packet. Under the result badge, a strip of six chips shows how far the answer
got: Question › Query › Validated › Rows › Evidence › Claims checked. Each chip is green once done, red
where the answer stopped, and grey after that; hover a chip for its detail (for example "2 issues" or
"12 rows"). Clicking Query, Validated or Rows opens the collapsible **"How this answer was produced"**
panel at that part (generated query, validation notes, result rows). If the LLM's output can't be
validated or the query is rejected, you see a plain-language reason, never a raw exception or JSON.

## Demo Scenarios *(File menu)*

**File → Load demo scenario ▸** offers four seeded, always-identical scenarios (`baseline`, `portScan22`,
`dnsBurst`, `slowTls`) from the core's `ScenarioDatasets` — no capture needed. They populate the table and
feed the Security, Statistics and Ask tabs exactly as a real capture would. Demo data is always marked as
such: the window title reads "Demo: \<name> (synthetic data)", a `SYNTHETIC` badge appears in the status
bar, and **Reload**/**View Log File** are disabled (there is no backing file). Demo rows carry only a
total delay, not a per-component breakdown: Packet Details shows "No delay data for this packet" with the
total, and the Delay Analysis tab says the breakdown isn't available for synthetic data. Loading a real
log afterwards clears the demo state.

## Evidence Replay

Replay shows a burst of packets unfolding over time, for example one scanner fanning out to many ports.
It opens in its own window, which you can keep open next to the main one:
- **Security tab → Replay ▶** replays the packets behind the selected alert. The window title names it,
  for example "Port scan from 10.0.0.5".
- **View → Replay demo scenario** replays a loaded demo scenario (enabled only while a demo is loaded).

The most frequent source is the **hub** in the center, and each destination (IP:port) sits on a circle
around it, clockwise from 12 o'clock. With more than 24 destinations, they are grouped by host with a
port count. Each packet flashes a line from the hub in its protocol's color, the line then stays as a
thin trace, and the destination's hit counter goes up. The controls are **Play/Pause** (Space), speed
0.5×/1×/2×/4×, a **time scrubber** you can drag to see the state at any moment, and a progress line such
as "+3.2 s of 12.0 s · 41/120 packets". The replay starts paused and never runs longer than 20 s at 1×. At
most the first 500 packets are replayed; the progress line says "(first 500)" when there were more.
Clicking a destination or its line selects its first packet in the Packets tab. With **View →
Animations** off, Play jumps straight to the final state, and the scrubber still works. Loading another
log closes the replay window.

## LLM Settings *(Tools menu)*

**Tools → LLM Settings…** edits the `llm.properties` file (provider, model, which env var holds the
API key, timeout, retry attempts, reasoning effort) and can run a connection test before you save. It
warns you which `NPS_LLM_*` environment variables are currently overriding the file, since those take
precedence. The dialog and the Ask tab read the same file: the one named by `NPS_LLM_CONFIG`, else
`llm.properties` in the working folder, else the repository root's `llm.properties` (so `mvn javafx:run`
from `ui-fx` uses the root file). Saved changes apply to the next question without restarting the
viewer; a question already being answered finishes with the old settings. An API key is never shown or written back into the file by this
dialog; only the name of the environment variable holding it is saved.

**Several API keys and backup models.** A free API key has a daily request limit. To keep working after that limit
is reached, list several environment variables in `llm.properties`, e.g. `api_key_env=GROQ_API_KEY,GROQ_API_KEY_2`.
You can also add backup models as `fallback.1.provider`, `fallback.1.model`, `fallback.1.api_key_env`, and so on
(see `llm.properties.example`). When a key runs out or is refused, the viewer moves on to the next key, then to the
next backup model, and keeps using it until you restart. The dialog edits only the main model; it keeps your key list
and backup models when it saves, and the key status shows the first listed variable that is set.

## Exporting Data

- **File → Export packets (CSV)…** exports the currently filtered/visible packet table.
- **Security tab → Export alerts (CSV)…** exports the current alert results.

## Appearance & Motion

- **View → Animations** (persisted) is the single switch for every animation's duration in the app
  (packet journey, bottleneck pulse, replay, row flash, splash screen). With it off, everything jumps
  straight to its end state — no information is ever shown only during an animation.
- The app window, splash screen and taskbar icon use NetPackSys's logo/branding and a consistent accent
  color (added after this manual's previous revision — re-confirm exact detail against `specs/T13h-ui-branding.md`
  when merging, since this draft wasn't checked against a running build).

## Keyboard Shortcuts

| Shortcut | Action |
|---|---|
| Ctrl+O | Open Log… |
| F5 | Reload |
| Ctrl+N | New Capture… |
| Ctrl+F | Focus the packet filter field |
| Esc (in filter field) | Clear the filter |
| F1 | Open this User Manual |
| Space (replay window) | Play / pause the evidence replay |

## Troubleshooting & Known Limitations

- Live capture needs Administrator privileges and Npcap; use **Simulation Mode** if either is missing.
- A running capture can't be cancelled once started (wait for it to finish, or close the app — you'll be
  asked to confirm).
- All user-facing error messages are plain language, not raw exceptions. If something fails silently
  without any message, report it as a bug. (Core still drops some LLM and database errors inside the
  answer pipeline, and the UI works around that. A failed capture is now reported, see "Capturing
  Traffic" above.)
- Full technical known-limitations list (as of the most recent UI work): see
  [ui-fx/README.md](ui-fx/README.md#known-limitations-as-of-2026-12-13) — note its date may be
  behind the current state too; the Task index in `specs/README.md` is the most current source of truth
  for what's done vs. still in progress.
