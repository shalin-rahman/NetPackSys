# Reference: tab-row log / evidence schema

Not a spec — a cached summary of what `TabRowLogImporter` (T02) already established by reading
`TabRowPacketFormatter.java`, `PacketProcessor.java`, and all six `core.parser.*` classes. Read this
instead of those files when a later task (T06, T09, T13, ...) just needs the field names/mapping, not
the parsing logic itself. If a task needs to *change* the wire format, still read the real source.

## Block format (as written by `TabRowPacketFormatter`)
One block per packet: one line per layer (`LAYER\tKey1=Value1\tKey2=Value2\t...`), then a line that is
exactly `----`. Layer order in the file is insertion order (FRAME, LINK, [VLAN], NETWORK, TRANSPORT, APP),
except `DELAY_SUMMARY` is always written last regardless of insertion order.

## Layer → key → `PacketEvidence` field mapping
| Layer | Key | Meaning | Maps to |
|---|---|---|---|
| FRAME | FrameNo | packet sequence number | `frameNo` (long) |
| FRAME | Timestamp | ISO-8601, 9 fractional digits, UTC (`Instant.parse`-compatible) | `ts` (Instant) |
| FRAME | Len | wire length in bytes | `length` (int) |
| NETWORK | SrcIP / DstIP | IPv4 dotted | `srcIp` / `dstIp` |
| NETWORK | Proto | numeric protocol (6=TCP, 17=UDP, 1=ICMP) | not used directly — see TRANSPORT.Proto |
| TRANSPORT | SrcPort / DstPort | ports | `srcPort` / `dstPort` (Integer) |
| TRANSPORT | Proto | **string** `"TCP"` or `"UDP"` (not NETWORK's numeric one) | `transport` |
| APP | AppProto | `"HTTP"` \| `"DNS"` \| `"TLS"` \| `"UNKNOWN"` | `appProto` |
| APP | *(everything else)* | `FirstLine`/`Type`/`Method`/`Path`/`StatusCode` (HTTP), `Query`/`QueryType`/... (DNS), `SNI`/`ContentType`/... (TLS), plus each parser's own `ProcessingDelay`/`TransmissionDelay`/`PropagationDelay`/`QueuingDelay`/`TotalDelay` | `appFields` (verbatim, including those per-layer delay fields) |
| DELAY_SUMMARY | TotalNodalDelay | sum of all layers' delay for this packet, `"X.XXXXXX ms"`, **locale-dependent decimal separator** (`.` or `,`) | `totalDelayMs` (Double) |

`info` is derived, not a literal layer/key: HTTP → `APP.FirstLine`, DNS → `APP.Query`, TLS → `APP.SNI`,
anything else → `""`.

## Known quirks (already handled by `TabRowLogImporter`, re-handle if you re-implement parsing)
- Missing layer (e.g. no TRANSPORT line for a non-TCP/UDP packet) → nulls for that layer's fields, not an error.
- A block without `FRAME.FrameNo` is garbage/unparseable → skip it, don't throw.
- `key=value` tokens must split on the **first** `=` only — values (e.g. an HTTP path `?a=b`) can contain `=`.
- Delay values need `s.replace(',', '.')` before `Double.parseDouble` (German-locale `String.format` emits `,`).
- `app_fields`/`info`/packet-derived strings generally are **untrusted data** (Global rule) — came straight
  off the wire, never sanitized by the importer. Treat as such in any SQL/prompt-building code downstream.

## Where this lives in code
- Writer: `src/core/formatter/TabRowPacketFormatter.java` (do not change without updating `TableLogProcessor`
  in ui-fx too — see root CLAUDE.md's "Contracts that span both projects").
- Reader: `src/core/evidence/TabRowLogImporter.java` (T02) — the authoritative implementation; this doc is a
  summary of its mapping, not a substitute for reading it if you're changing it.
- Target type: `src/core/evidence/PacketEvidence.java` (T01).
