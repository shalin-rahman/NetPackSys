# T10 — `ClaimVerifier`
Status: DONE | Depends: T09 | RQ: 2 | Size: M

## Goal
Deterministically label each claim in a grounded answer as supported, unsupported, contradicted, or uncheckable.

## Scope
- Create in `src/core/llm/grounding/`: `Claim`, `GroundedAnswer`, `ClaimLabel`, `VerifiedClaim`, `ClaimVerifier`
- Create tests: `src/tests/core/llm/grounding/ClaimVerifierTest.java`
- Out of scope: semantic/NLI checking (manual annotation covers that in T12).

## Contract
```java
enum Kind { FACT, INTERPRETATION }
record Claim(String text, Kind kind, List<String> evidence) {}
record GroundedAnswer(List<Claim> claims, List<String> insufficientEvidence, boolean parseError) {
  static GroundedAnswer fromJson(String llmText); // tolerant of code fences; failure → empty claims, parseError=true
}
enum ClaimLabel { SUPPORTED, UNSUPPORTED, CONTRADICTED, UNCHECKABLE }
record VerifiedClaim(Claim claim, ClaimLabel label, List<String> reasons) {}
final class ClaimVerifier { List<VerifiedClaim> verify(GroundedAnswer a, EvidenceBundle b); }
```
Rules (in order):
1. FACT with no IDs, or any ID not in the bundle → `UNSUPPORTED` (reason `MISSING_CITATION` / `UNKNOWN_ID`).
2. Extract atoms from claim text: IPv4 addresses, ports (`port N`, `:N`), protocol names (HTTP/DNS/TLS/TCP/UDP),
   integers next to `packets|requests|queries|ports|hosts`.
3. IP/port/protocol atom absent from all cited items → `CONTRADICTED` if cited items hold a *different*
   value for that field, else `UNSUPPORTED`.
4. Count atom must equal the cited aggregate value or the number of cited items → else `CONTRADICTED`.
5. No atoms but valid citations → `UNCHECKABLE`. All atoms matched → `SUPPORTED`.
6. INTERPRETATION: only rule 1's unknown-ID check applies; otherwise `UNCHECKABLE`.

## Acceptance tests — `ClaimVerifierTest`
1. Claim with correct IP + port, cited → SUPPORTED.
2. FACT without citations → UNSUPPORTED / MISSING_CITATION.
3. Cites `E9` that does not exist → UNSUPPORTED / UNKNOWN_ID.
4. Says port 23, evidence says 22 → CONTRADICTED.
5. "48 ports" but evidence aggregate = 40 → CONTRADICTED.
6. IP not in evidence, no conflicting value → UNSUPPORTED.
7. INTERPRETATION with valid citation → UNCHECKABLE.
8. LLM text not valid JSON → empty claims, parseError true.

## Done when
- [x] `mvn -q test -Dtest=ClaimVerifierTest` green
- [x] `mvn -q test` green

## Context
Contract section of T09.

## Handoff
- 2026-12-13: Implemented `Claim` (with nested `Kind` enum), `GroundedAnswer`, `ClaimLabel`, `VerifiedClaim`,
  `ClaimVerifier` in `src/core/llm/grounding/`, plus `ClaimVerifierTest` in `src/tests/core/llm/grounding/`.
- Atom matching ignores column names for IP/protocol atoms (scans all field *values* in cited items) but
  uses a key-name heuristic for ports (`key.toLowerCase().contains("port")`) to tell a port field apart
  from any other numeric field (e.g. an aggregate `cnt`) — needed because `EvidenceItem.fields()` carries
  whatever column names the query produced, not a fixed schema. Not specified by the Contract; recorded
  here since T11/T13 should keep emitting `*port*`-named columns for grouped/filtered port data if they
  want `ClaimVerifier` to catch port contradictions.
- Reason strings are colon-suffixed with the offending value (`"PORT_MISMATCH:23"`, `"IP_NOT_FOUND:10.0.0.9"`,
  `"UNKNOWN_ID:E9"`) rather than bare codes — the two codes the spec names verbatim (`MISSING_CITATION`,
  `UNKNOWN_ID`) are still matched by tests via `contains(...)`, not exact equality.
- Per-claim label combines all extracted atoms: any `CONTRADICTED` atom wins over any `UNSUPPORTED` atom,
  which wins over `SUPPORTED`; this isn't spelled out in the Contract's ordered rules (which read atom-by-atom)
  but was the simplest way to produce one label per claim with possibly-multiple atoms.
- Rule 4 (count) never yields `UNSUPPORTED`, only `CONTRADICTED` or a match, per the Contract's literal
  wording ("else CONTRADICTED").
- Added one test beyond the spec's numbered 8 (`jsonWrappedInCodeFenceParsesSuccessfully`) to exercise
  `GroundedAnswer.fromJson`'s "tolerant of code fences" requirement, which the 8 numbered cases don't cover
  directly — a minor scope addition, not a deviation from the Contract itself.
- Tests: `ClaimVerifierTest` 9/9 on first run, no fix cycle needed.
- Root `mvn test`: 146/146 (baseline 137 after T09, +9 new here), 0 failures, no regressions. UI-fx was also
  re-checked before this task started (27/27, unrelated to this task's scope) to confirm the branch's earlier
  functionality was intact.
- Deviations from Contract: none to the listed record/class shapes. `Kind` was nested inside `Claim` (not a
  top-level file) since the Scope's "Create" list names only 5 files and `Kind` isn't one of them.
- Open for T11: `GroundedAnswerService` (T11) is the first caller that will feed a real `LlmClient.complete()`
  response through `GroundedAnswer.fromJson()` then `ClaimVerifier.verify()`. If real LLM output cites ports
  via a column name without "port" in it, or omits port-like keys entirely, `ClaimVerifier` will fall back to
  `UNSUPPORTED`/`PORT_NOT_FOUND` rather than `CONTRADICTED` even on a genuine mismatch — worth watching once
  T11 runs against real Groq output rather than hand-built `EvidenceBundle`s.
