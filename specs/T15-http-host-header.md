# T15 — HTTP `Host` header capture
Status: DONE | Depends: T00 | RQ: 1,2 | Size: S

## Goal
Capture the `Host` header from plain-HTTP requests so a visited site can be identified for HTTP
traffic the same way `app.SNI` (TLS) and `app.Query` (DNS) already identify it for HTTPS/DNS.

## Motivation
Raised 2026-12-14 from a lab-monitoring question ("what sites are students browsing, was a particular
IP/domain requested"): `TlsParser` captures the TLS SNI and `DnsParser` captures the DNS query name, but
`HttpParser` only captures `Method`/`Path`/`StatusCode`/`FirstLine` from the first line of a plain-HTTP
request — it never reads the `Host:` header. For port-80 traffic this means the query layer (and T07b's
new "which domains were visited" prompt guidance) has a path but no hostname to attach it to, unless a
DNS lookup for the same host also appears in the capture. HTTPS/DNS already cover the large majority of
real browsing, so this is a minority-traffic gap, not a blocker — but it is a real one.
A separate code review flagged the same gap on 2026-12-14 (Medium), and it was confirmed against the code:
`HttpParser` reads only `payload.lines().findFirst()`.

## Scope
- Modify: `src/core/parser/HttpParser.java` (parse `Host:` header from the request payload into a new
  `Host` key in the returned `Map<String,String>`, alongside the existing `FirstLine`/`Method`/`Path`).
- Create/modify tests: `src/tests/core/parser/HttpParserTest.java` (create if it doesn't exist yet — check
  first with the file tools, this file's existence isn't confirmed).
- Out of scope: `TabRowPacketFormatter` (writes `appFields` verbatim already — no change needed, a new map
  key is written automatically, per `specs/_context/log-format.md`'s APP-layer row), `TableLogProcessor` in
  ui-fx (parses `app_fields` generically; confirm this with a quick read, but do not restructure it — if it
  turns out *not* to be generic, that's a scope-growing discovery and this task should stop and say so
  rather than rewrite ui-fx parsing), `QueryPrompt`/`QueryValidator` (no new whitelisted field — `Host`
  becomes available the same way `SNI`/`Query` already are, via `app.Host`; T07b's "visited domain" framing
  should eventually mention `app.Host` too, but that prompt-text update is a one-line follow-up for
  whoever picks this up, not required to call this task done).

## Contract
- `HttpParser.parse(...)` adds `m.put("Host", <value>)` only when the request's first line is a
  `Request` (not a `Response`) **and** a `Host:` header line is present in the payload; absent otherwise
  (no `Host` key at all — not an empty string), matching the existing optional-field convention in this
  parser (`Method`/`Path` are also only set when parseable).
- Header parsing: case-insensitive `Host:` match on its own line after the request line, value trimmed of
  surrounding whitespace, stop at first CRLF/LF after the value. Malformed/absent payload still returns
  the existing `Map` with `AppProto=HTTP` and whatever else already parses (do not let a `Host` parse
  failure affect `Method`/`Path`/the delay fields — same try/catch boundary the parser already has).
- Packet-derived strings remain **untrusted data** (Global rule) — `Host` is written to `appFields`
  unsanitized, exactly like `Path`/`FirstLine` already are; no new trust boundary to design.

## Acceptance tests — `HttpParserTest`
1. A request with `GET /index.html HTTP/1.1\r\nHost: example.com\r\n\r\n` → `Host` == `"example.com"`.
2. A request with no `Host:` line → no `Host` key in the returned map (`containsKey("Host")` is false).
3. An HTTP *response* payload (`HTTP/1.1 200 OK\r\n...`) → no `Host` key, even if a `Host:`-looking line
   is present in its body/headers (Host only applies to requests).
4. `Host:` with extra leading/trailing whitespace (`Host:   example.com  \r\n`) → trimmed to `"example.com"`.
5. Existing behavior unchanged: `Method`, `Path`, `StatusCode`, `FirstLine`, `AppProto` still populate as
   before for a request/response pair (guards against regressing the parser while adding `Host`).

## Done when
- [x] `mvn -q test -Dtest=HttpParserTest` green
- [x] `mvn -q test` green (compare to this session's baseline: root 178)
- [ ] Manual: `mvn javafx:run`, load or capture a log with plain-HTTP traffic containing a `Host:` header,
      confirm the Packets tab / Ask panel shows `app.Host` for those rows (needs a display — leave to the user)
- [x] Confirm (by reading, not modifying) that ui-fx's `TableLogProcessor` already parses `app_fields`
      generically and needs no change for the new `Host` key; if it does need a change, stop and write that
      as part of this task's Scope instead of a silent extra edit.

## Context
- `src/core/parser/HttpParser.java`, `src/core/parser/TlsParser.java` (for the sibling pattern — compare how
  `SNI` is optionally added), `src/core/parser/DnsParser.java` (for the sibling pattern — `Query`)
- `specs/_context/log-format.md` (cached log-format summary — read this, not `TabRowPacketFormatter.java`,
  unless the APP-layer writing logic itself needs to change, which it shouldn't for this task)
- `ui-fx/processor/TableLogProcessor.java` (read only, to confirm the generic-parsing assumption above)
- `specs/T07b-query-prompt-intent-clarity.md`'s Handoff (2026-12-14 entry) — this task's origin

## Handoff
- 2026-12-16: `HttpParser` adds `Host` (requests only, case-insensitive, trimmed, header block only: stops at the first
  blank line, so a body line cannot match). New `HttpParserTest` 5/5: the spec's cases 1:1, and #4 also checks a lowercase
  `hOsT:` and bare-LF line ends. Root `mvn test` 229/229 (178 was stale; other tasks have added tests since).
- `TableLogProcessor` needs no change: it keeps the whole raw block (so `Host=` shows in row details) and only picks
  `FirstLine`/`SNI`/`Query`/`Info` for the Info column. HTTP rows keep `FirstLine` as Info, as before.
- Left: the manual `javafx:run` check (user). Follow-up, not required: mention `app.Host` next to `SNI`/`Query` in
  `QueryPrompt`'s visited-domain guidance (T07b). Status IN_PROGRESS until the manual check is done.
- 2026-12-16 (manual check, screen automation): packets built by the real parser pipeline, opened in the viewer; the HTTP
  row's details show `Host=example.com`. DONE.
