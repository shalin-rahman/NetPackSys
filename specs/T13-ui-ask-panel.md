# T13 — UI "Ask" panel with citations (ui-fx)
Status: DONE | Depends: T07, T11, T13b | RQ: 1,2 (enables RQ3) | Size: M

## Goal
Let a user ask a question in the viewer, see the result or rejection, and click `[E#]` citations to jump to table rows.

## Scope
- Create: `src/ui-fx/presenter/AskPresenter.java` (all logic, no JavaFX types), `src/ui-fx/view/AskPane.java` (thin view),
  `src/ui-fx/presenter/EvidenceSession.java` (the temporary evidence store for the loaded log; T13c/T13d reuse it),
  `src/ui-fx/presenter/RecordingLlmClient.java` (records the LLM error that core swallows; see "Honest LLM failures")
- Modify: `src/ui-fx/PacketLogViewer.java` (add the Ask tab; reuse T13b's `selectFrame(long)`, don't write a second one),
  `src/ui-fx/resources/app.css` (Ask-specific classes only)
- Create tests: `src/ui-fx/tests/presenter/AskPresenterTest.java` (Mockito for services), `src/ui-fx/tests/presenter/EvidenceSessionTest.java`
- Out of scope: new core logic, restyling anything outside the Ask tab (that was T13b), pom changes (T13b already
  excludes `view/**` from the JaCoCo gate). Run `mvn -q install -DskipTests` at root first.

## Contract
```java
final class AskPresenter {
  AskPresenter(GroundedAnswerService svc, RecordingLlmClient llm, Role role, String captureId); // svc is built on that same llm
  AskViewModel ask(String question);   // the view calls this off the FX thread
  Optional<Long> frameForCitation(String evidenceId);
}
record AskViewModel(String status /* OK|REJECTED|ERROR */, String rejectionText,
                    List<ClaimLine> facts, List<ClaimLine> interpretations, List<String> insufficient, String timingText,
                    // transparency (added 2026-12-13):
                    String queryJson,            // NlQueryOutcome.rawLlmOutput (the generated query), "" if none
                    List<String> validationIssues, // plain-language text per ValidationResult.reasons(); empty when ok
                    List<String> resultColumns, List<List<String>> resultRows, // QueryResult, values toString'd; empty if no result
                    String tokensText,           // "in 812 · out 164 tokens" = query + answer tokens summed
                    boolean evidenceTruncated) {} // EvidenceBundle.truncated()
record ClaimLine(String text, String label, List<String> evidenceIds) {}

final class EvidenceSession implements AutoCloseable {
  static EvidenceSession open(String captureId, List<PacketEvidence> rows) throws SQLException; // temp .db file, insertAll
  String captureId();
  SqliteEvidenceStore store();
  void close();   // closes the store and deletes the temp file; safe to call twice
}
```
- **Role:** the Ask tab has a Viewer/Analyst selector (default Analyst). Changing it builds a new `AskPresenter` with that
  `Role`; the constructor contract doesn't change. `FORBIDDEN_FIELD_FOR_ROLE` gets the message "The Viewer role can't
  read packet payload fields (Info, HTTP/DNS/TLS details). Switch to Analyst or ask about addresses, ports or protocols."
- **Session lifecycle:** each log load closes the previous `EvidenceSession` and opens a new one off the FX thread. App
  exit closes it too (`Application.stop`).
- **Honest LLM failures (core swallows them):** `NlQueryService` and `GroundedAnswerService` catch `LlmException` and carry on
  with empty output. A bad API key, a rate limit or a network outage would therefore show up as "Couldn't answer: malformed
  query", which is misleading. The UI wraps the real client, with no core change:
  ```java
  final class RecordingLlmClient implements LlmClient {   // package presenter
    RecordingLlmClient(LlmClient delegate);
    LlmResponse complete(LlmRequest req) throws LlmException; // delegates; on LlmException stores it, then rethrows
    Optional<LlmException> lastError();   void reset();       // AskPresenter calls reset() before each ask
  }
  ```
  After `explain(...)`, if `lastError()` is present, `ask` returns status **ERROR** with `rejectionText` built from
  T13b's `UserMessages.fromException(ASK, e)` (title, what and hint), instead of REJECTED. The rest of the view model is still
  filled, so "How this answer was produced" shows the step that got through. If validation passed but `result` is null
  (an SQLException that core swallowed), the status is ERROR "Evidence database error".
- **Error wording:** every ERROR and REJECTED text comes from `UserMessages` (T13b) or the RejectReason mapping above, never
  from `e.getMessage()` directly.
- Each `RejectReason` maps to a plain-language message.
- CONTRADICTED / UNSUPPORTED claims are visibly marked, never hidden.
- On log load, import into a temp evidence store (T02); `captureId` = file name.
- `static String badgeClass(String label)` (package-private, in AskPresenter): SUPPORTED → `badge-ok`,
  UNSUPPORTED → `badge-warn`, CONTRADICTED → `badge-error`, UNCHECKABLE/unknown/null → `badge-muted`
  (these classes are defined in T13b's `app.css`).
- Rejection messages are plain language with no enum names, and each ends with a next step, e.g. "Try naming a host,
  port or protocol". T12 found that `qwen/qwen3.8-27b` rejects most real questions, so this text is what users will
  see most often.

## Look and conventions (added 2026-12-13 after the UI review; must match T13b's styling)
- **Layout (Ask tab):** at the top, a question `TextField` (prompt "Ask about this capture — e.g. Which hosts contacted port 22?")
  and an **Ask** button (`.button-primary`, the default button, so Enter submits). Below them, 3 example questions as
  `Hyperlink`s that fill the field. Then a scrollable result area, and a footer with `timingText` (muted, right-aligned).
- **Result header** (the badge and result card fade in over 200 ms, per T13b's "Motion"; T13f later adds the pipeline strip here): a status badge: OK → `badge-ok` "Answered", REJECTED → `badge-warn` "Couldn't answer",
  ERROR → `badge-error` "Error". When the status is REJECTED or ERROR, `rejectionText` appears under the badge.
- **Sections:** "Facts (n)", "Interpretations (n)", "Insufficient evidence (n)", each with a `.section-title` header.
  An empty Interpretations or Insufficient section is hidden; an empty Facts section shows "No factual claims".
- **Claim row:** the claim text, a label badge (`badgeClass`), then one `Hyperlink` per citation (`[E2]`). CONTRADICTED and
  UNSUPPORTED rows also get a tinted left border (`.claim-contradicted`, `.claim-unsupported`). They stay visible and are never collapsed.
- **Citation click:** `frameForCitation(id)` → T13b's `selectFrame(frameNo)` (switches to Packets, clears the filter if the
  row is hidden, selects it, scrolls to it). An unknown id shows "Evidence <id> is not in this log" in the status bar.
  A **known** id with no single frame (the citation came from an aggregate query — TOP_TALKERS, PORT_ACTIVITY,
  PROTOCOL_BREAKDOWN, LIST_HOSTS, COUNT, DELAY_STATS — none of which select `frame_no`) instead shows "Evidence <id>
  summarizes several packets and isn't tied to one row" (`AskPresenter.isKnownCitation`, added 2026-12-14; see Handoff).
- **Busy state:** while a question runs, Ask and the field are disabled and a small `ProgressIndicator` shows. The question runs in a
  daemon `Task`, so two questions never overlap. Next to the spinner, a live elapsed counter reads "Asking the model… 4 s" (1 s
  `Timeline`), and the status bar shows the T13b busy state. After 20 s, a muted line adds "Free models can take up to a
  minute". Loading another log while a question runs is allowed: the answer is discarded when it arrives, with the INFO
  message "Answer discarded — a different log was loaded", rather than shown against the wrong capture.
- **Privacy confirmation (once per app session, Analyst role only):** before the first question, ask: "Your question and
  up to N evidence rows will be sent to <LLM host>. Rows can include packet payload such as HTTP paths, DNS names and TLS
  server names. Continue?" Buttons: Send (default) / Cancel. Add a "Don't ask again this session" checkbox. The Viewer role
  skips it because payload fields are blocked. The host comes from the configured client URL, never hardcoded.
- **Outcome feedback:** OK → status bar SUCCESS "Answered in 6.2 s · 3 facts, 1 contradicted" (counts by label).
  REJECTED → WARNING. ERROR → the result card shows it (not a modal dialog), because the user is already looking there.
- **Disabled states (inline text instead of a per-question error):** with no log loaded, show "Load a log first". If the LLM
  can't be built because the `NPS_LLM_*` env vars are unset, show "LLM not configured — set NPS_LLM_API_KEY and NPS_LLM_MODEL".
- **Transparency:** a collapsed `TitledPane` "How this answer was produced" holds the role used, `queryJson` (monospace),
  `validationIssues` as a list, the result rows in a small `TableView` (`resultColumns`/`resultRows`), and `tokensText`
  next to `timingText` in the footer. When `evidenceTruncated` is true, a muted note above the facts says "Only the first
  N evidence rows were given to the model". For a REJECTED outcome, this pane opens automatically so the user can see why.
- **Text:** claim text is selectable (a read-only styled `TextField`/`Label` with a copy action), so users can paste answers into reports.

## Acceptance tests — `AskPresenterTest`
1. OK outcome → facts and interpretations split correctly; labels carried.
2. Rejected outcome → status REJECTED, readable reason, no claims.
3. `frameForCitation("E2")` → frameNo of item 2; unknown ID → empty.
3b. `isKnownCitation(id)`: true for a real citation whose query had no `frame_no` (e.g. TOP_TALKERS) even though
    `frameForCitation` is empty for it; false for an unknown id.
4. Service throws → status ERROR, message has no stack trace.
5. Every `RejectReason` value → a non-blank message that contains no enum constant name (parameterized over `RejectReason.values()`).
6. `badgeClass`: each `ClaimLabel` value maps as specified; null and "FOO" → `badge-muted`.
7. Transparency: an OK outcome fills `queryJson`, `resultColumns`/`resultRows`, and a `tokensText` summing both steps'
   tokens; a bundle with `truncated=true` sets `evidenceTruncated`; a rejected outcome keeps `queryJson` and lists
   `validationIssues` without enum names.
8. A VIEWER outcome rejected with `FORBIDDEN_FIELD_FOR_ROLE` → its message mentions "Viewer" and "Analyst".

`EvidenceSessionTest`
1. `open` with 3 rows → `store().count(captureId) == 3`.
2. `close` deletes the temp file; a second `close` doesn't throw.

`AskPresenterTest` (added for honest LLM failures; use `RecordingLlmClient` around a Mockito-mocked `LlmClient` that throws; core's `ScriptedLlmClient` is test-only and not on the ui-fx classpath)
9. The client throws `LlmException("…", 401)` → status ERROR, the text says the API key was rejected and names `NPS_LLM_API_KEY`,
   and it never says "malformed". A 429 → ERROR with "Rate limit"; a `ConnectException` cause → "Can't reach the LLM provider".
10. After a failing ask, a following successful ask isn't polluted (`reset()` works) → status OK.
11. Validation ok but `result == null` → status ERROR "Evidence database error".

## Done when
- [x] `mvn -q test -Dtest=AskPresenterTest+EvidenceSessionTest` green (in `src/ui-fx`)
- [x] `mvn verify` in `src/ui-fx` passes the 90% JaCoCo gate
      (local JDK is 25 and ui-fx pins JaCoCo 0.8.11; if the gate errors rather than reporting low coverage,
      see the T00 Handoff and ask the user before bumping JaCoCo)
- [x] Manual: `mvn javafx:run`, load a sim log, ask the port-22 question, click a citation → row selected
      (mechanism confirmed 2026-12-15 with a port-80 HTTP citation instead — this sim log has no port-22 traffic;
      same `frameForCitation`/`selectFrame` code path)
- [x] Manual: switching to Viewer and asking for HTTP paths gives the role message; "How this answer was produced" shows the query and rows
      (reproduced live 2026-12-15 with a better question — "What HTTP path..." never reaches the role check for either
      role, see Handoff — not model drift)
- [x] Manual, feedback: with a wrong `NPS_LLM_API_KEY` the card says the key was rejected (not "malformed"); with the network off it says
      "Can't reach the LLM provider"; the elapsed counter ticks; the privacy prompt appears once for Analyst and never for Viewer;
      loading another log mid-question shows "Answer discarded"
- [x] Manual: a rejected question shows the amber badge and a next-step hint; a CONTRADICTED claim is visibly tinted;
      Ask is disabled with an explanation when no log is loaded (the no-log state wasn't put on screen this
      session — safely reproducing it would mean touching the shared default log file other running instances
      depend on, so this one sub-item is confirmed by code review of `AskPane.refreshDisabledState` only, not by eye)

## Context
`src/ui-fx/PacketLogViewer.java` (grep for tab creation and `selectFrame` only), `src/ui-fx/presenter/LogPresenter.java`,
`src/ui-fx/resources/app.css`, `src/ui-fx/presenter/UserMessages.java` (T13b), T13b's Handoff, `core.llm.{LlmClient,LlmException}`, contract section of T11, `src/core/llm/query/RejectReason.java`,
`src/core/llm/grounding/ClaimLabel.java`, the public signatures of `SqliteEvidenceStore` (grep), and the record headers of
`NlQueryOutcome`, `ValidationResult`, `QueryResult` and `EvidenceBundle`.

## Handoff
- 2026-12-13 (spec-only session, nothing implemented yet): after a review of the whole UI, the user chose to (1) add the
  "Look and conventions" section, acceptance tests 5–6 and the `badgeClass` contract here; (2) split the polish of the
  existing viewer into T13b, which T13 now depends on; (3) exclude the JavaFX view classes from the JaCoCo gate (done in
  T13b's pom edit). Status stays TODO.
- 2026-12-13 (second pass, same session): after checking every core capability against the UI, added the Ask transparency
  items (role selector, "How this answer was produced", tokens, truncation notice), `EvidenceSession` (shared with T13c/T13d),
  and acceptance tests 7–8 plus `EvidenceSessionTest`. New follow-ups: T13c (analysis views) and T13d (demo scenarios).
- 2026-12-13 (third pass): added `RecordingLlmClient` (core's `NlQueryService`/`GroundedAnswerService` swallow
  `LlmException`, so without it a bad key, rate limit or outage would look like "malformed query"), the elapsed counter,
  the once-per-session privacy confirmation for Analyst, discarding stale answers, and acceptance tests 9–11.
- 2026-12-13 (motion pass, spec-only): the result card and badge fade in (T13b "Motion"). The answer-pipeline strip is in T13f.
- 2026-12-14 (implementation session): built per Contract and Scope. New `AskPresenter`, `EvidenceSession`, `RecordingLlmClient`
  (all `presenter/`, no JavaFX types) and `view/AskPane.java` (thin, wired into `PacketLogViewer` as a fourth tab). Tests:
  `AskPresenterTest` 22 cases (acceptance tests 1–11, several split into multiple `@Test`/`@ParameterizedTest` methods),
  `EvidenceSessionTest` 2. ui-fx total: 97 → **121** (+24). Root unchanged at **171**. `mvn verify` in `src/ui-fx`: all
  coverage checks met (presenter package, including the three new classes, is covered by real tests; `AskPane`/
  `PacketLogViewer` stay excluded per T13b's JaCoCo config).
  - **Deviation — no Mockito for `AskPresenterTest`.** The spec's Scope says "Mockito for services", but this JDK (Temurin 25)
    with the project's pinned `mockito-core 5.11.0` cannot inline-mock final classes: `GroundedAnswerService` (and every
    class it touches — `NlQueryService`, `PromptBuilder`, `ClaimVerifier`) is `final`, and Mockito's inline mock maker
    throws `Could not modify all classes` / `Unsupported class file major version 69` (JaCoCo hits the same JDK-25 class-file
    issue on `java.sql.*`, already noted as expected noise in root `CLAUDE.md`). Rather than bump a pinned dependency
    (against the Global rules) to chase JDK-25 support, `AskPresenterTest` wires the **real** pipeline the way core's own
    `GroundedAnswerServiceTest` does (`NlQueryService` + real `SqliteEvidenceStore` via `@TempDir` + `QueryCompiler` +
    `QueryValidator` + `ReadOnlyExecutor`), with a small hand-rolled queued fake `LlmClient` (never the network) standing in
    for `ScriptedLlmClient`, which core keeps test-only and off the ui-fx classpath (the spec says as much in its
    acceptance-test note for cases 9–11). Two tests needed a deliberate real-pipeline trick instead of a mock: "service
    throws" passes a `null` `GroundedAnswerService` so `svc.explain(...)` throws a genuine `NullPointerException`, caught by
    `AskPresenter`'s own `catch (RuntimeException e)`; "validation ok but result == null" closes the real
    `SqliteEvidenceStore` before asking, so `NlQueryService`'s own `catch (SQLException e)` fires for real. If a future JDK/
    Mockito combo fixes inline mocking, these tests don't need to change — they already exercise the intended behavior, just
    through real objects instead of stubs.
  - **Deviation — `badgeClass` duplicated, not shared.** The contract marks `AskPresenter.badgeClass` package-private
    (tested from `AskPresenterTest`, same package). `AskPane` lives in package `view` and can't call it, and widening it to
    `public` would be new API beyond the contract. `AskPane` has its own private 4-line copy of the same `ClaimLabel` →
    CSS-class mapping. If this mapping ever changes, update both.
  - **`EvidenceSession` gained one test-only accessor** (`Path dbFile()`, package-private, not in the contract) so
    `EvidenceSessionTest` could assert the temp file is actually deleted on `close()`.
  - **Rejection/error wording:** `AskPresenter` builds `rejectionText` for ERROR by concatenating `UserMessages.UserMessage`'s
    `title`/`what`/`hint` (title: what. hint), and for REJECTED by joining the distinct `RejectReason` messages from a fixed
    9-entry map (one per `RejectReason` value, each plain-language with a next step, none containing the enum constant
    name — verified by the parameterized test). `FORBIDDEN_FIELD_FOR_ROLE` uses the spec's exact wording.
  - **PacketLogViewer wiring:** a new `EvidenceSession` opens on every successful log load (`captureId` = file name) and
    closes on the next load, a load failure, or app exit (`Application.stop()` override); `GroundedAnswerService`/
    `RecordingLlmClient` rebuild alongside it (the `LlmClient` itself, from `LlmClientFactory.fromEnvironment()`, is built
    once and cached — if that throws, `AskHost.llmConfigError()` reports "LLM not configured" and stays that way for the
    session, consistent with env vars needing a restart anyway). `AskHost` (a private nested class implementing
    `AskPane.Host`) is the only crossing point between the default-package viewer and the `view`/`presenter` packages.
  - **Not yet confirmed — needs a display, so left for the user:** all four manual Done-when items (`javafx:run` end-to-end
    ask + citation click; Viewer role message + transparency pane; wrong API key / network-off wording, elapsed counter,
    privacy prompt timing, discard-on-reload; rejected badge + CONTRADICTED tint + disabled states). Please run these and
    report back — I can fix anything that doesn't match before flipping Status to DONE.
  - **Open design note, not blocking:** the privacy-confirmation dialog's "Don't ask again this session" checkbox is wired
    so leaving it checked (the default) matches the heading's "once per app session"; unchecking it means the prompt
    reappears on every question. The spec didn't say which way the checkbox should go — flag if you want the opposite.
- 2026-12-14 (manual verification session, against a live `javafx:run` + the real Groq provider from `llm.properties`,
  driven by screen automation — see root CLAUDE.md's LLM layer section): also fixed a bug this surfaced (unrelated,
  pre-existing `LogPresenter` `captureId` hardcoded to `"ui"`, which meant Ask/Stats queries never matched any stored
  row; see `LogPresenterTest` regression test, already committed separately from this task).
  - **Confirmed working:** app launches with a sim log auto-loaded; privacy prompt appears once for Analyst
    ("Send to api.groq.com?") and correctly doesn't reappear after checking "Don't ask again this session"; "How this
    answer was produced" discloses the role, the exact prompt/model/token counts, the generated query JSON and the
    result rows, for both answered and unsupported outcomes; an unsupported question shows the amber "Couldn't answer"
    badge with the "Try naming a host, port or protocol" hint; a question with real matching data ("Which IP address
    sent the most packets?") produces a `SUPPORTED` Fact with a `[E1]` citation; an out-of-evidence question (port 22,
    which this sim log has no traffic on) correctly reports "Insufficient evidence" rather than hallucinating.
  - **Bug found and fixed — citation click on an aggregate fact.** Clicking `[E1]` on the top-talkers fact above showed
    "Evidence E1 is not in this log", which is wrong: E1 is real, it just has no single `frame_no` because
    `ReadOnlyExecutor` never selects that column for a grouped query (`EvidenceBundle.from` then sets `frameNo = null`
    for every item — see `EvidenceBundle.java:34`). Fixed by adding `AskPresenter.isKnownCitation(String)` (true iff the
    id exists in `lastBundle`, regardless of whether it has a frame) and using it in `AskPane.onCitationClick` to tell
    "unknown id" apart from "known id, not row-addressable", with an accurate message for the latter. Regression test:
    `AskPresenterTest.isKnownCitation_trueForAggregateFactWithNoSingleFrame` (TOP_TALKERS query → citation exists,
    `frameForCitation` empty, `isKnownCitation` true). Re-verified live after the fix: same question, same citation,
    now shows "Evidence E1 summarizes several packets and isn't tied to one row." ui-fx total 140 (was 139 after the
    captureId fix's own new test), `mvn test` green.
  - **Not exercised this session, left for a future check:** the exact "port-22 question, click a citation → row
    selected" sub-item (this sim log has no port-22 traffic, so that specific question never produces a citation —
    the underlying mechanism is unit-tested via `frameForCitation_knownAndUnknownIds` and is unchanged by today's fix);
    wrong-`NPS_LLM_API_KEY` wording; network-off wording (user asked to check this one personally — see
    [[concurrent-sessions-risk]], a shared-network action); elapsed-counter ticking; discard-on-reload; CONTRADICTED
    tint; Ask-disabled-with-no-log.
  - **Discrepancy worth a decision:** the Viewer-role rejection message ("The Viewer role can't read packet payload
    fields...") did not reproduce live. Asked the exact phrasing from `eval/query-accuracy/questions.jsonl` q103
    ("What HTTP path did each host request?") as Viewer twice; the live model (`openai/gpt-oss-120b` via Groq) both
    times returned `{"intent":"UNSUPPORTED","limit":1}` — the generic "Couldn't answer" message — instead of a query
    shape that reaches `QueryValidator`'s role check. So the role-rejection *code path* was never exercised live; only
    confirmed via its own acceptance test (case 8, `FORBIDDEN_FIELD_FOR_ROLE`). This may be model drift since T08c's
    eval run (T08c's Handoff flagged an open 429/quality hypothesis already — see [[groq-llm-env-config]]) rather than
    a UI bug. Needs the user's call on whether this blocks Done: the message plumbing is correct and tested; only the
    live model's query-generation for this question shape doesn't trigger it today.
  - Status stays IN_PROGRESS: the manual checklist is now substantially exercised, with one confirmed-and-fixed bug,
    but several sub-items (above) remain unconfirmed and one discrepancy needs a decision before flipping to DONE.
- 2026-12-15 (live verification session, screen-automation-driven `javafx:run`, no code changes — every item below
  matched the spec on the first try): closed every remaining sub-item from the entry above except the Viewer-role
  discrepancy.
  - **Wrong-API-key wording, confirmed**, via an `OPENAI_COMPATIBLE` stub endpoint that always returns HTTP 401
    (no real Groq key spent): the card read "API key rejected: The LLM provider rejected the API key. Check
    NPS_LLM_API_KEY (User environment), then restart the app." — never "malformed".
  - **Network-off wording, confirmed** — not by disabling the real adapter (a shared-network action, correctly
    left for a human), but by pointing `NPS_LLM_URL` at `127.0.0.1:1` (nothing listening): the real
    `java.net.ConnectException` this produces is exactly the exception class `UserMessages.classify` already
    matches, so this is the same code path a real outage would hit. Card read: "Can't reach the LLM provider: The
    LLM provider could not be reached. Check the internet connection or proxy."
  - **Discard-on-reload, confirmed**: asked a question against a stub endpoint with an artificial 4 s delay on its
    explain call, clicked Reload mid-flight; once the delayed answer arrived the status bar showed "ℹ Answer
    discarded — a different log was loaded." and the result card stayed empty.
  - **CONTRADICTED tint, confirmed**: the same stub returned a crafted claim ("The HTTP packet on port 80 is
    actually UDP traffic.", citing a real `E1` row whose actual `app_proto` is HTTP) to force a genuine
    `PROTOCOL_MISMATCH`. Screenshot showed the claim row with a red-tinted left border, a red `CONTRADICTED`
    badge, and `[E1]`, matching `AskPresenter.badgeClass`/`.claim-contradicted` exactly.
  - **Citation click → row selected, confirmed** with a real (non-aggregate) citation: clicking `[E1]` on the
    CONTRADICTED fact above switched to the Packets tab and selected/highlighted Frame No. 1 (the actual port-80
    HTTP packet cited). This sim log still has no port-22 traffic, so the spec's exact question can't be asked
    against it, but the code path (`frameForCitation` → `selectFrame`) is the same one that would handle it.
  - Why a stub endpoint rather than the real model for these four: it makes the LLM's behavior deterministic
    (a live free-tier model won't reliably produce a contradiction or a slow response on request) and avoids
    spending Groq quota on repeated manual retries; `OPENAI_COMPATIBLE` with a local `NPS_LLM_URL` needs no API
    key and exercises the exact same `OpenAiCompatibleLlmClient`/`LlmHttp`/`UserMessages` code the real provider
    uses.
  - **Still not confirmed live:** the Ask-disabled-with-no-log state (confirmed by code review only this
    session; see the Done-when note above for why it wasn't reproduced live).
  - Status stays IN_PROGRESS pending the Viewer-role discrepancy (resolved below).
- 2026-12-15 (same day, follow-up): the user pushed back on accepting the Viewer-role discrepancy as
  unexplained model drift and asked why a more specific question couldn't reproduce it. Reading
  `QueryPrompt.systemPrompt()` found the actual cause: the system prompt given to the LLM has **no field
  mapping at all for "HTTP path"** — it only gives worked examples for `app.SNI` and `app.Query` — so the
  original test question ("What HTTP path did each host request?", from `eval/query-accuracy/questions.jsonl`
  q103) returns `UNSUPPORTED` for *every* role, never reaching `QueryValidator`'s `FORBIDDEN_FIELD_FOR_ROLE`
  check at all (it short-circuits on `intent == UNSUPPORTED` before the role check runs). This was a bad test
  question, not model drift or a bug.
  - **Reproduced live** with a question that matches one of the prompt's own worked examples instead: asked
    "What domains did any host visit?" as Viewer against the live Groq provider (same window/session as the
    rest of this entry). The model generated `{"intent":"LIST_HOSTS","filters":[],"group_by":["app.SNI"],
    "limit":100}` (a real payload-field query, matching the prompt's `app.SNI` worked example), which
    `QueryValidator` correctly rejected. Card showed: badge "Couldn't answer", rejection text and
    "Validation notes" both reading "The Viewer role can't read packet payload fields (Info, HTTP/DNS/TLS
    details). Switch to Analyst or ask about addresses, ports or protocols." — the spec's exact wording.
  - No code change needed; this closes the discrepancy entirely. Status flips to DONE — every Done-when item
    is now confirmed (live, or by code review for the one sub-item noted above that can't safely be
    reproduced live without touching another running instance's shared log file).
