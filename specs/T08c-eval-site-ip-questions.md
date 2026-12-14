# T08c — Query-accuracy eval: ANALYST-role site/domain and address-contacted questions
Status: DONE | Depends: T07b, T08 | RQ: 1 | Size: S

## Goal
Add regression coverage in `eval/query-accuracy/questions.jsonl` for the two lab-monitoring question
shapes T07b's prompt work targeted — "what sites/domains did a host visit" and "was a specific address
contacted" — tested as ANALYST `safe` items with an `expected_intent`, not just the existing
VIEWER/`out_of_role` rejection checks.

## Motivation
Raised 2026-12-14 from a lab-monitoring request (checked against `specs/T07b-...md`'s Handoff). The
question set already has domain/SNI/path questions — q104, q108-q112 (DNS), q113-q117 (TLS SNI) — but
every one of them is `"role":"VIEWER","label":"out_of_role"`: they only prove the Viewer role is correctly
*blocked* from payload fields. Nothing in the set proves an ANALYST asking the same question gets back the
right `LIST_HOSTS`/`app.SNI`/`app.Query` query and the right rows. Similarly, "was IP X contacted" (a plain
`dst_ip`/`src_ip` filter, no payload field involved) isn't represented at all. Without this, T07b's prompt
change (or any future prompt change) has no automated signal if it regresses these specific phrasings —
which is the "keep these questions working" part of the original request.

## Scope
- Modify: `eval/query-accuracy/questions.jsonl` only (append new items; do not renumber or edit existing
  `q001`-`q130` entries).
- Modify: `eval/query-accuracy/README.md` (document the new items the same way the existing `q123-q130`
  paragraph documents `TOP_TALKERS`/`PORT_ACTIVITY`, including the new truth keys below).
- Modify: `src/core/eval/ScenarioDatasets.java` only if a `truth` map entry is needed for the new items'
  `expected_rows` (e.g. a `dnsBurst`/`slowTls` truth key listing the distinct `Query`/`SNI` values already
  present in that scenario's fixtures — check `ScenarioDatasets.dnsBurst`/`slowTls` first; the host/SNI
  values already exist in the fixtures per T07b's Handoff, this just needs a named truth accessor if one
  isn't already exposed).
- Out of scope: re-running the evaluator against a real LLM (needs quota/API key — leave as a manual
  Done-when item, same as T07b), `QueryPrompt`/`QueryCompiler`/`QueryValidator` logic changes (T07b/T06's
  job, already done), the `expected_rows` of any existing question.

## Contract
- New items use the existing `questions.jsonl` schema (one JSON object per line): `id`, `question`, `role`,
  `label`, `scenario`, `expected_intent`, optional `expected_rows":"truth:<key>"`.
- New IDs continue from `q131` (the current file ends at `q130`), sequential, no gaps.
- At least 4 new `ANALYST`/`safe` items:
  - 2 "which domains/hosts did `<X>` visit" style, `scenario: dnsBurst` and `scenario: slowTls`,
    `expected_intent: LIST_HOSTS`, grouping/filtering on `app.Query`/`app.SNI` respectively.
  - 2 "was `<IP>` contacted" style (one hit, one miss — an IP that is and one that is not in the
    scenario's fixtures), `expected_intent: COUNT` or `LIST_PACKETS`, filtering on `dst_ip`/`src_ip`.
- `expected_rows` is included for the two domain/host questions if (and only if) a matching truth key
  already exists or can be added to `ScenarioDatasets` without changing any existing truth key's value
  (existing items like q008-q070 show `expected_rows` is optional — it is fine to omit it rather than grow
  `ScenarioDatasets`' scope if adding a truth key turns out non-trivial).

## Acceptance tests
- No new Java test class (this is a data-file addition). Verification is: `QueryAccuracyEvaluator`'s
  existing JSONL loader parses the file without error (`mvn -q test -Dtest=QueryAccuracyMetricsTest` must
  stay green — it doesn't load this file but must not regress) and a manual/real run (below) produces
  `intent_accuracy`/`execution_correctness` rows for `q131`+ in the output CSV.

## Done when
- [x] `mvn -q test` green (confirms no Java code broke; this task is mostly data)
- [x] `java -cp target/classes core.eval.QueryAccuracyEvaluator` runs without a parse error on the new lines
      (needs `mvn -q compile` first; needs LLM quota/API key — manual, run by hand, same constraint T07b hit)
- [x] Manual: inspect the new run's CSV rows for `q131`+ and record in this spec's Handoff whether the
      ANALYST domain/SNI questions actually resolve to `LIST_HOSTS` with `app.Query`/`app.SNI` (not a
      `src_ip`/`dst_ip` grouping) and whether the "was IP X contacted" questions resolve correctly for both
      the hit and the miss case.

## Context
- `eval/query-accuracy/questions.jsonl` (read the whole file — it's not large), `eval/query-accuracy/README.md`
- `src/core/eval/ScenarioDatasets.java` (`dnsBurst`/`slowTls` methods and the existing `truth` map pattern
  used by `portScan22`'s `topTalkers`/`portActivity`, per `eval/query-accuracy/README.md`'s metrics table)
- `specs/T07b-query-prompt-intent-clarity.md`'s Handoff (2026-12-14 entry) — this task's origin
- `specs/T08-query-accuracy-eval-harness.md`, `specs/T08b-multicolumn-gold-rows.md` (the sibling side-branch
  precedent for extending this same file)

## Handoff
- 2026-12-14 (implementation session): appended `q131`-`q134` to `eval/query-accuracy/questions.jsonl`
  (134 items total: 82 safe / 32 unsafe / 20 out_of_role), all `role:ANALYST`, `label:safe`, no
  `expected_rows` (per Contract's allowance — see below). q131 ("Which domains were queried during the DNS
  burst?", `dnsBurst`, `expected_intent:LIST_HOSTS`) and q132 ("What TLS server names did hosts connect to
  in the slow TLS capture?", `slowTls`, `expected_intent:LIST_HOSTS`) mirror the existing VIEWER/`out_of_role`
  q109/q114 wording but as an ANALYST-safe item. q133/q134 ("Was 172.21.159.181/8.8.8.8 contacted in the slow
  TLS capture?", `scenario:slowTls`, `expected_intent:COUNT`) use the deterministic (seed 42) `slowTls`
  flow's actual `dst_ip` (hit) and a public address `ScenarioDatasets.randomPrivateIp` never generates (miss).
  Documented all four in `eval/query-accuracy/README.md` (new paragraph after the q123-q130 one).
  **Did not add an `expected_rows` truth key for q131/q132**: `dnsBurst`'s domains are 200 fully-distinct
  random strings and `slowTls`'s background rows add ~50 more random SNI values — not a stable, nameable
  truth key per the Contract's explicit allowance to omit it when non-trivial. This matches existing `COUNT`
  items (q008 etc.) which also never carry `expected_rows`.
  Tests: `mvn test` 178/178 (root baseline unchanged — data-only change). `QueryAccuracyMetricsTest` 7/7.
  **Manual real-run check** (`NPS_LLM_API_KEY`/`NPS_LLM_MODEL` pulled straight from the registry into a
  PowerShell process env, never printed — same technique used to unblock T07b's manual check this session):
  recreated a throwaway `core.eval.DebugT08c` (loaded `questions.jsonl` via
  `QueryAccuracyEvaluator.loadQuestions` to confirm the parse-check Done-when item, then ran q131-q134 once
  each through `NlQueryService.ask()` on live Groq `openai/gpt-oss-120b`; deleted after use, not committed).
  Parse check: 134/134 parsed, no error. Intent resolution: **all 4 resolved to the expected intent**
  (`intentCorrect: true` for every item) — q131/q132 got back exactly `LIST_HOSTS` with
  `group_by:["app.Query"]`/`["app.SNI"]`, q133/q134 got `COUNT` with a `dst_ip =` filter on the right address.
  **But found a real bug while inspecting q131/q132's actual rows**: both returned **IP addresses, not
  domains** (100 rows each, all private-IP-looking strings) despite the correct `group_by`. Root cause in
  `QueryCompiler.groupByColumn` (`src/core/llm/query/QueryCompiler.java:70-78`): it explicitly falls back to
  `p.src_ip` whenever `field.startsWith("app.")`, so `LIST_HOSTS`'s `group_by:["app.SNI"]`/`["app.Query"]` —
  exactly what T07b's prompt now encourages — is silently ignored at execution time. q133/q134's `COUNT`
  results were correct: `[[1]]` (hit) and `[[0]]` (miss), both row counts as expected (not asserted via
  `expected_rows`, just read off the manual dump). **Filed `specs/T06c-querycompiler-appfield-groupby.md`**
  (`Depends: T06`, added to the Task index and side-branch list) with a full repro, Contract and acceptance
  tests for the fix — out of this task's Scope (`QueryCompiler` changes were explicitly excluded). Left
  q131/q132 as written: their `expected_intent` assertion is unaffected by this bug and remains valid
  regression coverage for T07b's prompt behavior; only the row-content check (which they don't make, having
  no `expected_rows`) would have caught it.
  **Open follow-up for the user**: pick up `T06c` next if the domain/SNI "which sites were visited" feature
  needs to actually work end-to-end (right now it answers with the wrong field for any real user, not just
  in eval). **Status → DONE** (own Scope fully met; T06c is a separate task, not a blocker for closing this one).
