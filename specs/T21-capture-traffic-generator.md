# T21 — Capture traffic generator (live capture)
Status: DONE | Depends: T20 | RQ: 1,2 | Size: L

## Goal
While a live capture runs, NetPackSys can itself send a small, rate-limited mix of DNS lookups, plain HTTP GETs
and HTTPS (TLS ClientHello) requests out of the captured adapter, so every live capture reliably contains
HTTP/DNS/TLS rows to analyse, query and ask about. Opt-in from the CLI and from the UI's New Capture dialog.

## Motivation
User request 2026-12-16. A live capture only sees whatever traffic happens to pass: T17's live run captured 260
packets but wrote 16 after the protocol filter, and an idle adapter gives "Capture finished but recorded no
packets". Simulation Mode never touches the network. Generated real traffic makes live demos, manual checks
(T16/T17-style) and later detection-accuracy work (T18 gap #3) repeatable.

## Decisions (settled by the user 2026-12-16)
1. **Port probe: included, private addresses only.** A separate opt-in TCP connect probe against a user-typed
   host in 10.0.0.0/8, 172.16.0.0/12, 192.168.0.0/16 or 169.254.0.0/16; anything else is refused with a short
   message. Needs an explicit confirmation each capture. Ports 1–60 (includes 23) plus 445 and 3389 = 62 ports, so it crosses
   `PortScanDetector`'s 50-port threshold and `SuspiciousTrafficDetector`'s watchlist.
2. **DNS path: hand-built UDP query** to a resolver (default `1.1.1.1`, override with `NPS_GEN_DNS`), socket bound
   to the adapter's IPv4, so the packets always cross the captured adapter and no OS cache answers them.
   On networks that block outside DNS the lookups count as failed; the hint names `NPS_GEN_DNS`.
3. **Order:** T20 → T21 → T20b.

## Scope
- Create in `src/core/capture/`: `TrafficGenerator`, `TrafficActions` (I/O seam), `SocketTrafficActions`,
  `GeneratorOptions`, `GeneratorReport`, `ProbeTarget` (private-address validation)
- Modify: `src/core/PacketAnalyzerApp.java` (start/stop the generator around the capture),
  `src/core/ui/ConsoleUI.java` + `src/core/ui/UserSelection.java` (traffic y/N, probe y/N, probe host, confirm),
  `src/core/PacketAnalyzer.java` (pass options + adapter address)
- ui-fx: `PacketLogViewer.java` (traffic checkbox, probe checkbox + host field, confirmation dialog in New Capture),
  `presenter/UserMessages.java` (generator/probe summary in `captureResult`), new `presenter/CaptureOptionsPresenter.java`
  (enable rules, host validation message, confirmation text; under the 90% gate)
- Tests: `src/tests/core/capture/TrafficGeneratorTest.java`, `SocketTrafficActionsTest.java` (local loopback
  servers only), `ProbeTargetTest.java`, `ConsoleUITest` additions, `PacketAnalyzerAppTest` addition,
  `ui-fx/tests/presenter/UserMessagesTest.java`, `ui-fx/tests/presenter/CaptureOptionsPresenterTest.java`
- Out of scope: Simulation Mode changes, a ground-truth label file for precision/recall (note as follow-up), IPv6,
  user-defined target lists or port lists, probing public or hostname targets, UDP probes.

## Contract
```java
package core.capture;

public record GeneratorOptions(boolean enabled, InetAddress localAddress /* null = OS chooses */,
        List<String> hosts /* default example.com, example.org, example.net */,
        InetAddress dnsResolver /* default 1.1.1.1, env NPS_GEN_DNS */,
        Duration interval /* default 500 ms, min 200 ms */, Set<String> protocols /* Config's filter */,
        ProbeTarget probe /* null = no probe */) {
    public static GeneratorOptions disabled();
}

public record ProbeTarget(InetAddress host) {
    public static final List<Integer> PORTS;     // 1..60 (includes 23) + 445 + 3389 = 62 distinct
    /** Parses a dotted IPv4 literal (no hostnames, no DNS); empty unless private/link-local and not the local address. */
    public static Optional<ProbeTarget> parse(String text, InetAddress localAddress);
}

public interface TrafficActions {               // one call = one small exchange; throws IOException on failure
    void dnsQuery(String name) throws IOException;
    void httpGet(String host) throws IOException;   // port 80, "GET / HTTP/1.1", Host header, Connection: close
    void httpsGet(String host) throws IOException;  // port 443, TLS handshake with SNI, then close
    boolean tcpConnect(InetAddress host, int port) throws IOException; // 300 ms timeout; true = open, false = refused/timeout
}

public record GeneratorReport(int dns, int http, int https, int failed, int probed, int openPorts) {
    public int sent();                           // dns + http + https (probes counted separately)
}

public final class TrafficGenerator implements AutoCloseable {
    public TrafficGenerator(GeneratorOptions opts, TrafficActions actions, Clock clock);
    public void start();                         // one virtual/daemon thread; no-op when !enabled
    public GeneratorReport stopAndReport();      // stops within one interval + action timeout; idempotent
    public void close();                         // = stopAndReport() ignoring the result
}
```
Rules:
- Kinds follow the protocol filter: DNS if `ALL|DNS|UDP`, HTTP if `ALL|HTTP|TCP`, HTTPS if `ALL|TLS|TCP`.
  No kind left → generator does nothing and the report is all zeros.
- Round-robin over kinds × hosts, one action per `interval`. DNS names are `nps-<8 random hex>.<host>` so no
  cache answers them (NXDOMAIN is still a full DNS exchange). HTTP/HTTPS go to the bare host.
- Every socket binds to `localAddress` when set; connect/read timeout 2 s per action.
- A failing action increments `failed`, never stops the generator, never prints an exception or `getMessage()`.
  After 5 consecutive failures, back off to one attempt per 5 s.
- `PacketAnalyzerApp`: starts the generator ~300 ms after `startCapture` begins and calls `stopAndReport()`
  before draining the executor; prints `" Generated traffic: <dns> DNS, <http> HTTP, <https> HTTPS (<failed> failed)"`.
  The report is available to callers (`lastGeneratorReport()`), also when the capture throws `CaptureFailedException`.
- Simulation Mode (`iface == "sim"`) never starts it; the CLI does not ask, the UI checkbox is disabled with tooltip
  "Simulation Mode sends no real traffic".
- `localAddress` = the chosen adapter's first IPv4 from `PcapNetworkInterface.getAddresses()`; none → null + one line
  "Generated traffic may not leave through <adapter>".
- Port probe (only when `probe != null`): runs once, in its own thread, starting ~2 s into the capture, at most
  20 connects/s over `ProbeTarget.PORTS` in ascending order, each socket bound to `localAddress`. A refused or
  timed-out connect is a normal result (counts in `probed`, not `failed`); an open port is closed at once, nothing
  is sent. Stops early when the capture stops. Never retried, never repeated within a capture.
- `ProbeTarget.parse` accepts only 10/8, 172.16/12, 192.168/16, 169.254/16; rejects public, loopback, multicast,
  broadcast, the capturing adapter's own address (Windows keeps self-traffic off the wire), hostnames and garbage.
- CLI prompts (live only), in order:
  `Generate test traffic during the capture (DNS/HTTP/HTTPS to example.com)? [y/N]:` — blank, end of input or
  anything not y/yes → No (non-y/n text prints "Not recognised; not generating traffic.").
  If yes: `Also probe ports on a private host you own? [y/N]:` → if yes: `Host to probe (e.g. 192.168.1.1):` —
  invalid → "Only private addresses (10.x, 172.16-31.x, 192.168.x, 169.254.x) can be probed; skipping the probe."
  Then `Connect to 62 ports on <host>? Only probe hosts you own. [y/N]:` — anything but y/yes → probe skipped.
- UI (New Capture dialog): checkbox "Generate test traffic (DNS, HTTP, HTTPS to example.com)", default off,
  remembered for the session. Under it, enabled only when that is ticked: checkbox "Also probe ports on:" + host
  field (prompt text `192.168.1.1`), never remembered. Invalid host → inline error, Start disabled. On Start a
  confirmation "Connect to 62 ports on <host>? Only probe hosts you own." [Probe] [Cancel]; Cancel returns to the
  dialog. Simulation Mode disables both.
- `UserMessages.captureResult` appends "· generated <n> requests" (and "<f> failed" if any) and, when probed,
  "· probed <p> ports on <host> (<o> open)". `sent()==0 && failed>0` adds hint "No generated request got through —
  check the network connection or firewall (or set NPS_GEN_DNS to your router)."
- Console summary adds `" Probed <p> ports on <host>: <o> open"` when a probe ran.

### Examples
```
CLI, live adapter "Ethernet" (192.168.1.20), protocols ALL, 30 s
  Generate test traffic during the capture (DNS/HTTP/HTTPS to example.com)? [y/N]: y
  Also probe ports on a private host you own? [y/N]: y
  Host to probe (e.g. 192.168.1.1): 192.168.1.1
  Connect to 62 ports on 192.168.1.1? Only probe hosts you own. [y/N]: y
  ...
  Generated traffic: 20 DNS, 19 HTTP, 19 HTTPS (0 failed)
  Probed 62 ports on 192.168.1.1: 3 open
Log rows (sample)
  UDP 192.168.1.20:53122 -> 1.1.1.1:53     DNS  A nps-3fa91c0e.example.com
  TCP 192.168.1.20:50211 -> 93.184.215.14:80  HTTP GET /  host=example.org
  TCP 192.168.1.20:50212 -> 93.184.215.14:443 TLS  ClientHello sni=example.net
  TCP 192.168.1.20:50300 -> 192.168.1.1:445   TCP
Security tab
  PS1  PORT_SCAN           192.168.1.20 -> 192.168.1.1   62 distinct ports ...
  ST1  SUSPICIOUS_TRAFFIC  192.168.1.20 -> 192.168.1.1   ports 23, 445, 3389
Rejected probe hosts: 8.8.8.8, 127.0.0.1, 192.168.1.20 (own address), router.local, 192.168.1
```

## Acceptance tests (no network: fake `TrafficActions` or loopback servers)
1. Generator with a recording fake + fixed clock, protocols `ALL`, 3 hosts, 9 ticks → kinds cycle DNS, HTTP, HTTPS
   across the hosts; DNS names match `nps-[0-9a-f]{8}\.example\.(com|org|net)`.
2. Protocols `{DNS}` → only DNS calls; `{TCP}` → only HTTP/HTTPS; `{ICMP}` → no calls, report all zeros.
3. A fake that throws `IOException` on HTTP → `failed` counts it, DNS/HTTPS continue; 5 consecutive failures → back-off.
4. `stopAndReport()` returns within interval + 100 ms with a blocked-free fake, and is idempotent.
5. `disabled()` → `start()` spawns no thread; report zeros.
6. `SocketTrafficActions.httpGet` against a loopback `ServerSocket` → server receives `GET / HTTP/1.1` with `Host:`;
   `dnsQuery` against a loopback `DatagramSocket` → a well-formed DNS query (QDCOUNT=1, the asked name).
7. `PacketAnalyzerApp` with a fake capture + fake actions → generator started and stopped, report exposed; with
   `iface=sim` → never started.
8. `ConsoleUI`: `y` → enabled; blank/EOF/`n` → disabled; `maybe` → disabled + message; never asked for `sim`.
9. `UserMessagesTest`: capture result with report (12 sent, 0 failed) / (0 sent, 4 failed) / (probed 62, 3 open) → texts above.
10. `ProbeTargetTest`: accepts 10.1.2.3, 172.16.0.1, 172.31.255.254, 192.168.1.1, 169.254.1.1; rejects 172.15.0.1,
    172.32.0.1, 8.8.8.8, 127.0.0.1, 224.0.0.1, 255.255.255.255, the local address, `router.local`, `192.168.1`, blank.
    `PORTS` has 62 distinct entries incl. 23, 445, 3389; no DNS lookup happens for any input.
11. Generator with a probe + recording fake → `tcpConnect` called once per port in ascending order, ≤ 20/s on the
    fake clock, refused counts in `probed` not `failed`; stopping mid-probe ends it; no probe when `probe == null`.
12. `SocketTrafficActions.tcpConnect` to a loopback `ServerSocket` port → true; to a closed loopback port → false.
13. `ConsoleUI`: probe path — valid host + `y` confirm → probe set; invalid host → message, no probe; confirm `n`/blank/EOF → no probe.
14. `CaptureOptionsPresenterTest`: probe controls disabled unless traffic ticked and not sim; invalid host → error text +
    Start disabled; confirmation text names the host and 62 ports.

## Done when
- [x] Tests 1–14 green; root and ui-fx full runs green; ui-fx `mvn verify` keeps 90%; no new WARNING/ERROR lines.
- [x] Manual (Npcap + Admin, real adapter, protocols ALL, 30 s, generator on): log has DNS, HTTP (with `Host`)
      and TLS rows from the adapter's IP; console/status shows the generated summary; Security scan shows **no**
      port-scan alert (proves T20 finding 4 fixed).
- [x] Manual: same with the network unplugged → capture completes, summary shows failures + hint, no stack trace.
- [x] Manual: same with a probe of the user's own router → Security scan shows one PORT_SCAN alert and one
      SUSPICIOUS_TRAFFIC alert per watchlisted probed port (23, 445, 3389 with the default watchlist) from the
      adapter's IP to the router; summary shows probed/open counts.

## Context
- `src/core/capture/*`, `src/core/PacketAnalyzerApp.java`, `src/core/ui/ConsoleUI.java`, `src/core/ui/UserSelection.java`,
  grep `PacketAnalyzer.java` for the `Config(` calls, grep `PacketLogViewer.java` for `displayCaptureConfigurationDialog`,
  `ui-fx/presenter/UserMessages.java` (`captureResult`), `specs/_context/log-format.md`.

## Handoff
2026-12-17 — code complete, IN_PROGRESS until the 3 manual checks pass. Tests 1–14 green: root 348/0 fail (new: ProbeTargetTest 27,
TrafficGeneratorTest 15, SocketTrafficActionsTest 7, +9 ConsoleUITest, +4 PacketAnalyzerAppTest); ui-fx verify 202/0 fail, 90% gate met.
Decisions: Config unchanged; generator passed via new `PacketAnalyzerApp(Config, GeneratorOptions)` (+ test seam with TrafficActions).
`GeneratorOptions.live(protocols, local, probe)` reads NPS_GEN_DNS (IPv4 literal only); `firstIpv4(...)`, `withoutProbe()` added.
CLI asks the probe host before the adapter is final, so `ProbeTarget.parse(host, null)` there; PacketAnalyzerApp drops a probe of the
adapter's own address with one line. `TrafficGenerator` has package seams `tick()`, `Sleeper`, `requestStop()`, `awaitProbe()`.
`GeneratorReport.NONE` added; UI passes the probe host separately to the new `UserMessages.captureResult(..., report, probeHost)`.
Failure path (CaptureFailedException) still shows only the T16 message, without the generator summary.
Manual (user, Admin+Npcap): run the 3 "Done when" manual checks in CLI and New Capture; also check the dialog's tick/disable/error/confirm flow.
Follow-up: ui-fx/pom.xml uses -source/-target 21 → "location of system modules" WARNING (existed before T21); switch it to <release>21</release>.
2026-12-17 — both open items fixed (still IN_PROGRESS for the manual checks). ui-fx/pom.xml now uses `<release>21</release>`;
the "location of system modules" WARNING is gone. Failure path: new `UserMessages.withGeneratorSummary(msg, report, probeHost)`
(shares `generatorSummary` with `captureResult`) wraps the T16 message in `captureTask.setOnFailed`; T16 hint kept. +2 UserMessagesTest.
Root 348/0 fail; ui-fx verify 204/0 fail, 90% gate met. Remaining ui-fx WARNING is the javafx-controls effective-model one (pre-existing).
2026-12-17 — javafx-controls/-graphics 21.0.2 → 21.0.13 (21.0.2's parent pom has duplicate profile activations, the source of the
"6 problems ... effective model" WARNING); toolchain.md updated. ui-fx verify 204/0 fail, 90% gate met, no [WARNING]/[ERROR] lines.
Launch checked (`mvn javafx:run`): viewer opens on 21.0.13 and loads packet_analysis_log.txt. Its console JavaFX native-access/Unsafe
WARNINGs (JDK 25 on JavaFX 21) are identical on 21.0.2, so pre-existing; still to check: run_admin.ps1 as Admin.
2026-12-17 — ui-fx/pom.xml: profile `jdk23-javafx-access` (JDK 23+) gives javafx:run `--enable-native-access=javafx.graphics,ALL-UNNAMED`
and `--sun-misc-unsafe-memory-access=allow`; the JavaFX startup WARNINGs are gone. Checked: `mvn javafx:run` and run_admin.ps1 (elevated)
both open the viewer; verify 204/0 fail. PacketLogViewer.java:470 now uses CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN (the deprecated
CONSTRAINED_RESIZE_POLICY's documented replacement); clean compile with -Xlint deprecation is warning-free; table layout unchanged.
2026-12-17 — manual checks 1 and 3 PASS (CLI, elevated, Wi-Fi adapter [5], 30 s, ALL, generator on; logs scanned with the viewer's
default detectors: 50 ports / 20 hosts / 10 min, watchlist 23,445,3389,4444,6667). Check 1: `19 DNS, 19 HTTP, 18 HTTPS (0 failed)`;
DNS 35 / HTTP 113 (18 with Host) / TLS 542 rows from the adapter IP; 0 alerts. Check 3 (probe of own gateway): `Probed 62 ports: 1 open`;
1 PORT_SCAN (62 ports) + 3 SUSPICIOUS_TRAFFIC (ports 23, 445, 3389). The detector alerts per watchlisted port, so the user changed
the check-3 wording from "one SUSPICIOUS_TRAFFIC" to one per watchlisted probed port. Still IN_PROGRESS: check 2 (network unplugged) is
the user's to run. Not T21: in the CLI, Enter at the interface prompt picks `sim`, not the shown suggestion.
2026-12-17 — DONE. Check 2 PASS: Wi-Fi disconnects did not hold (Windows rejoined within 4 s even with auto-connect off), so with the
user's OK an elevated script added a temporary outbound firewall block on java.exe, ran the same capture, and removed the rule (verified gone).
Result: capture completed (4800 packets), `0 DNS, 0 HTTP, 0 HTTPS (9 failed)` plus the "No generated request got through" hint, no stack
trace. Full runs: root 390/0 fail; ui-fx verify 204/0 fail, 90% gate met; no Maven [WARNING]/[ERROR] lines. JVM noise: SLF4J and SQLite
native access (expected), and in ui-fx "A Java agent has been loaded dynamically" (no code changed since the last entry, so not from T21;
it is not on CLAUDE.md's expected-noise list). The New Capture dialog's tick/disable/error/confirm flow was not driven by hand; its logic
is covered by the UserMessages/presenter tests.
2026-12-17 — two follow-up fixes, then all 3 live checks re-run in one elevated session with a blank interface answer. (1) CLI: Enter at the
interface prompt now takes the suggested adapter, not `sim` (`ConsoleUI.interfaceChoice`, +3 ConsoleUITest). (2) ui-fx/pom.xml: Surefire
loads byte-buddy-agent at startup (`-javaagent:${net.bytebuddy:byte-buddy-agent:jar} -Xshare:off`, jar path from
maven-dependency-plugin 3.7.0 `properties`). The "Java agent has been loaded dynamically" warning is gone (mockito-core 5.11 has no
Premain-Class; -Xshare:off stops the class-sharing warning the startup agent causes). Re-run: check 1 `19 DNS, 19 HTTP, 18 HTTPS (0 failed)`,
0 alerts; check 3 `Probed 62 ports on 192.168.68.1: 1 open`, 1 PORT_SCAN + 3 SUSPICIOUS_TRAFFIC (23, 445, 3389); check 2 (java.exe firewall
block) `0 DNS, 0 HTTP, 0 HTTPS (9 failed)` + hint; all three on [5] Wi-Fi, no stack trace, rule removed. Root 393/0 fail; ui-fx verify
204/0 fail, 90% gate met; the only JVM warnings left are the expected SQLite native-access lines.
