# T06e — Protocol breakdown: fall back to TCP/UDP when `AppProto` is `UNKNOWN`
Status: DONE | Depends: T06 | RQ: 1 | Size: S

## Goal
`PROTOCOL_BREAKDOWN` reports plain TCP/UDP traffic as `TCP`/`UDP` instead of `UNKNOWN`.

## Motivation
Raised 2026-12-14 by a whole-codebase code review (finding 9, confirmed against the code the same day).
`QueryCompiler` groups on `coalesce(p.app_proto, p.transport)`, but `ApplicationParserRegistry` (line 32)
always writes an APP layer with `AppProto=UNKNOWN` when no HTTP/TLS/DNS parser matches. So `app_proto` is
never NULL for TCP/UDP packets, and everything else (SSH, plain TCP and so on) lands in one `UNKNOWN` group.
ui-fx `StatsPresenter.keyFieldFor` (line 130) already expects `TCP`/`UDP` keys and drills down on `transport`
for them, so the UI half of the feature is in place but never triggered.

## Scope
- Modify: `src/core/llm/query/QueryCompiler.java` (the `PROTOCOL_BREAKDOWN` select only)
- Modify tests: `src/tests/core/llm/query/QueryCompilerTest.java`
- Out of scope: changing `ApplicationParserRegistry` or the log format (older logs already contain
  `AppProto=UNKNOWN`, so the fix must work at query time); an NL filter `app_proto='TCP'` still matches only real
  app protocols. That stays a documented limitation: say so in the Handoff, and don't change the validator.

## Contract
- `PROTOCOL_BREAKDOWN` groups on `coalesce(nullif(p.app_proto, 'UNKNOWN'), p.transport)`. A packet whose
  app_proto is `UNKNOWN` **and** whose transport is null still groups as `UNKNOWN`:
  `coalesce(nullif(p.app_proto,'UNKNOWN'), p.transport, p.app_proto)`.
- No other intent changes.

## Acceptance tests — `QueryCompilerTest`
1. A store with 3 TCP/`UNKNOWN` rows, 2 UDP/`DNS` rows and 1 UDP/`UNKNOWN` row → breakdown rows
   `{TCP:3, DNS:2, UDP:1}`, with no `UNKNOWN`.
2. A row with app_proto `UNKNOWN` and a null transport → it appears as `UNKNOWN` (nothing is lost).
3. A row with a real app_proto (`TLS`) is unaffected.

## Done when
- [ ] `bash tools/mvn.sh -q test -Dtest=QueryCompilerTest` green
- [ ] `bash tools/mvn.sh -q test` green; ui-fx `mvn -q test` green (`StatsPresenterTest` unchanged)
- [ ] Manual (leave to the user): Statistics → Protocol breakdown on a real capture shows TCP/UDP rows, and
      clicking TCP drills down to TCP packets

## Context
- `src/core/llm/query/QueryCompiler.java` lines 54-71, `src/core/parser/ApplicationParserRegistry.java`
- `ui-fx/presenter/StatsPresenter.java` lines 127-137 (read only)
- `src/tests/core/llm/query/QueryCompilerTest.java`

## Handoff
**2026-12-16** — Code and tests done; only the manual check is left (user).
- `QueryCompiler` `PROTOCOL_BREAKDOWN` groups on the Contract's 3-argument `coalesce`; no other intent changed.
- `QueryCompilerTest` +3 (13/13); test 1 failed first with `UNKNOWN=4`. Root 241/241; ui-fx `verify` 170/170, coverage gate met.
- Documented limitation: an NL filter `app_proto='TCP'` still matches only real app protocols; validator unchanged.
- Next: on a real capture, check Statistics → Protocol breakdown shows TCP/UDP and clicking TCP drills down, then flip to DONE.
- 2026-12-16 (manual check, screen automation, synthetic 33-packet log): breakdown shows TCP 20 / UDP 8 / HTTP 5, correct.
  **Drill-down fails:** double-clicking TCP filters Packets on "TCP" and shows 0 packets. `ViewFormat.matches` searches
  `protocol` (AppProto, here `UNKNOWN`/`HTTP`) and never the transport. UDP takes the same path. Needs a ui-fx fix
  (outside this spec's Scope), then recheck. Status stays IN_PROGRESS.
- 2026-12-16 (drill-down fixed): `ViewFormat.matches` now also matches TCP/UDP from the row's TRANSPORT line (outside this
  spec's Scope, user-approved). `ViewFormatTest` +1, ui-fx `verify` green. Screen automation: TCP and UDP double-clicks
  list the packets (25 and 8). TCP lists all TCP packets, so it includes the 5 HTTP ones counted separately in the
  breakdown (TCP 20). Deviation: checked on a synthetic log built by the real parsers, not a live capture. DONE.
