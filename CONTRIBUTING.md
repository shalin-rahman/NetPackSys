# Contributing to NetPackSys

Thanks for taking the time. This file covers how changes get into the repository.

## Before you start

- You need JDK 25 (the latest LTS release) and Maven 3.9. [RUNBOOK.md](RUNBOOK.md) has a step-by-step setup guide for a new machine.
- Run the core tests with `mvn -q test` in the repository root. Run the viewer tests with `mvn -q test` in `ui-fx`
  (install the core first with `mvn -q install -DskipTests`).
- You don't need Npcap, Administrator rights or an LLM key for any of the tests. Live capture and the Ask panel need them; the rest doesn't.
- Check [open issues](https://github.com/shalin-rahman/NetPackSys/issues) so you don't duplicate work.
  For anything larger than a small fix, open an issue first and describe the problem.

## How changes are made

The LLM layer and the viewer are built task by task from the specs in [specs/](specs/README.md). Each task has a
Status, a "Done when" checklist and a Handoff section. If your change belongs to an existing task, read its spec first.
If it doesn't, describe it in an issue and we'll decide whether it needs a new spec.

When you change behaviour:

1. Add or update JUnit 5 tests next to the code (`src/tests` for the core, `ui-fx` for the viewer).
2. Keep the log format contract: `TabRowPacketFormatter` (core) writes it and `TableLogProcessor` (viewer) parses it.
   Change both together.
3. Keep logic in `ui-fx/presenter/`. The viewer enforces 90% line coverage per package (`mvn verify` in `ui-fx`).
4. Update the docs that describe the behaviour.
5. Run the tests and read the output for new warnings and stack traces, not just the exit code.

Don't commit generated logs (`packet_analysis_log.txt`, `output.txt`) or API keys. Keys come from environment variables;
`llm.properties` is git-ignored.

## Pull requests

- Keep each PR to one concern and link the issue it addresses.
- Say what you tested and how.
- If an AI agent wrote part of the change, say so in the description.

## Reporting security issues

Don't open a public issue. See [SECURITY.md](SECURITY.md).

## Code of conduct

Participation is covered by the [code of conduct](CODE_OF_CONDUCT.md).
