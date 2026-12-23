# Security policy

## Supported versions

NetPackSys has one pre-release, v1.0.0. Only the latest commit on the default branch gets security fixes.

## Reporting a vulnerability

Report vulnerabilities privately through GitHub: open the **Security** tab and choose **Report a vulnerability**.
Don't open a public issue.

Include the affected component and commit, steps to reproduce, and the impact you expect.

You should get a first reply within 7 days.

## Scope

In scope:

- The packet parsers (`core.parser`): crafted packets or capture files that cause a crash, a hang or unbounded memory use.
- The log importer and the viewer's log parser: crafted log files that cause a crash or write outside the intended folder.
- The evidence store and the LLM query path: anything that lets a model-generated query write to the database, read
  columns the caller's role may not see, or run SQL that `QueryValidator`/`ReadOnlyExecutor` should have refused.
- Handling of LLM API keys: a key written to a log, a file or the UI.

Out of scope:

- Findings that need Administrator rights or physical access to the machine.
- Wrong answers from an LLM. Report them as ordinary issues; the grounded-answer pipeline is research code and says so.
- Vulnerabilities in third-party dependencies with no effect on NetPackSys. Report those upstream.
