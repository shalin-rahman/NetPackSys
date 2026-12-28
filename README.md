# NetPackSys

![License: MIT](https://img.shields.io/badge/license-MIT-green)
![Status: pre-release](https://img.shields.io/badge/status-pre--release-orange)
[![CI](https://github.com/shalin-rahman/NetPackSys/actions/workflows/ci.yml/badge.svg)](https://github.com/shalin-rahman/NetPackSys/actions/workflows/ci.yml)
![Java 25](https://img.shields.io/badge/Java-25-blue)
![JavaFX viewer](https://img.shields.io/badge/UI-JavaFX-informational)

**A Java packet analyzer that parses traffic layer by layer, shows where each layer spends its time, and answers plain-English questions about a capture with answers checked against the captured evidence.**

![NetPackSys social card](assets/social-preview.png)

NetPackSys captures packets with [pcap4j](https://github.com/kaitoy/pcap4j), or generates repeatable synthetic traffic when you have no
network access or admin rights. Each packet goes through a chain of parsers (frame, link, network, transport, then HTTP, DNS or TLS).
Every layer gets a processing, transmission, propagation and queuing delay. Results go to a readable log and a SQLite evidence store.
A JavaFX viewer shows the packets, statistics and alerts, and an Ask panel turns questions into validated, read-only queries.

It is pre-release research code. [Releases](https://github.com/shalin-rahman/NetPackSys/releases) are marked pre-release; there is no package on Maven or GitHub Packages.

## Why

- **See delay per layer, not just per packet.** Every packet carries a four-part delay breakdown for each layer and a named bottleneck.
- **Try it with nothing installed but Java.** Simulation Mode needs no Npcap, Administrator rights or network.
- **Questions can't write to your data.** An LLM's query plan is validated and run read-only against the evidence store, with role-based column access.
- **Explanations are checked.** The grounded-answer pipeline verifies each claim against the evidence before showing it.
- **Add a protocol with one class.** Application parsers and capture sources sit behind small interfaces ([design notes](docs/ARCHITECTURE.md)).

## Download for Windows

Get `NetPackSys-<version>-windows-x64.zip` from [Releases](https://github.com/shalin-rahman/NetPackSys/releases) (v1.1.0 or later), extract it and run `NetPackSys.exe`. Java is included. For live capture, run `install-npcap.cmd` once. The programs are not code-signed, so Windows may warn the first time; see the [Code signing policy](#code-signing-policy).

## Quick start (from a checkout)

You need JDK 25 (the latest LTS release) and Maven 3.9.

```bash
git clone https://github.com/shalin-rahman/NetPackSys.git
cd NetPackSys
mvn -q package -DskipTests
java -jar target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar
```

At the prompts, enter `sim` (Simulation Mode), a duration in seconds, and `ALL` for protocols. A 3-second run prints:

```text
? Running in SIMULATION mode.
 Capturing for 3s, protocols=[ALL]

=== FINAL PACKET ANALYSIS REPORT (15 filtered packets / 15 total) ===
FRAME      FrameNo=2  UsedNetwork=SIMULATED  Len=71  ...  TotalDelay=0.192300 ms
LINK       DstMAC=00:00:00:00:00:00  SrcMAC=00:11:22:33:44:55  EtherType=0x0800  ...  LinkRate=1000 Mbps  Distance=100.0 m
NETWORK    SrcIP=192.168.0.2  DstIP=8.8.8.8  TTL=64  ProtoName=UDP  ...  HopDistance=500 km
TRANSPORT  SrcPort=51322  DstPort=53  Proto=UDP  PayloadLen=29  ...
APP        AppProto=DNS  Type=Query  QueryType=A  Query=example.com  ...
DELAY_SUMMARY  TotalNodalDelay=4.943119 ms  ...  PropagationPercent=50.6%  Bottleneck=Propagation
```

(Columns trimmed; the full tab-separated rows go to `packet_analysis_log.txt`.) In Simulation Mode the delays come from the tool's
per-layer model, with fixed link-rate and distance assumptions shown in the rows, not from measured timings.

Live capture needs Npcap (Windows) or libpcap and Administrator rights. To run the viewer, install the core first:

```bash
mvn -q install -DskipTests
cd ui-fx
mvn javafx:run
```

[RUNBOOK.md](RUNBOOK.md) walks through setup on a clean Windows machine, lists every dependency and gives a
[demonstration script](RUNBOOK.md#9-demonstration).

## Use the Ask panel (optional)

Questions go to an LLM provider you configure with `NPS_LLM_*` environment variables or a git-ignored `llm.properties`
(template: [llm.properties.example](llm.properties.example)). The code has clients for Groq (the default), OpenAI, OpenRouter, any
OpenAI-compatible endpoint, Anthropic and Gemini, with failover across several keys. Keys never go in files.

## What works today

| Capability | Where | Status |
|---|---|---|
| Live capture (pcap4j) and simulated capture | CLI, viewer | Done |
| Layered parsing, HTTP (incl. `Host`), DNS, TLS | `core.parser` | Done |
| Per-layer nodal delay and bottleneck | log, viewer | Done |
| SQLite evidence store and log importer | `core.evidence` | Done |
| Port-scan and suspicious-sender alerts | Security tab | Done |
| JavaFX viewer: table, filter, packet detail, statistics, demo scenarios | `ui-fx` | Done |
| Natural-language query with validation and read-only execution | Ask panel | Done |
| Claim-by-claim answer verification | Ask panel | Done |
| Evaluation harnesses for query accuracy and grounded answers | [eval/](eval/query-accuracy/README.md) | Run once with one model; [human annotation is open](specs/T12-grounded-answer-eval-harness.md) |
| Network monitor and ISP evidence report | viewer, Tools menu | Done |
| Project report | [T18](specs/T18-project-report.md) | Written, under review |
| CI (core tests on Linux and Windows, viewer tests on Windows) | `.github/workflows/ci.yml` | Passing on GitHub |
| GitHub Release with a Windows package | [Releases](https://github.com/shalin-rahman/NetPackSys/releases), `.github/workflows/release.yml` | Pre-release |
| Published Maven package | – | Planned |

Test suites at the time of writing: 466 core tests and 220 viewer tests, all passing.

## Limits

- Parsers cover HTTP, DNS and TLS over TCP and UDP. Other application protocols show as `UNKNOWN`.
- Delay values are modelled, not measured.
- Answer accuracy depends on the LLM you configure. Claim checking is automatic and has known limits, listed in
  [eval/grounded-answer/README.md](eval/grounded-answer/README.md).

## How it compares

[Wireshark](https://www.wireshark.org/) and tshark decode far more protocols and are the right choice for general capture work.
NetPackSys is narrower: it models delay per layer, keeps the results in a queryable store, and tests whether LLM answers about a
capture can be tied back to evidence.

## Documentation

| If you want to... | Read |
|---|---|
| Set up, run and demonstrate on a new machine | [RUNBOOK.md](RUNBOOK.md) |
| Use the viewer | [docs/USER_MANUAL.md](docs/USER_MANUAL.md), [ui-fx/README.md](ui-fx/README.md) |
| Understand the design | [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) |
| See task status and decisions | [specs/README.md](specs/README.md) |
| Reproduce the evaluations | [eval/query-accuracy/README.md](eval/query-accuracy/README.md), [eval/grounded-answer/README.md](eval/grounded-answer/README.md) |

## Contributing

Start with [CONTRIBUTING.md](CONTRIBUTING.md). Report security problems privately as described in [SECURITY.md](SECURITY.md).
Everyone taking part follows the [code of conduct](CODE_OF_CONDUCT.md).

If NetPackSys is useful to you, a star helps other people find it. To cite it, use the "Cite this repository" button
([CITATION.cff](CITATION.cff)).

## Code signing policy

Current packages are not signed. The policy below applies once SignPath Foundation accepts the project.

Free code signing provided by [SignPath.io](https://about.signpath.io), certificate by [SignPath Foundation](https://signpath.org)

- Committer, reviewer and approver: [shalin-rahman](https://github.com/shalin-rahman)
- Privacy: NetPackSys sends data to other systems only through features you start:
  - **Ask panel and LLM queries**, once you configure an API key: your question and data from the capture, which can include IP addresses, go to the LLM provider you chose.
  - **Traffic generator** (optional during a live capture): sends DNS queries and small connections to test hosts such as `example.com` and `1.1.1.1`.
  - **Network Monitor** (after you press Start or run its speed test): contacts public DNS servers and Cloudflare to measure your connection.

## License

MIT. See [LICENSE](LICENSE).
