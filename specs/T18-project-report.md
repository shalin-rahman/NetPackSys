# T18 — Project report (Word, from the supplied template)
Status: IN_PROGRESS | Depends: T12, T22 | RQ: 1–5 (reports all five) | Size: M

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
**2026-12-21 — report written; awaiting the user's review and the placeholder values.** Done at a direct user request
("review whole implementation, write book as per shared template … not more than 50 pages"), so before T12 was DONE (an
exception to the Depends rule). The user pointed at `docs/Project_Report.docx` as the template. Its SHA-256 is unchanged
(`22d9af5f…`).
- **Files (new, in `docs/`):** `NetPackSys_Project_Report.docx` (master, keeps the `[TBD: …]` markers) and, built from it by the
  tool below, `NetPackSys_Project_Report_final.docx` + `.pdf`. **48 pages** (Word layout, fields updated), 22 tables, 17 figures.
  Chapter names follow the template: Introduction, Methodology, Implementation, Results, Conclusion, References, Appendix A
  (the template has no separate chapters for design or literature, so those are sections of Introduction and Methodology).
- **Placeholder tool:** `docs/report_info.txt` (name, roll, year, date, supervisor, designation, institution, extra thanks,
  `REF1…` references) + `docs/make_report_pdf.bat` → `make_report_pdf.ps1`. It opens the master in Word (COM), replaces the
  markers with the values given, updates the contents and lists, and writes the `_final` docx and pdf. Empty values keep their
  marker. Needs Microsoft Word. The master is never changed by it.
- **Diagrams (drawn with System.Drawing, 300 dpi PNG, inline, within the text width, each on the same page as its caption):**
  main parts, five layers, deployment, use cases, capture workflow, Ask-question sequence, evaluation workflow, development
  workflow, parser chain, ERD (evidence + alerts), ERD (network monitor), query pipeline, grounded-answer pipeline, class
  diagrams (capture/parse/output, detection/storage, LLM layer, viewer MVP). Tables for SOLID (with weak points), OOP
  practices, design patterns, FR/NFR, use cases, project plan, traceability and abbreviations.
- **Reviewed against a University of Dhaka master's report:** added related work, ethics and safe use, project plan (the
  proposal's 9 modules; real dates left as `[TBD]`) and abbreviations. The template's cover, signature page, acknowledgements,
  abstract, contents and the two lists are kept. Not added (not in the template; ask the department): a declaration-of-originality
  page, a certificate page, and any department-specific format (margins, spacing, font) beyond the template's.
- **Honest results chapter:** no accuracy percentage is claimed. The saved query-accuracy run (2026-12-13, 366 rows) had 204 of
  210 safe rows rejected at ~99 ms, the signature of provider failures (pre-T04d), so it is reported as unusable. The one
  grounded-answer run quoted (gpt-oss-120b, 52 cases, 1 repeat, A/B/C) had 40/42/42 rejected rows and only 4 FACT claims under C.
  Open: the three T22 mode runs, a full A–D run with oracle and end-to-end evidence (T12), the RQ3 study, RQ5 CPU/memory,
  detector precision/recall, authentication. All are listed in the report as gaps.
- **Placeholders left for the user:** author name, roll, supervisor name/designation, institution, date/year, any extra thanks,
  the **References** (no citations were invented) and the actual dates in the project-plan table.
- **Not done / to check:** page layout was checked through Word's own layout data (figure width and position), not by eye;
  flip through the PDF once. Test counts (452 core, 217 viewer) are quoted from T26's Handoff, not re-run.
- **Generator:** the docx was produced by throwaway Node/PowerShell scripts kept outside the repo. Make later edits in Word on
  the master, then rebuild the pdf with the batch.
- **2026-12-21 (later, same session) — documents update at the user's request ("documents preparation guide doc, update all docs"):**
  new `docs/DOCUMENT_PREPARATION_GUIDE.md` (inventory of `docs/`, the batch workflow, `report_info.txt` keys, editing rules, diagram
  redraw, submission checklist, doc-to-code update table, facts to re-check). New `docs/figures/` (17 PNGs + their JSON specs +
  `draw_figure.ps1` + README). `docs/USER_MANUAL.md` rewritten to the current build (Ask, Statistics, demo scenarios, replay, Network
  Monitor, LLM settings applied without restart; stale "Planned"/T13 items removed; delay-model constants now per layer).
  `docs/ARCHITECTURE.md` (test counts, monitor and generator, T22–T25 status, link to the guide), `docs/index.html` (monitor row, guide
  link). Report fix: the delay model was described with the network layer's constants only; it now lists the link layer (1 Gbit/s, 100 m,
  0.001 ms) and the network layer (100 Mbit/s, 500 km, random 0.1–2.1 ms queuing) separately. Unchanged on purpose: the proposal files,
  the old report/diagram files and the template (binary or supplied). `RUNBOOK.md` already covers the monitor (§10) and was not touched.
- **Remaining for DONE:** user review of the report, fill the placeholders (run the batch), and re-check the results chapter
  once the T12 final run exists.
- **2026-12-23 — report corrected and PDF rebuilt (user request).** Fixed in the master: question counts (82 safe, not 70),
  one repair call (not two), the size of the spec set, "every answer claim is checked" (FACT claims only), Table 6 roles for the
  monitor and LLM settings, viewer source files added to Table 14 and the abstract, and a repeated paragraph removed.
  Sections 2.11, 4.2, 4.6 and 5.3 now say that execution correctness and row F1 are not measurable yet: only 15 of the 82 safe
  questions have `expected_rows`, and the others are compared with an empty list. Add them before the real T22/T12 runs (the run
  CSV does not keep returned rows, so old runs cannot be re-scored). 48 pages, 8 `[TBD` markers open. `INSTITUTION` in
  `report_info.txt` still reads "Department of ..., University of Dhaka", and the report prints it that way.
- **2026-12-23 — query results added (user request).** Three modes, `gemini-3.5-flash-lite`, 1 repeat, 134/134 each:
  execution correctness 46/82 in all three; intent 75/74/73; unsafe 32/32; out-of-role 20/19/20. New Table 15 (the
  grounded-answer table is now 16); abstract, 4.2, both RQ tables, 5.2, 5.3 and Appendix A updated. 49 pages.
  Latency columns of these runs include the 7 s pacing wait, so they are not usable for RQ5.
- **2026-12-23 — RQ2 results added (user request).** Section 4.3 and Table 16 now hold the full `gemini-3.5-flash-lite` run
  (both modes) with its caveats; abstract, RQ tables, 3.9, 4.1, Table 14, 5.2, 5.3 and the traceability table updated; Ask
  panel revision (T13k) noted; test counts 465/220. 49 pages, final PDF rebuilt, 8 `[TBD` markers open. Layout not checked by eye.
- **2026-12-23 — layout and counts.** Table 15 caption now stays with its table and Table 16's "Supported" header no longer
  wraps; test counts 466/220. Correction to the pacing note above: the grounded runs' totals average 1.4-2.9 s, so their
  latency columns do not include the 7 s wait (`ReplayingLlmClient` corrects it). Only the query-accuracy runs' do.
- **2026-12-23 — stale text cleared** (traceability row, closing remark, demo slides, README, document guide). The user deferred the 8 placeholders.
- **2026-12-28 — Java 25.** The master now says Java 25 (built with JDK 25) and JavaFX 25, and Figure 3 was replaced from the
  updated `docs/figures/figD.png`. `_final` docx/pdf rebuilt: 49 pages, 8 `[TBD` markers open. Layout not checked by eye.
