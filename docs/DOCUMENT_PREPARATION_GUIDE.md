# NetPackSys Document Preparation Guide

This guide explains how the project documents are prepared, filled in, rebuilt and kept up to date. It is written for the
author of the project (for the University of Dhaka MIT/PGDIT project report) and for anyone who later changes the code.

Last updated: 2026-12-21.

---

## 1. What is in the docs folder

| File or folder | What it is | How it is made | How to update it |
|---|---|---|---|
| `NetPackSys_Project_Report.docx` | The **master** project report (49 pages, limit 50), built on the University template. Still holds the `[TBD: ...]` markers. | Generated once, then edited in Word | Edit in Word, then rebuild the final PDF (section 3) |
| `NetPackSys_Project_Report_final.docx` / `.pdf` | The report with your details filled in | Made by `make_report_pdf.bat` | Never edit by hand. Rebuild it |
| `report_info.txt` | Your details: name, roll, supervisor, date, references | Typed by you | Edit in any text editor |
| `make_report_pdf.bat`, `make_report_pdf.ps1` | The tool that fills the markers and builds the PDF | Part of the repo | Change only if the markers change |
| `Project_Report.docx` | The University **template**. Never edit, overwrite or re-save it | Supplied | Do not touch |
| `figures/` | The 17 report diagrams as images, with the small files that draw them | `draw_figure.ps1` | Edit the `.json`, redraw (section 5) |
| `ARCHITECTURE.md` | Design overview: parts, patterns, SOLID, concurrency, tools | Written by hand | Update when design or packages change (section 7) |
| `USER_MANUAL.md` | The user manual. The viewer shows it under Help or F1 | Written by hand | Update when a feature or screen changes |
| `DEFENCE_PRESENTATION.md` | Five-minute demo script, slide contents and likely questions | Written by hand | Update when a screen, a test count or an evaluation result changes |
| `proposal_doc_LLM.txt`, `*proposal*.docx`, `*.pdf` | The approved proposal (the report is checked against it) | Supplied | Do not change |
| `report_document.doc`, `Concurrent_Network_Packet_Analyzer_FULL_Final.docx` | Older report and earlier project document | Supplied | Keep for history |
| `NetPackSys.drawio`, `NetPackSys.png`, `uml_cd.png`, `mermaid_cd.png`, `docs.png`, `proposal.jpg` | Older diagrams and pictures | Supplied | Keep. The new diagrams are in `figures/` |
| `index.html`, `robots.txt`, `sitemap.xml` | The public landing page | Written by hand | Update the status table when features change |

Other documents outside this folder: `README.md`, `RUNBOOK.md` (build, run, LLM set-up, network monitor), `CONTRIBUTING.md`,
`specs/` (one spec per task, with a Status and Handoff), `eval/*/README.md` (how each evaluation works).

---

## 2. What you need

- Microsoft Word (the tool drives it in the background). Windows PowerShell 5.1 is enough. No other software is needed.
- The files in this folder. The tool writes new files next to the master and never changes the master.

---

## 3. Quick path: fill in the report and get the PDF

1. Open `docs/report_info.txt` in a text editor and fill in the values after each `=`.
2. Save the file.
3. Double-click `docs/make_report_pdf.bat`. Wait about a minute. Word runs in the background.
4. Open `docs/NetPackSys_Project_Report_final.pdf` and read it from the cover to the last page.

The screen shows what was filled, what was skipped, the page count, and how many `[TBD]` markers are still open.

### The values you can set

| Key in `report_info.txt` | Where it appears |
|---|---|
| `AUTHOR_NAME` | Cover page and signature page |
| `ROLL` | Cover page |
| `YEAR` | Cover page (default 2026) |
| `DATE` | Signature page, "Date submitted" (default December 2026) |
| `SUPERVISOR_NAME` | Signature page |
| `SUPERVISOR_DESIGNATION` | Signature page |
| `INSTITUTION` | Signature page (department and university) |
| `EXTRA_ACK` | One extra paragraph on the Acknowledgements page |
| `REF1`, `REF2`, ... | The References page, one line each, in order |

Rules: a line that starts with `#` is a note. An empty value keeps its `[TBD: ...]` marker. Values longer than 250
characters are cut for the single-line markers. The references can be long. Use one `REFn=` line for each.

Two markers have no key because they need your own judgement: the actual dates in the **Project plan** table
(Introduction) and the **Signature** lines. Fix them in Word on the master (section 4), then rebuild.

### If the tool does not work

| Message or problem | What to do |
|---|---|
| "Cannot find the master report" | Run the file from inside the docs folder, with `NetPackSys_Project_Report.docx` next to it |
| "Could not build the report" | Close the report in Word, make sure Word is installed, run again |
| Nothing is filled | The master was changed and the marker text no longer matches. Put the marker back, for example `[TBD: Author name]` |
| Script blocked | The `.bat` already starts PowerShell with a bypass for this one script. Do not change system settings |
| A leftover Word process | Close it from Task Manager yourself, then run again |

---

## 4. Editing the report by hand

Always edit the **master** and rebuild. Follow these rules so the contents and the lists stay correct.

- Keep the University template's styles: Heading 1 for chapters, bold left headings for sections, Normal for text. Do not add
  other fonts. The template body font is Times New Roman 12.
- Captions: use Insert Caption in Word. Tables are numbered "Table" and captioned **above**. Figures are numbered "Figure"
  and captioned **below**. Cite every table and figure in the text before it appears.
- Figures: insert as "In line with text" only. Width at most 6 inches (the text width). Keep the picture and its caption together.
- Tables: use the grid style, repeat the header row, do not let a row split across pages, align numbers to the right.
- After editing, press Ctrl+A then F9 to update the contents and both lists, then run the batch to rebuild.
- Do not leave notes in red text. The template's red guidance text has already been removed.
- Never write API keys, personal e-mail addresses or the contents of `llm.properties` in the report.

### What each chapter must contain

| Chapter (template name) | Must contain | Where in this report |
|---|---|---|
| Introduction | Background, problem, motivation, objectives, research questions, scope, related work, ethics, plan | Chapter 1 |
| Methodology | Requirements, architecture, diagrams, workflows, data model, design, technology, method | Chapter 2 |
| Implementation | How each part was built, settings, a worked session, error handling | Chapter 3 |
| Results | Tests, evaluation, answers to the research questions, limits. Honest about what is missing | Chapter 4 |
| Conclusion | Summary, what was not proved, future work | Chapter 5 |
| References | One uniform style. No invented sources | References |
| Appendix A | Traceability to the proposal, task list, configuration, how to run, abbreviations | Appendix A |

---

## 5. Diagrams

The 17 diagrams are in `docs/figures/` as images, with a small `.json` file that describes each one. `figures/README.md` lists
them and explains the file format.

To change a diagram:

1. Edit its `.json` (move a box, change the text).
2. Redraw it: `powershell -NoProfile -ExecutionPolicy Bypass -File draw_figure.ps1 -spec fig9.json -out fig9.png`
3. In Word, right-click the old picture, choose Change Picture, pick the new file. Keep it inline and at most 6 inches wide.
4. Rebuild the PDF.

Diagram conventions used across the report:

- One shape language: rectangles for parts, a bold first line for the name, a divider before details.
- Colours: blue = building blocks, yellow = coordinators, green = data, red = outside or LLM, grey = files or context. The
  figures still read in grey-scale print.
- Dashed arrow with an open head means "implements". A solid arrow means "uses" or "next step".
- Text at least 8 pt when printed. Nothing overlaps. Every arrow starts and ends on a box.

---

## 6. Checklist before you hand in the report

Tick each line. Ask the department for the rules marked with *.

- [ ] Every `[TBD]` is filled or removed. The tool prints how many are open.
- [ ] Cover, signature page (signed), acknowledgements and abstract are correct.
- [ ] Page count is within the limit (this report: 48 pages, the requested maximum was 50). *
- [ ] Margins, spacing and font follow the department's format. The template uses a 1.5 inch left margin. *
- [ ] Declaration or certificate page, if the department asks for one (the template has none). *
- [ ] The contents, list of tables and list of figures are up to date (Ctrl+A, F9) and the page numbers are right.
- [ ] Every figure and table is cited in the text and has a caption.
- [ ] References use one style and every one is real. Every citation in the text has an entry.
- [ ] The numbers in Chapter 4 match the files in `eval/*/results/` and the last test run (section 8).
- [ ] Spelling checked. Names of classes and files are written the same way everywhere.
- [ ] The PDF has been read page by page: no figure cut off, no table running over the margin, no empty page.
- [ ] Number of copies, binding and the electronic format asked for by the department. *

---

## 7. Keeping the documents in step with the code

When you change the code, update the matching document in the same change.

| If you change... | Update |
|---|---|
| The log format (`TabRowPacketFormatter`, `TableLogProcessor`) | `USER_MANUAL.md` section 11, `ARCHITECTURE.md`, report section "Logging and the log contract" |
| A protocol parser or the delay model | `USER_MANUAL.md` section 7, report "Packet processing design" |
| The database tables | `figures/fig5.json` (or `fig6`), report "Data model", `ARCHITECTURE.md` |
| A detector or its defaults | `USER_MANUAL.md` section 8, report "Evidence store and detection design" |
| LLM settings or providers | `RUNBOOK.md` section 5, `USER_MANUAL.md` section 9, report "LLM settings" |
| A viewer tab, menu or dialog | `USER_MANUAL.md` sections 2 and 4, `ui-fx/README.md`, report "The JavaFX viewer" |
| The network monitor | `RUNBOOK.md` section 10, `USER_MANUAL.md` section 12, `ARCHITECTURE.md` |
| A class or interface in a diagram | The matching `figures/*.json` and the report's class diagram |
| An evaluation run | `eval/*/README.md`, report Chapter 4 and the RQ table, the T12 and T18 specs |
| The number of tests | Report "Software tests", `ARCHITECTURE.md`, `README.md`, `RUNBOOK.md` section 2 |
| A dependency, plugin or tool version | `RUNBOOK.md` sections 1 and 11 |
| Demo scenarios, detectors or menu names | `RUNBOOK.md` section 9 (it quotes scenario counts and alerts) |
| Any task status | `specs/<task>.md` (Status and Handoff) and the Task index in `specs/README.md` |

Status words used in the manual: **[Available]** works now, **[In progress]** usable but unfinished, **[Planned]** not built.

---

## 8. Facts to check again before submission

These parts of the report come from earlier records. Check them against the repository on the day you submit.

| Fact in the report | How to check |
|---|---|
| 466 core tests and 220 viewer tests | Run `mvn -q test` in the root and `mvn verify` in `ui-fx`. Update Table "Size of the project" |
| 64 core and 21 viewer test classes, 183 core and 57 viewer source files | `find src ui-fx -name "*Test.java"` and the file count |
| Results in Chapter 4 (one model, one repeat) | `eval/*/results/`. A new run changes Tables 15 and 16, the RQ table, the Abstract and the Conclusion |
| The five open gaps (RQ3 study, RQ5 CPU and memory, detector precision and recall, authentication, repeats and human annotation) | Remove a gap only when it is really closed |
| Network monitor manual checks still open | See the T26 Handoff |

---

## 9. Writing style for all project documents

- Plain words and short sentences. Say what the system does, not what it might do.
- Say what is missing. Do not hide a gap or write a number that was not measured. Use `[TBD: ...]` for facts you must supply.
- Use the same names as the code: `NlQueryService`, `ClaimVerifier`, `AccessPolicy`.
- No secrets: no API keys, no personal addresses, no private paths.
- Keep the proposal's wording for the research questions and requirements, and report any difference.

---

## 10. Where the report comes from

The report was written from these sources: the source code, `docs/ARCHITECTURE.md`, `specs/README.md` and the Goal,
Contract and Handoff of each spec, the evaluation folders under `eval/`, and the proposal text. It was produced from the
template by scripts that are not kept in the repository. The report is now a normal Word file: edit it in Word, and use the
batch to fill in your details and produce the PDF. Task `specs/T18-project-report.md` records the decisions and what is still open.
