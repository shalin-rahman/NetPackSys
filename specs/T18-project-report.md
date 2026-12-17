# T18 — Project report (Word, from the supplied template)
Status: TODO | Depends: T12, T22 | RQ: 1–5 (reports all five) | Size: M

## Goal
Write the NetPackSys project report as a **new** `.docx` that follows the structure and styling of the
supplied template `docs/Project_Report.docx`, filled with this project's real design, implementation and
evaluation results.

## Motivation
Raised 2026-12-15 by a direct user request: "add a task for create a project report, template doc —
`docs/Project_Report.docx`; don't update the doc now; create a separate doc for this now; later create a
new docx". So this session only recorded the task; the report itself is written when this task is picked up.

## Scope
- Create: `docs/NetPackSys_Project_Report.docx` (the report). Confirm the file name with the user at
  session start; this one is the default.
- Read only: `docs/Project_Report.docx` (template). **Never modify, overwrite or re-save the template**;
  build the new file from a copy of it so headings, styles, cover page, numbering and page setup carry over.
- Out of scope: any code, test or `pom.xml` change; new evaluation runs (use the results already in
  `eval/*/results/`; if a number is missing, leave a marked placeholder and list it in Handoff); editing the
  other `docs/` files (runbook, user manual, toolchain reference).

## Contract
- Section structure = the template's, in its order. Fill every section the template defines; do not drop
  any. If a template section does not apply, keep its heading and write one line explaining why.
- Placeholder/instruction text from the template (e.g. "[Insert …]", guidance paragraphs) is replaced,
  not left in. Template styles are reused (Heading 1/2/3, Normal, Caption, table style); no ad-hoc fonts.
- Content must be factual and traceable to the repo:
  - Overview/architecture: `docs/ARCHITECTURE.md` (was `README.md` before the landing-page rewrite), `CLAUDE.md`, `specs/README.md` (package layout, critical path).
  - Design/implementation per feature: each relevant spec's Goal, Contract and Handoff (T01–T17).
  - Research questions: all five from the proposal, see "Proposal sync" below. Methods from the T08/T12 specs,
    numbers from `eval/query-accuracy/results/*.csv` and `eval/grounded-answer/results/*.csv`, quoting the
    metric formulas from those CSV headers / `summary.csv`.
  - UI: T13b–T13i specs; screenshots only if the user supplies them or approves taking them (see
    `ui-automation-screen-testing-technique` memory for the screen-capture recipe).
  - Limitations/future work: open `TODO`/`IN_PROGRESS` tasks in the Task index and their Handoffs, plus the
    automatic claim-check limits in `eval/grounded-answer/README.md` → *Current scope and limitations* (T23).
- **Sync with the project proposal** (`docs/proposal_doc_LLM.txt`, the text version of
  `docs/Concurrent_Network_Packet_Analyzer_LLM_proposal.docx` / `docs/Netpacksys_llm_proposal_12-05-2026_19.50.pdf`).
  The report uses the proposal's wording and numbering for everything below. If the proposal and the repo
  disagree, the repo is the fact and the gap is reported, not hidden.

### Proposal sync (checked against the proposal text 2026-12-15)
- **Title:** "NetPackSys: An Evidence-Grounded LLM-Assisted Platform for Network Monitoring and Security
  Investigation" (unless the template or the user fixes another).
- **Motivation / description:** from the proposal: the LLM explains, assists, answers NL questions and drafts reports
  from verified evidence. It never confirms attacks on its own, changes network settings or makes the security
  decision. Monitoring keeps working when the LLM is down.
- **Design principles to show with evidence:** modular design, separation of responsibilities, SOLID, reusable
  components, security, traceability, testability (e.g. package layout, `LlmClient` abstraction, presenter/view split,
  test counts and the 90% ui-fx JaCoCo gate).
- **Out of scope (proposal's own list):** autonomous firewall changes, fully automated incident response,
  enterprise-scale deployment, every network protocol, a new foundation model.
- **Research questions:** all five, numbered as in the proposal. Evidence known to exist on 2026-12-15:

  | RQ | Proposal question (short) | Evidence in repo | Expected status |
  |----|---------------------------|------------------|-----------------|
  | 1 | NL → safe read-only query accuracy | T05–T08c, T22; `eval/query-accuracy/results/` (per mode: `baseline` / `json` / `json_repair`, `summary-<mode>.csv`) | answered (report the T22 ablation) |
  | 2 | Effect of verified evidence on accuracy + traceability | T09–T12, T23–T25; grounded-answer conditions A_UNGROUNDED / B_RAW_CONTEXT / C_GROUNDED / D_REVISED, content-based metrics for every condition (T23), `end_to_end` vs. `oracle` evidence (T24), C→D deltas (T25), `traceable` column | answered (final once T12 is DONE, which now waits on T25) |
  | 3 | Investigation time + accuracy with vs. without LLM | **No study in the repo.** T13/T13b–T13d only *enable* it (UI, demo scenarios) | not measured, unless the user supplies study data; say so in limitations |
  | 4 | Rate of unsupported / incorrect / contradictory output | `ClaimVerifier` (T10, T23); compare conditions on `content_supported`/`content_unsupported`/`content_contradicted` (citation-free, T23). The citation columns `supported`…`uncheckable` mark every A/B FACT unsupported by construction (MISSING_CITATION), so they are only meaningful for C and D; D's `initial_*` columns and `DELTA_C_TO_D` show what revision fixes (T25) | answered (automatic check; its limits per `eval/grounded-answer/README.md`) |
  | 5 | Extra processing time + resources of the LLM layer | `query_ms`, `bundle_ms`, `llm_explain_ms`, `llm_revise_ms` (D's revision call, T25; 0 when none), `verify_ms`, `total_ms`, `input_tokens`, `output_tokens` (D's revision call, T25; 0 when none) | partly: time and tokens yes; CPU/memory not measured |

- **Functional requirements:** one row per bullet of the proposal's four groups (Monitoring, Security Analysis,
  Evidence Management, LLM Assistance), with status and evidence. Items to check carefully, as the repo may only
  partly cover them: "flow analysis", "event correlation / connect related events", "separate observed facts from
  possible explanations" (T14), "record evidence sources and processing details", "connect alerts with their
  supporting evidence", "support reports and network concept explanations", "record relevant queries and responses"
  (look for a query/answer log).
- **Non-functional requirements:** one row each for Performance, Reliability, Security, Maintainability,
  Extensibility, Usability, Traceability, Testability, Privacy, Availability. Known points: Security = roles via
  `AccessPolicy`/`Role` plus input validation, but **no authentication found** in `src/core` or `ui-fx` (report as
  a gap); Reliability = T04d/T04g retries, T16 capture-failure handling; Extensibility = T04e providers, `SecurityDetector`
  interface; Privacy = the Ask panel's privacy prompt (T13); Availability = monitoring runs without an LLM.
- **Evaluation areas (proposal strategy step 8):** detection accuracy, query correctness, LLM factuality,
  traceability, investigation efficiency, system performance. Detection accuracy has **unit tests only**
  (`PortScanDetectorTest` etc.) and no precision/recall run; investigation efficiency = RQ3 (not measured). State both.
- **Method / timeline:** describe the work against the proposal's 9 strategy steps and the 25-week Gantt (9 modules:
  Planning & Research, Existing System Review, Monitoring, Security Analysis, Evidence Store, LLM Assistance, System
  Integration, Testing & Evaluation, Analysis & Documentation). Map the T-tasks to these modules. Actual dates are
  `[TBD]` unless the user gives them; never invent a schedule.
- **Deviations from the proposal:** an explicit section, e.g. Groq/gpt-oss-120b (and qwen) as the LLM provider with a
  configurable multi-provider layer (T04b–T04g), additions beyond the proposal (UI animations T13f/T13g, branding T13h),
  and every row above marked "not measured" / "gap". Reasons come from the spec Handoffs.
- No invented numbers, citations or results. Anything not in the repo is a placeholder `[TBD: …]`, listed in
  Handoff for the user to supply (e.g. student/author names, supervisor, institution, dates, references).
- No API keys, personal emails or `llm.properties` contents in the report.

## Report plan (agreed 2026-12-17; target about 50 pages)
Chapter names and order below are the proposal-based default; the template's headings win where they differ
(map each chapter to a template heading at session start).

| # | Chapter | Pages | Content |
|---|---------|-------|---------|
| – | Cover, abstract, acknowledgements, TOC, lists of figures/tables | 5 | Proposal title; 250-word abstract with RQ1/RQ2 headline numbers |
| 1 | Introduction | 3 | Problem, motivation, LLM's limited role, aims, 5 RQs, scope/out of scope, report structure |
| 2 | Background & related work | 4 | Packet analysis, IDS detection, LLMs in security, grounding/hallucination, NL→query (`[TBD: references]`) |
| 3 | Requirements | 4 | FR table (4 groups) + NFR table (10) with status/evidence |
| 4 | System design | 7 | Architecture, package layout, design principles with evidence, evidence-store model, log contract, roles |
| 5 | Implementation | 8 | Capture/parsing, evidence store, detection, NL query (T22), grounded answer, LLM provider layer, UI |
| 6 | Evaluation | 9 | Method; RQ1 ablation; RQ2 A–D; RQ4; RQ5 latency/tokens; detection (unit tests only); test suite + JaCoCo |
| 7 | Discussion | 3 | RQ answers, threats to validity, deviations from proposal, RQ3 not measured |
| 8 | Conclusion & future work | 2 | Summary; future work from open tasks/gaps |
| – | References | 2 | `[TBD]` from the user |
| A–D | Appendices | 5 | A traceability matrix; B T-tasks → 9 Gantt modules; C sample questions/answers; D configuration |

Planned visuals (about 12 figures and 10 tables): architecture; NL→query pipeline; grounded-answer pipeline; capture-failure
flow; RQ1 accuracy per mode; RQ2 content supported/unsupported/contradicted per condition; RQ5 latency breakdown
and tokens; 4–5 UI screenshots (with user approval).

Writing order: T24 → T25 → T12 → fresh T22 ablation run (`summary-<mode>.csv` does not exist yet) → template-copy
skeleton → ch. 3–5 → ch. 6 + charts → ch. 1, 2, 7, 8 → abstract → Appendix A → checks → user review.

## Figures, diagrams and tables standard
Follow the template first; where it is silent, follow these rules (IEEE/APA-style technical-report conventions).
- **Fit:** every figure and table fits inside the page's text width and margins (no overflow into margins, no
  clipping); insert images at text width or less with the aspect ratio locked. Landscape pages only for the
  traceability matrix if it cannot fit portrait.
- **No overlaps:** no overlapping labels, legend over data, crossing connector lines, text running outside a
  box, or figure overlapping text/caption. Use in-line (wrap "In line with text") placement only, never floating.
- **Captions:** template Caption style; figures captioned *below* ("Figure 6.2: …"), tables *above*
  ("Table 3.1: …"), numbered per chapter with Word caption fields so the lists of figures/tables build automatically.
  Every figure/table is cited in the text before it appears. Data charts add a source line naming the CSV file.
- **Legibility:** smallest text in a figure ≥ 8 pt at printed size; the same font family as the body; consistent
  shapes, arrows and colours across all diagrams; colour-blind-safe palette that still reads in greyscale print.
- **Charts:** follow the `dataviz` skill; axis titles with units (ms, tokens, %), zero-based bars, no 3-D, no chart
  title duplicating the caption, values traceable to `eval/*/results/*.csv`.
- **Format:** diagrams and charts rendered as PNG at ≥ 300 dpi (or EMF/SVG if the docx tooling keeps it);
  screenshots cropped to the relevant panel, no personal data, keys or file paths of the user.
- **Tables:** template table style; header row repeats across pages; rows do not break across pages; numbers
  right-aligned with consistent decimals; no table wider than the text width.

## Acceptance checks (no JUnit; document task)
1. The template's SHA-256 is unchanged before vs. after the session.
2. The new file opens (re-read it with the `docx` skill's reader) and its heading list matches the template's
   heading list, in order.
3. No template instruction/placeholder text remains (grep the extracted text); every `[TBD: …]` is listed in Handoff.
4. Every figure quoted in the evaluation chapter matches a value in an `eval/*/results/*.csv` file.
5. Proposal traceability: a table in Handoff (also kept in the report as an appendix, if the template allows) maps
   each proposal item (5 RQs, every functional-requirement bullet, 10 NFRs, 6 evaluation areas, 9 modules) →
   report section → status (met / partly / not met / not measured) → evidence (task ID, CSV, class). No item is
   left unmapped, and no item is marked "met" without evidence.
6. Layout: convert the report to PDF (LibreOffice is not installed; use Word through PowerShell COM,
   `Documents.Open` then `SaveAs2(path, 17)`, which also updates the fields), render every page to an image and inspect each one. No figure or
   table overflows the margins, no overlaps (see "Figures, diagrams and tables standard"), and every
   caption is present and numbered. The TOC and the lists of figures and tables are updated. The page count is
   45–55.

## Done when
- [ ] `docs/NetPackSys_Project_Report.docx` exists and passes checks 1–6.
- [ ] The user has reviewed it and confirmed (or listed changes, applied in the same session).
- [ ] Status + Handoff updated here and in the `specs/README.md` Task index.

## Context
- `docs/Project_Report.docx` (template — needs the user's permission: `docs/**` is denied to agent reads by
  default, and `specs/README.md` step 2 says not to open `docs/`. This task is the stated exception, for this
  file only. If the read is blocked, ask the user to allow it or to place a copy outside `docs/`.)
- `docs/proposal_doc_LLM.txt` (the proposal, plain text; this is the second `docs/` file this task may read, under the
  same permission rule as the template. Use the `.docx`/`.pdf` versions only if the `.txt` is missing a section.)
- `docs/ARCHITECTURE.md`, `specs/README.md`, the Goal/Contract/Handoff sections of the specs named above.
- `eval/query-accuracy/results/`, `eval/grounded-answer/results/` (CSV headers + summary rows; use `head`/`grep`).
- Use the `anthropic-skills:docx` skill to read the template and produce the new file.

## Handoff
(filled at close)
