# T17 — Parser robustness: non-TCP/UDP transport, TCP data offset, VLAN-tagged IPv4
Status: DONE | Depends: T00 | RQ: 1,2 | Size: M

## Goal
ICMP and other non-TCP/UDP packets, TCP segments with options, and 802.1Q-tagged IPv4 frames are parsed and
logged instead of being dropped or losing layers.

## Motivation
Raised 2026-12-14 by a whole-codebase code review (findings 1–3, all confirmed against the code the same day).
All three bugs make packets disappear without any error, because `PacketProcessor` runs each packet in a
virtual-thread task and no one reads the `Future`.
1. `TransportParser.parse` (line 94): when proto is neither 6 nor 17, `m` still holds the five delay keys, so
   `!m.isEmpty()` is true. `PacketContext.addLayer("TRANSPORT", …)` then calls `Integer.parseInt(null)` on
   `SrcPort`, which throws `NumberFormatException`. With the `ICMP` filter, the log is empty even though
   `matchesFilter` supports ICMP.
2. `TransportParser.parse` (line 46): `headerLen = (raw[12] >> 4) * 4` shifts a signed byte. A data offset ≥ 8
   (`0x80`–`0xF0`: SYNs, anything carrying timestamps) gives a negative `headerLen`, so `Arrays.copyOfRange`
   throws. A `headerLen` larger than `raw.length` throws too. Most live TCP traffic, including HTTP and TLS, is
   affected.
3. `LinkParser.parse` (line 80): the VLAN branch already sets `raw` to start at the IP header (offset 18), and
   the `0x0800` branch then strips another 14 bytes. `NetworkParser` gets bytes from the middle of the IP header
   and rejects the version nibble, so VLAN-trunk packets have no NETWORK, TRANSPORT or APP layer.

## Scope
- Modify: `src/core/parser/TransportParser.java`, `src/core/parser/LinkParser.java`
- Create tests: `src/tests/core/parser/TransportParserTest.java`, `src/tests/core/parser/LinkParserTest.java`
  (neither exists yet). Model them on `NetworkParserTest`.
- Out of scope: adding an ICMP *field* parser (type/code). This task only stops the crash. IPv6 (`0x86DD`)
  still gets no NETWORK layer, as today. `PacketProcessor`'s unobserved-future error reporting belongs to a
  follow-up if wanted, not here.

## Contract
- `TransportParser`: when proto is not 6 or 17, return without `addLayer("TRANSPORT", …)`. The packet keeps
  FRAME/LINK/NETWORK and is still written (NETWORK carries `ProtoName`, for example `ICMP`). Whether to call
  `ctx.addDelayInfo("TRANSPORT", …)` for such packets: pick the simplest choice that keeps `DELAY_SUMMARY`
  consistent, and record it in the Handoff.
- TCP: `headerLen = ((raw[12] & 0xFF) >> 4) * 4`. If `headerLen < 20` or `headerLen > raw.length`, treat the
  segment as malformed: still emit the TRANSPORT layer with ports, `Proto=TCP` and flags, with `PayloadLen=0`
  and an empty next-layer payload. It never throws.
- `LinkParser`: compute the IP payload from one offset, 18 for an 802.1Q/802.1ad-tagged frame and 14 otherwise.
  The tagged `0x0800` case hands `NetworkParser` bytes starting at the IP version byte.
- No public API change.

## Acceptance tests
`TransportParserTest`:
1. ICMP (proto 1) with a 16-byte payload → no exception, `ctx.layers()` has no `TRANSPORT`, NETWORK unchanged.
2. TCP SYN with a 40-byte header (byte 12 = `0xA0`) and a 0-byte payload → `PayloadLen=0`, ports right,
   `FlagsDesc` contains `SYN`.
3. TCP with a 32-byte header (`0x80`) and a 10-byte payload → `PayloadLen=10`, and the next-layer payload is
   exactly those 10 bytes.
4. TCP whose data offset claims 60 bytes but `raw.length` is 24 → no exception, `PayloadLen=0`.
5. The existing 20-byte-header TCP and UDP behaviour is unchanged (ports, `Proto`, `PayloadLen`).

`LinkParserTest`:

6. Untagged IPv4 frame → the payload starts with `0x45`.
7. 802.1Q-tagged IPv4 frame (`0x8100`, VLAN id 42) → a VLAN layer with `VLANID=42`, and the LINK payload
   starts with `0x45` (the IP version byte).
8. End to end through `PacketProcessor` (same pattern as `PacketProcessorTest`): a tagged IPv4/TCP frame
   produces NETWORK `SrcIP`/`DstIP` and TRANSPORT ports in the output rows.

## Done when
- [x] `bash tools/mvn.sh -q test -Dtest='TransportParserTest,LinkParserTest'` green
- [x] `bash tools/mvn.sh -q test` green (no drop from the previous Handoff's root total)
- [x] Manual (needs Admin + Npcap; leave to the user): a live capture with `ping` running and the `ICMP` filter
      writes ICMP rows

## Context
- `src/core/parser/TransportParser.java`, `src/core/parser/LinkParser.java`, `src/core/parser/NetworkParser.java`
  (lines that read `raw[0]`, signatures only), `src/core/PacketContext.java` lines 50-65
- `src/tests/core/parser/NetworkParserTest.java` (test pattern), `src/tests/core/processor/PacketProcessorTest.java`
  (end-to-end pattern), `src/core/util/SyntheticPacketFactory.java` (signatures only)
- `specs/_context/log-format.md`

## Handoff
**2026-12-16** — Code + tests done; only the manual live-ICMP check is left (user, Admin + Npcap).
- `TransportParserTest` 6 + `LinkParserTest` 3 green; full root suite 238/238 green (includes T15's uncommitted HttpParserTest). Only the expected sqlite warnings.
- Non-TCP/UDP: `TransportParser` returns right after reading `Proto`, with no TRANSPORT layer and no TRANSPORT `DelayInfo`. DELAY_SUMMARY then sums only the layers that exist, the same as the existing `raw.length < 8` early return.
- Malformed TCP offset (<20 or >len): `headerLen = raw.length`, so `PayloadLen=0` and the next-layer payload is empty; ports, Proto and flags are still emitted.
- `LinkParser`: one `ipOffset` (14 or 18). LINK is now added before VLAN, matching `_context/log-format.md` (FRAME, LINK, [VLAN], …); before this it was VLAN, LINK. Both carry the same IP payload.
- Extra test beyond the spec: data offset < 20 (0x10) → malformed.
- **Manual, passed (same day):** 20 s live capture on Wi-Fi with the `ICMP` filter while pinging the gateway wrote 16 ICMP rows (8 requests, 8 replies), no TRANSPORT layer. Run elevated through `PacketAnalyzerApp.run()` (the UI dialog has no ICMP box).
- Observed there: `run()` returned 260, the packets captured, not the 16 written. Fixed the same day (user request): `run()` and `CaptureFailedException.packetsBeforeFailure()` now count the packets written. Every `CaptureFailedException`, 0 packets included, now shows "Capture stopped early" (T16 Contract updated). Root 251, ui-fx 173 green, `mvn verify` passed; not re-run live.
