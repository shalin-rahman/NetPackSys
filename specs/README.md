# LLM Layer — Task Specs (RQ1 + RQ2)

One file = one task = one Claude Code session. A task is **done** only when its
"Done when" checklist is green. Specs are the source of truth; code follows them.

## Session protocol (token-optimised)

0. **Session start — always ask first.** Before any work, read this README's Task index and the
   Handoff of the last DONE task, then ask the user (AskUserQuestion) with detailed options:
   which task to run (next ready task first, marked Recommended, with deps/size/what it delivers),
   and any open decision from Handoffs (each option with its trade-off). Never start a task unasked.
1. **Fresh session per task.** Start with `/clear`, then:
   `Do specs/T0X-<name>.md. Follow specs/README.md protocol.`
2. **Load only what the spec lists** under *Context*. Do not open `docs/`, generated
   logs, `target/`, or other specs. Use `grep` for anything else; never read whole large files.
3. **Tests first.** Write the *Acceptance tests* exactly as specified, run them, confirm they fail
   (compile failure counts), then implement until green.
4. **Verify narrow → wide.** `mvn -q test -Dtest=<TaskTests>` until green, then full `mvn -q test` once.
   Keep output small: show only failures/summary (e.g. pipe through `Select-String "Tests run:|FAIL|ERROR|BUILD"`).
   On failure, read the failing assertion from console output; `target/` is off-limits.
   Compare totals to the previous Handoff's baseline (root 64, ui-fx 26 after T00); a drop = regression.
5. **Stay in scope.** Touch only files under *Scope*. If something else is needed, stop and add a
   new task file (`T0Xb-...md`) instead of growing this one.
6. **Close out — always update before the session ends (≤ 10 lines):** in the task spec set `Status`
   (DONE / IN PROGRESS / BLOCKED) and fill *Handoff* (what passed with test counts, decisions, deviations,
   follow-ups, open questions for the user); update the Status column in the Task index below; add any new
   `T0Xb` spec. Do this even if the task is unfinished or blocked. If anything changes later in the
   session (new decision, test result, split), update the spec and index again.
   The next session reads Handoff, not the chat history.
7. **Commit** only after the user confirms.
8. No subagents. Avoid `/compact`; if a task cannot finish in one session, split it.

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
| T01 | Evidence store (SQLite, read-only access) | T00 | 1,2 | M | TODO |
| T02 | Tab-row log importer | T01 | 1,2 | M | TODO |
| T03 | Seeded scenario datasets | T01 | 1,2 | M | TODO |
| T04 | `LlmClient` abstraction + scripted fake | T00 | 1,2 | S | TODO |
| T05 | `QuerySpec` + `QueryValidator` + `AccessPolicy` | T00 | 1 | M | TODO |
| T06 | `QueryCompiler` + `ReadOnlyExecutor` | T01,T05 | 1 | M | TODO |
| T07 | NL→query pipeline | T04,T06 | 1 | M | TODO |
| T08 | RQ1 evaluation harness + question set | T03,T07 | 1 | M | TODO |
| T09 | `EvidenceBundle` + grounded prompt builder | T06 | 2 | M | TODO |
| T10 | `ClaimVerifier` | T09 | 2 | M | TODO |
| T11 | Grounded answer pipeline (conditions A/B/C) | T04,T09,T10 | 2 | M | TODO |
| T12 | RQ2 evaluation harness + scenario set | T03,T11 | 2 | M | TODO |
| T13 | UI "Ask" panel with citations (ui-fx) | T07,T11 | 1,2 | M | TODO |

Critical path: T00 → T01 → T05 → T06 → T07 → T08 (RQ1 result) → T09 → T10 → T11 → T12 (RQ2 result).
T02, T03, T04 can run in any order once their deps are met. T13 is last (UI coverage gate is 90%).

## Package layout (all in core, so it is testable without JavaFX)
```
src/core/evidence/         PacketEvidence, SqliteEvidenceStore, TabRowLogImporter
src/core/llm/              LlmClient, LlmRequest, LlmResponse, ScriptedLlmClient (test), HttpLlmClient
src/core/llm/query/        QuerySpec, QueryIntent, QueryValidator, AccessPolicy, Role,
                           QueryCompiler, ReadOnlyExecutor, NlQueryService
src/core/llm/grounding/    EvidenceBundle, PromptBuilder, Claim, ClaimVerifier, GroundedAnswerService
src/core/eval/             Rq1Evaluator, Rq2Evaluator, ScenarioDatasets (main classes → CSV)
eval/rq1/, eval/rq2/       question/scenario JSONL + results/*.csv
src/tests/core/...         mirrors the above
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
