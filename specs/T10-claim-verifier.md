# T10 — `ClaimVerifier`
Status: TODO | Depends: T09 | RQ: 2 | Size: M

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
- [ ] `mvn -q test -Dtest=ClaimVerifierTest` green
- [ ] `mvn -q test` green

## Context
Contract section of T09.

## Handoff
