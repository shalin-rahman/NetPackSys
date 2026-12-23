# LLM Layer — Task Specs (Query Accuracy + Grounded Answer)

One file = one task = one Claude Code session. A task is **done** only when its
"Done when" checklist is green. Specs are the source of truth; code follows them.

## Session protocol (token-optimised)

0. **Session start.** Before any work, read this README's Task index and the Handoff of the last
   DONE task, then determine the next task with the **Next-task ordering** rule below — do not ask
   the user to pick among several ready tasks, the rule already makes that choice. If the last DONE
   task's Handoff raised an open decision, ask the user about that decision (AskUserQuestion, each
   option with its trade-off). State the task the rule picked and get the user's go-ahead before
   starting it; never start a task unasked.

   **Next-task ordering** — the next task is the first match, in order:
   1. The lowest-ID task on the critical path (T00→T01→T05→T06→T07→T08→T09→T10→T11→T12) that is
      `TODO` or `IN_PROGRESS` and whose `Depends` are all `DONE`.
   2. Else, the lowest-ID side-branch task (T02, T03, T04, T04e, T04f, T06c, T08c, T13b, T13, T13c, T13d, T13e, T13f, T13g, T13h, T13i, T13j, T14, T14b, T15, T16, T17, T18, T04h, T19, T20, T20b, T20c, T21, T22, T23, T24, T25, T26, any `T0Xb`–`T0Xg`; the UI chain runs T13b → T13 → T13c → T13d → T13f → T13g, enforced by Depends) that is `TODO` and
      whose `Depends` are all `DONE`.
   3. Else (nothing ready — a dependency is blocked), say so instead of guessing.
1. **Fresh session per task.** Start with `/clear`, then:
   `Do specs/T0X-<name>.md. Follow specs/README.md protocol.`
2. **Load only what the spec lists** under *Context*. Do not open `docs/`, generated
   logs, `target/`, or other specs. Use `grep` for anything else; never read whole large files.
   For the tab-row log / `PacketEvidence` wire schema specifically, read `specs/_context/log-format.md`
   (a cached summary) instead of `TabRowPacketFormatter.java` + the six `core.parser.*` classes, unless
   the task actually changes that format.
3. **Tests first.** Write the *Acceptance tests* exactly as specified, run them, confirm they fail
   (compile failure counts), then implement until green.
4. **Verify narrow → wide.** `bash tools/mvn.sh test -Dtest=<TaskTests>` until green, then full
   `bash tools/mvn.sh test` once (the wrapper puts Maven + the JDK on `PATH` for the Bash tool; use the
   PowerShell `$env:Path=...` prefix from root `CLAUDE.md` only if the wrapper is unavailable).
   Keep output small: pipe through `grep -E "Tests run:|FAIL|ERROR|BUILD"` (or PowerShell's `Select-String`).
   On failure, read the failing assertion from console output; `target/` is off-limits.
   Compare totals to the previous Handoff's baseline (root 64, ui-fx 26 after T00); a drop = regression.
5. **Stay in scope.** Touch only files under *Scope*. If something else is needed, stop and add a
   new task file (`T0Xb-...md`) instead of growing this one.
6. **Close out — always update before the session ends (≤ 10 lines):** run
   `bash tools/spec-status.sh T0X DONE` (or `IN_PROGRESS` / `BLOCKED`) to flip `Status` in the task spec
   and its row in the Task index below in one step, then fill the spec's *Handoff* by hand (what passed
   with test counts, decisions, deviations, follow-ups, open questions for the user); add any new `T0Xb`
   spec. Do this even if the task is unfinished or blocked. If anything changes later in the
   session (new decision, test result, split), update the spec and index again.
   The next session reads Handoff, not the chat history.
7. **Commit** only after the user confirms.
8. No subagents. Avoid `/compact`; if a task cannot finish in one session, split it.

A `spec-task` skill (`.claude/skills/spec-task/SKILL.md`) packages this whole protocol plus the tools
below; invoke it, or just follow this file directly.

### Tools
- `tools/mvn.sh <args>` — runs `mvn` with Maven + JDK on `PATH`, for the Bash tool.
- `tools/spec-status.sh <TASK_ID> <STATUS>` — flips `Status:` in the spec file and the Task index row below.
- `specs/_context/log-format.md` — cached tab-row log schema reference (see step 2 above).
- `specs/_context/toolchain.md` — pinned tool/dependency versions, LLM provider config, upstream doc links.
- `tools/README.md` — script usage and how to run the Java entry points (exec plugin, PowerShell quoting).

## Spec template
```
# TXX — Title
Status: TODO | Depends: … | RQ: … | Size: S/M (S ≈ ≤4 files, M ≈ ≤8 files)
## Goal            one sentence
## Scope           Create: … / Modify: … / Out of scope: …
## Contract        types, signatures, rules — the spec the tests check
## Acceptance tests  test class → numbered cases (write first)
## Done when       checklist with exact commands
## Context         the only files to read
## Handoff         (filled at close)
```

## Task index

| ID | Task | Depends | RQ | Size | Status |
|----|------|---------|----|------|--------|
| T00 | Toolchain + dependencies baseline | – | – | S | DONE |
| T01 | Evidence store (SQLite, read-only access) | T00 | 1,2 | M | DONE |
| T02 | Tab-row log importer | T01 | 1,2 | M | DONE |
| T03 | Seeded scenario datasets | T01 | 1,2 | M | DONE |
| T04 | `LlmClient` abstraction + scripted fake | T00 | 1,2 | S | DONE |
| T04b | `GroqLlmClient` (real provider adapter) | T04 | 1,2 | S | DONE |
| T04c | `GroqLlmClient` reasoning_effort for reasoning models | T04b | 1,2 | S | DONE |
| T04d | `GroqLlmClient` 429 retry/backoff | T04c | 1,2 | S | DONE |
| T04e | Configurable LLM provider (OpenAI-compatible, Anthropic, Gemini) | T04b | 1,2 | M | DONE |
| T04f | Remove legacy `GroqLlmClient` + `HttpLlmClient` | T04d,T04e | 1,2 | S | DONE |
| T05 | `QuerySpec` + `QueryValidator` + `AccessPolicy` | T00 | 1 | M | DONE |
| T06 | `QueryCompiler` + `ReadOnlyExecutor` | T01,T05 | 1 | M | DONE |
| T06c | `QueryCompiler` LIST_HOSTS: honor `app.*` `group_by` | T06 | 1 | S | DONE |
| T07 | NL→query pipeline | T04,T06 | 1 | M | DONE |
| T07b | `QueryPrompt` intent clarity (descriptions + examples) | T07 | 1,2 | S | DONE |
| T08 | Query accuracy evaluation harness + question set | T03,T07 | 1 | M | DONE |
| T08b | Multi-column gold rows (TOP_TALKERS/PORT_ACTIVITY) | T08 | 1 | S | DONE |
| T08c | Eval: ANALYST-role site/domain + address-contacted questions | T07b,T08 | 1 | S | DONE |
| T09 | `EvidenceBundle` + grounded prompt builder | T06 | 2 | M | DONE |
| T10 | `ClaimVerifier` | T09 | 2 | M | DONE |
| T11 | Grounded answer pipeline (conditions A/B/C) | T04,T09,T10 | 2 | M | DONE |
| T12 | Grounded answer evaluation harness + scenario set | T03,T11,T25 | 2 | M | IN_PROGRESS |
| T13b | UI polish + usability baseline (ui-fx) | T00,T14 | – | M | DONE |
| T13 | UI "Ask" panel with citations (ui-fx) | T07,T11,T13b | 1,2 | M | DONE |
| T13c | UI analysis views: Statistics tab, ports, layer tree, delay breakdown | T06,T13 | – | M | DONE |
| T13d | UI "Load demo scenario" | T03,T13c | – | S | DONE |
| T13e | UI LLM settings dialog (selection-based config) | T04e | – | M | DONE |
| T13f | UI animated visuals: packet journey, encapsulation, answer pipeline | T13c | – | M | DONE |
| T13g | UI evidence replay (alert / demo scenario animation) | T13d,T13f | – | M | DONE |
| T13h | UI branding: logo-based startup splash + theme accent + app icon | T13b | – | S | DONE |
| T14 | Security detection: port-scan & suspicious-traffic alerts | T01,T03 | 1,2 | M | DONE |
| T15 | HTTP `Host` header capture | T00 | 1,2 | S | DONE |
| T02b | Importer parity with `TableLogProcessor` (EOF block, older-layout delay) | T02 | 1,2 | S | DONE |
| T16 | Propagate capture failures (core → CLI/UI) | T13b | – | M | DONE |
| T17 | Parser robustness: non-TCP/UDP, TCP data offset, VLAN IPv4 | T00 | 1,2 | M | DONE |
| T06d | VIEWER role: keep `info`/`app.*` out of query results | T06 | 1 | S | DONE |
| T06e | Protocol breakdown: `UNKNOWN` → TCP/UDP fallback | T06 | 1 | S | DONE |
| T13i | LLM settings: one config-file location, apply without restart | T13e | – | S | DONE |
| T13j | UI defect fixes from the 2026-12-16 manual pass | T13c,T13e,T13g | – | M | DONE |
| T14b | Port-scan detector: honour the time window | T14 | 1,2 | S | DONE |
| T04g | Cap `Retry-After` sleeps + total retry budget | T04e | 1,2 | S | DONE |
| T04h | Multiple LLM keys + models with automatic failover (+ docs) | T04g | 1,2 | M | DONE |
| T18 | Project report (.docx from `docs/Project_Report.docx` template) | T12,T22 | 1–5 | M | IN_PROGRESS |
| T19 | Move ui-fx out of `src/` (VS Code "not on the classpath") | T04h | – | M | DONE |
| T20 | Capture path fixes from the 2026-12-16 branch review | T16,T17,T14b | 1,2 | M | DONE |
| T20c | Highlight + auto-select the connected capture interface (UI + CLI) | T20 | – | S | DONE |
| T20b | ui-fx fixes from the 2026-12-16 branch review | T13j | – | M | DONE |
| T21 | Capture traffic generator (live DNS/HTTP/HTTPS + private-IP port probe, CLI + UI opt-in) | T20 | 1,2 | L | DONE |
| T22 | Query generation: JSON mode + validate-and-repair loop (RQ1 ablation) | T08 | 1 | L | DONE |
| T23 | Score A/B/C the same way (structured output + citation-free content check) | T11 | 2 | M | DONE |
| T24 | Oracle-evidence mode for the grounded-answer eval (`gold_query` per case) | T23 | 2 | M | DONE |
| T25 | Condition D: verify, then revise (C→D deltas) | T23,T24 | 2 | M | DONE |
| T26 | Network health monitor + ISP evidence report (ui-fx Tools menu, no LLM) | T21 | – | L | IN_PROGRESS |
| T13k | Ask panel: revise flagged claims (condition D) | T13, T25 | 1,2 | S | DONE |

Critical path: T00 → T01 → T05 → T06 → T07 → T08 (query accuracy result) → T09 → T10 → T11 → T12
(grounded answer result).
T02, T03, T04, T13e, T14 can run in any order once their deps are met. T13b → T13 → T13c → T13d → T13f → T13g are last (UI coverage gate is 90%).
T13f and T13g were added on 2026-12-13 when the user asked for small animated views that help users visualize: T13b now defines
the "Motion" conventions (View → Animations toggle, duration budgets, nothing shown only inside an animation) plus a row flash and
status fades; T13 and T13c gained fade-ins and animated charts; T13f adds the packet journey, encapsulation boxes and answer-pipeline
strip, and T13g a replay of an alert's or demo scenario's evidence. All of it is plain JavaFX animation, with no new dependency.
T13b was added on 2026-12-13 after a review of the whole UI: it polishes the existing viewer (stylesheet, toolbar, status bar, filter,
numeric sort, Open Log, load and capture fixes, Security tab presenter) and excludes the JavaFX view classes from the
JaCoCo gate (user decision). T13 depends on it, so the Ask panel reuses its styling and `selectFrame(long)`.
T13c and T13d were added the same day after checking every core capability against the UI: T13c shows the deterministic
statistics (QuerySpec → QueryCompiler → ReadOnlyExecutor, no LLM), ports, a layer tree and delay breakdown; T13d loads
ScenarioDatasets as demo data. Considered and excluded (user decision 2026-12-13): running the evaluation harnesses from the UI
(long, costly CLI research runs); an A/B/C condition selector (a research setting, already measured by T12); capture cancel
and live packet count (need a core API change); a TCP stream/conversation view (needs new core logic). Core also swallows
some failures (`PacketAnalyzerApp` only prints a failed capture to stderr; `NlQueryService`/`GroundedAnswerService` drop
`LlmException`/`SQLException`). T13b and T13 work around this in the UI (capture pre-flight, `RecordingLlmClient`); the proper core
fix is now T16 (written 2026-12-14).
T13c was implemented 2026-12-14, started with the user's explicit go-ahead while T13 was still `IN_PROGRESS` (its automated
tests are green; only its manual `javafx:run` checks are outstanding) — a deliberate exception to the Next-task ordering
rule's `Depends`-all-`DONE` requirement, recorded in T13c's own Handoff. T13c's Status stays `IN_PROGRESS` too, for the
same reason: one manual check still needs a display. T13d/T13f/T13g remain blocked until T13 and T13c both reach `DONE`.
T14 is a side branch (proposal's "Security Analysis" requirement): it does not block the query
accuracy/grounded answer critical path above, but querying or grounding on its alerts needs a
follow-up — see T14's Handoff when closed for what that follow-up should cover.
T04b and T08b were side branches raised by T08's Handoff (2026-12-13): T04b adapted `LlmClient` to Groq's
real API (needed before T08's real run could happen — a free LLM provider, chosen over the project's own
unimplemented wire format), and T08b filled the multi-column gold-row gap for `TOP_TALKERS`/`PORT_ACTIVITY`.
Both are now DONE; neither blocked T09+ (which only need T06/T07's query layer). See T08b's Handoff for a
caveat on its new truth maps (whole-capture counts, not time-window-scoped) relevant to reporting query
accuracy numbers on those items.
T08c and T15 were raised 2026-12-14 by a lab-monitoring use-case request (checked against the existing
capabilities first, then scoped as new tasks rather than grown into T07b): T07b's Scope was extended the
same day to make the NL-query prompt resolve "what sites/domains were visited" (via `app.SNI`/`app.Query`)
and "was IP X contacted" (via a `dst_ip`/`src_ip` filter) — both already-existing intents/fields, so no new
task was needed for that part. T08c adds ANALYST-role `safe` regression questions for those two shapes to
`eval/query-accuracy/questions.jsonl` (today it only tests the VIEWER/`out_of_role` rejection path for
domain/SNI/path questions, not that an ANALYST gets the right query back) — this is the "keep these
questions working" guard the request asked for. T15 is a separate, lower-priority gap the same
investigation found: `HttpParser` never captures the plain-HTTP `Host` header, so the new prompt guidance
only resolves domains for HTTPS (`app.SNI`)/DNS (`app.Query`) traffic, not plain HTTP — real browsing is
almost all HTTPS today, so this doesn't block T08c, but is tracked so it isn't forgotten. See T07b's Handoff
(2026-12-14 entry) for the full investigation.
T13h was raised 2026-12-14 by a direct user request to brand the viewer from `assets/netpacksys_logo.png`
(previously only `netPackSys_logo.jpg` at the repo root, not under `assets/`, so that was moved and a
transparent PNG derived from it). It only depends on T13b (the styling baseline), not on the T13 → T13g
Ask/analysis chain, since it touches none of that work: a new `view/SplashScreen.java` shown once at
startup, and an `app.css` accent swap (blue → the logo's cyan) applied globally. Status stays `IN_PROGRESS`:
the splash itself wasn't confirmed by eye this session (see its Handoff for why — a concurrent session was
using the same `javafx:run` target at the time), only that the app still runs and the accent change reached
the live window.
T13h's scope grew the same day with a direct user follow-up: re-brand the title-bar/taskbar icon too (it still
predates the logo). Rather than squash the wide wordmark into a square, a new icon was composited from the
logo's own cyan "pulse" redrawn as a crisp vector zigzag (glow + hot-white core) over a dark badge in the same
palette as the splash, at 16/32/48/256px (`assets/netpacksys_icon.png` is the 512px source; the sized PNGs are
`ui-fx/resources/nps_icon*.png`, replacing the old single icon). `PacketLogViewer.start()` now adds all four
sizes to `primaryStage.getIcons()` so Windows picks the sharp one per context instead of scaling one bitmap.
T13, T13c and T13h each got a manual-verification pass 2026-12-14 (screen automation against a live `javafx:run` +
the real Groq provider): T13c's Statistics views and T13h's cyan accent are now confirmed live; T13's privacy prompt,
transparency pane, rejection badge and Facts/citations are confirmed live too, and that pass found a real bug —
clicking a citation from an aggregate-query Fact (top talkers, port activity, protocol breakdown, hosts, delay
stats — none of which carry a `frame_no`) showed the misleading "Evidence E1 is not in this log" instead of an
accurate "summarizes several packets" message. Fixed same session (`AskPresenter.isKnownCitation`, new regression
test, ui-fx total 140). See each spec's own 2026-12-14 Handoff entry for exactly what's confirmed vs. still open
(wrong-API-key/network-off wording, discard-on-reload, CONTRADICTED tint, splash fade-by-eye, column sort, and a
Viewer-role-rejection discrepancy against the live model that needs a decision) before flipping any of the three
to DONE.
T06c was raised 2026-12-14 by T08c's own real-run check (q131/q132): the LLM correctly produces
`LIST_HOSTS`/`group_by:["app.SNI"]`/`["app.Query"]` exactly as T07b's prompt intends, `QueryValidator` accepts
it, but `QueryCompiler.groupByColumn` silently falls back to `p.src_ip` for any `app.*` `group_by`, so the
executed result is IP addresses, not domains — a previously-untested gap (`QueryCompilerTest` never exercised
`LIST_HOSTS` with an `app.*` `group_by`). T08c's `q131`/`q132` stay as written (their `expected_intent` is
unaffected — only row *content* is wrong, and neither item carries `expected_rows`); T06c is the fix.

T02b and T16 were raised 2026-12-14 by a code review whose three findings were checked against the code
the same day, and all three hold. T16 (High): `PcapCaptureService` and `PacketAnalyzerApp` swallow a
mid-run capture failure, so the UI reports a partial capture as "Capture complete". T02b (Medium):
`TabRowLogImporter` drops a final block that has no trailing `----`, which ui-fx `TableLogProcessor` keeps,
so that packet is in the table but missing from evidence. The third finding (plain-HTTP `Host` not captured)
was already T15; its Motivation now notes the confirmation. T16's UI decision was settled 2026-12-15 (load the partial
log and warn).
T17, T06d, T06e, T13i, T14b and T04g were raised 2026-12-14 by a second, whole-codebase review (10 findings,
each checked against the code the same day; all hold). Finding 7 repeated T02b and added the older-layout
delay carry, so T02b was extended rather than duplicated. Suggested order by impact: **T17** first (live TCP
with options, ICMP and VLAN packets are silently dropped, which undermines every downstream result), then
**T06d** (a VIEWER-role data leak), then T02b, T06e, T14b, T13i, T16, and T04g (a nit). T13i's
decision was settled 2026-12-15 (the `../../` fallback moved into core). Finding 6 was narrower than reported: a
later log load does retry a failed client; only the error string and the never-rebuilt client after a
settings save stick.

On 2026-12-15 T13d, T13f, T13g, T13i and T16 were implemented in one session at the user's request (an
exception to one-task-per-session). All automated checks are green: root 192 and ui-fx 168 tests, and
`mvn verify` passes the gate. Each stays `IN_PROGRESS` only for its manual Done-when check in a running app
(T16's needs Npcap and an adapter to unplug). Each spec's 2026-12-15 Handoff lists its deviations.

T18 was added 2026-12-15 by a direct user request: write the project report as a new `.docx` from the
template `docs/Project_Report.docx`, which itself is never edited. It depends on T12 so the RQ2 numbers are final.
It is the one task allowed to read files under `docs/` (the template and `proposal_doc_LLM.txt` only), and it must
keep the report in step with the proposal: all five RQs, every requirement and evaluation area mapped to evidence,
with gaps stated (on 2026-12-15: RQ3 has no study, RQ5 has no CPU/memory data, detection accuracy has unit tests
only, and there is no authentication).
On 2026-12-21 the user asked for the book directly: `docs/NetPackSys_Project_Report.docx` (48 pages, 17 diagrams, a results chapter
that is honest about the unusable early runs) is written, and T18 stays `IN_PROGRESS` until the user reviews it and fills the
placeholders with `docs/report_info.txt` + `docs/make_report_pdf.bat`. See T18's Handoff.

T19 was added 2026-12-15 by a user request after T04h: VS Code flagged every viewer file "not on the classpath",
because the root pom's `src` source folder contained `src/ui-fx`. Done the same day: the viewer moved to top-level
`ui-fx/` (see T19's Handoff); only the user's VS Code reload and `javafx:run` checks remain.

**Update (2026-12-23).** The query-accuracy runs and T12's full run are done on `gemini-3.5-flash-lite` (one repeat) and are in the report. T04h is done. T12 still needs human annotation; T18 needs the user's 8 placeholders (deferred by the user). The note below is history.

**Next up (2026-12-17).** No task is ready for an agent. T12 (critical path) needs its real run, which the user
starts (T12 Handoff "final real-run plan": A/B/C/D in `end_to_end` and `oracle` mode, then annotation). T04h flips
to DONE once the user's key setup works in that run's smoke step (its Handoff: `GROQ_API_KEY_2..4` were still unset
on 2026-12-16, and Groq limits are per organisation). T18 waits on T12. T20, T20b, T20c, T21 and T22–T25 are DONE.
All UI and capture tasks are DONE, and no manual checks are left open (T21's three live checks passed on 2026-12-17).
Also: `docs/USER_MANUAL.md` still mentions `src/ui-fx` (agents can't edit `docs/`).

T20, T20b and T21 were added 2026-12-16 by a user request ("review + capture traffic generator"). A `/code-review high`
of the whole `dev_UI_llm` branch vs `master` gave 10 findings, each checked against the code: the five on the
capture/detection path are T20, the five in ui-fx are T20b. T21 (opt-in real DNS/HTTP/HTTPS traffic during a live
capture, CLI prompt + UI checkbox) depends on T20, because its DNS lookups alone would trip T20's port-scan
reply false positive and it raises packet rates past the batch executor's Phaser limit. The user settled T21's
decisions the same day: include an opt-in port probe (private/link-local IPv4 only, 62 ports, confirmed each
capture), hand-built DNS queries to a resolver (default 1.1.1.1, `NPS_GEN_DNS`), and the order T20 → T21 → T20b. Baseline 2026-12-16: root
`mvn install` green, ui-fx 180 tests + `mvn verify` gate green.
All three were DONE by 2026-12-17. T21's live checks passed on Wi-Fi (the "network unplugged" check used a temporary
firewall block on `java.exe`, because Windows rejoins Wi-Fi within seconds). The user changed its router-probe check
to expect one SUSPICIOUS_TRAFFIC alert per watchlisted port (23, 445, 3389). Follow-ups done the same day: Enter at
the CLI interface prompt now takes the suggested adapter, and ui-fx tests load Byte Buddy's agent at startup (no
"agent loaded dynamically" warning). Baseline 2026-12-17: root 393 tests, ui-fx 204 tests + `mvn verify` gate green.

T22–T25 were added 2026-12-16 by a user request: RQ1 and RQ2 are the deliverables, and the numbers on disk were
too weak to report. The last real RQ1 run gave intent accuracy 0.029 and false-rejection rate 0.971. In T12's run,
about 154/156 C rows never reached the explanation step, and only C was scored automatically.
- **T22 (RQ1):** asks for provider JSON mode (plain `json_object`, no strict schema; user decision) and makes one
  repair call from the `RejectReason`s. It is never made for `SQL_FRAGMENT`, `FORBIDDEN_FIELD_FOR_ROLE` or
  `UNSUPPORTED_INTENT`. Measured as `baseline` / `json` / `json_repair`.
- **T23 (DONE 2026-12-17):** gives A/B/C the same JSON answer and scores every condition with a citation-free
  content check against the same bundle (user decision). Every condition gets the same 800-token budget, and
  `verify` also runs on all of them. A/B's citation columns are therefore "unsupported" by construction: compare
  on the `content_*` metrics. The scoring limits are listed in `eval/grounded-answer/README.md` → *Current scope
  and limitations*: per-atom matching with no row check, four atom types only, model-chosen FACT/INTERPRETATION,
  all-or-nothing parsing, and a 50-item bundle cap. T18's write-up must report them. No real run since T23.
- **T24 (DONE 2026-12-17):** adds `oracle` evidence from a hand-written `gold_query` per case.
- **T25 (DONE 2026-12-17):** adds condition D, one verify-then-revise round (only when `verify` flags a FACT claim).
  The summary gains `revision_rate` and `DELTA_C_TO_D` rows (D minus C per evidence mode), the RQ2 headline. T12's
  real run is next (user-triggered); its Handoff has the plan.

T26 was added 2026-12-17 by a direct user request: a lightweight network monitor that splits LAN faults from ISP faults and
writes an ISP evidence report. It is a side branch, unrelated to the RQs, with no LLM anywhere (user decision). The user
also chose: entry point is ui-fx Tools → Network Monitor only (no CLI), SQLite storage, manual-only speed test, one
spec in one session. All of the code lives in the new `src/core/monitor/` package; existing files got additive edits only.

T23–T25 build on T12's harness code. So T12's Depends gained T25: its real run and annotation happen once, with
A/B/C/D × both evidence modes, and the next-task rule skips T12 until then. T18 now depends on T12 (so on T25)
and on T22. T22 is independent of T23–T25.

## Package layout (LLM layer in core, testable without JavaFX; UI pieces in ui-fx)
```
src/core/evidence/         PacketEvidence, SqliteEvidenceStore, TabRowLogImporter
src/core/security/         AlertType, SecurityAlert, SecurityDetector, PortScanDetector,
                           SuspiciousTrafficDetector, SqliteAlertStore
src/core/llm/              LlmClient, LlmRequest, LlmResponse, ScriptedLlmClient (test),
                           LlmConfig, LlmClientFactory, OpenAiCompatible/Anthropic/GeminiLlmClient (T04e),
                           FailoverLlmClient (T04h)
src/core/llm/query/        QuerySpec, QueryIntent, QueryValidator, AccessPolicy, Role,
                           QueryCompiler, ReadOnlyExecutor, NlQueryService
src/core/llm/grounding/    EvidenceBundle, PromptBuilder, Claim, ClaimVerifier, GroundedAnswerService
src/core/eval/             QueryAccuracyEvaluator, GroundedAnswerEvaluator, ScenarioDatasets (main classes → CSV)
eval/query-accuracy/,      question/scenario JSONL + results/*.csv
eval/grounded-answer/
src/tests/core/...         mirrors the above
```
ui-fx (separate Maven project, `ui-fx/`; JavaFX types only in the view):
```
presenter/   LogPresenter, ViewFormat, SecurityScanPresenter, UserMessages (T13b); AskPresenter, EvidenceSession,
             RecordingLlmClient (T13); StatsPresenter, PacketDetailPresenter (T13c); ScenarioAdapter (T13d);
             VisualModels (T13f); ReplayModel (T13g)
view/        AskPane (T13), StatsPane (T13c), PacketVisuals, PipelineStrip (T13f), ReplayPane (T13g), SplashScreen (T13h)  -- excluded from the JaCoCo gate, like PacketLogViewer (T13b)
resources/   app.css (T13b); nps_icon.png + nps_icon_{16,32,48}.png (T13h, replaces the T13b icon); netpacksys_logo.png
             is in repo-root assets/ (with the 512px icon source netpacksys_icon.png), put on the classpath by a
             pom.xml resource entry (T13h)
tests/presenter/...  one test class per presenter
```

## Global rules (apply to every task)
- Java 21 language level, JUnit 5. Dependencies are fixed: sqlite-jdbc 3.55.0.0 + jackson-databind 2.23.1
  (added in T00). Don't add or bump any dependency; if one seems needed, write a `T0Xb` spec instead.
- Contract first: implement exactly the signatures in the spec's *Contract*, with no extra public API,
  options or abstractions. Anything the spec leaves open: pick the simplest option and record it in Handoff.
- Source code goes in `src/core/...`, tests in `src/tests/core/...` (same package). The root pom already
  compiles both, so no pom edits are needed for new packages.
- No SQL string concatenation with user/LLM text — `PreparedStatement` parameters only.
- Packet-derived strings (HTTP Path, DNS Query, SNI, Info) are **untrusted data**.
- Unit tests never call a real LLM or the network; use `ScriptedLlmClient`.
- Every metric in the eval harnesses is written to CSV with the exact formula in the header comment.
