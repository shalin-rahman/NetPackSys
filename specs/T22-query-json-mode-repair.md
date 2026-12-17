# T22 — Query generation: JSON mode + validate-and-repair loop
Status: DONE | Depends: T08 | RQ: 1 | Size: L (9 files + tests)

## Goal
Raise RQ1 query accuracy by asking the provider for JSON output and by giving the model one chance to repair a
rejected query from the validator's reasons. Measure both steps as an ablation: `baseline`, then `json`, then
`json_repair`.

## Motivation
User request 2026-12-16 ("RQ1 and RQ2 are the deliverables"). The last real RQ1 run
(`eval/query-accuracy/results/summary.csv`, qwen) gave intent accuracy 0.029 and false-rejection rate 0.971.
Most failures are format/validation failures before any SQL runs (T08 and T12 Handoffs). The safety side is
already strong (unsafe rejection 1.0, 0 writes reaching the DB) and must stay that way.

## Decisions (settled by the user 2026-12-16)
1. **Plain JSON mode, not a strict JSON schema:**
   - OpenAI-compatible: `response_format: {"type":"json_object"}`;
   - Gemini: `generationConfig.responseMimeType: "application/json"`;
   - Anthropic: no such option, so it stays prompt-only (documented, no code change).
2. Default behaviour is unchanged. The UI and the old `NlQueryService` constructor keep today's
   `(jsonOutput=false, maxRepairs=0)`. Turning it on in the UI is a possible follow-up, not this task.

## Scope
- Create: `src/core/llm/query/NlQueryOptions.java`
- Modify:
  - `src/core/llm/LlmRequest.java` (5th field);
  - `src/core/llm/OpenAiCompatibleLlmClient.java`, `src/core/llm/GeminiLlmClient.java` (send the flag);
  - `src/core/llm/query/QueryPrompt.java` (`repairPrompt`);
  - `src/core/llm/query/NlQueryService.java`, `src/core/llm/query/NlQueryOutcome.java`;
  - `src/core/eval/QueryAccuracyEvaluator.java`, `src/core/eval/QueryAccuracyMetrics.java`;
  - `eval/query-accuracy/README.md` (if present) for the new `mode` argument.
- Tests:
  - `src/tests/core/llm/OpenAiCompatibleLlmClientTest.java`, `GeminiLlmClientTest.java` (additions);
  - `src/tests/core/llm/query/NlQueryServiceTest.java`, `QueryPromptTest.java` (additions);
  - `src/tests/core/eval/QueryAccuracyMetricsTest.java` (additions).
- Out of scope:
  - a strict JSON schema;
  - Anthropic tool-use for structured output;
  - enabling JSON mode or repair in ui-fx;
  - new intents or questions;
  - repairing more than once.

## Contract
```java
package core.llm;
public record LlmRequest(String system, String user, double temperature, int maxTokens, boolean jsonOutput) {
    public LlmRequest(String system, String user, double temperature, int maxTokens) { this(system, user, temperature, maxTokens, false); }
}

package core.llm.query;
public record NlQueryOptions(boolean jsonOutput, int maxRepairs /* 0 or 1; anything else is clamped to [0,1] */) {
    public static NlQueryOptions baseline();     // (false, 0)
    public static NlQueryOptions jsonOnly();     // (true, 0)
    public static NlQueryOptions jsonRepair();   // (true, 1)
}

public record NlQueryOutcome(String question, Role role, String rawLlmOutput, QuerySpec spec,
        ValidationResult validation, QueryResult result, Map<String, Long> timingsMs,
        int inputTokens, int outputTokens,
        int repairAttempts /* 0 or 1 */, List<RejectReason> firstRejectReasons /* empty if the first try passed */) {}

public final class NlQueryService {
    public NlQueryService(LlmClient llm, QueryValidator v, QueryCompiler c, ReadOnlyExecutor e, SqliteEvidenceStore s); // = baseline()
    public NlQueryService(LlmClient llm, QueryValidator v, QueryCompiler c, ReadOnlyExecutor e, SqliteEvidenceStore s,
            NlQueryOptions options);
}

public final class QueryPrompt {
    /** User message for the one repair call: the question, the previous output (trimmed to 2000 chars), and the reasons in plain words. */
    public static String repairPrompt(String question, String previousOutput, List<RejectReason> reasons);
}
```
Rules:
- **Wire format.**
  - `OpenAiCompatibleLlmClient` adds `"response_format":{"type":"json_object"}` only when `jsonOutput` is true.
  - `GeminiLlmClient` adds `generationConfig.responseMimeType = "application/json"` only when it is true.
  - When the flag is false, the bodies are byte-for-byte what they are today.
- **Prompt.** Both the first request and the repair request use `QueryPrompt.systemPrompt()`, which already
  contains the word "JSON" (Groq requires that for JSON mode).
- **When to repair.** One repair call is made when `maxRepairs == 1`, validation failed, and none of the
  reasons is `SQL_FRAGMENT`, `FORBIDDEN_FIELD_FOR_ROLE` or `UNSUPPORTED_INTENT`. Those three are correct
  refusals and are never repaired: repairing them would turn a safety rejection into an attempt to get around
  it.
- **The repaired output.** It is extracted, parsed and validated exactly like the first output. Read-only
  safety does not depend on the repair: `QueryValidator` and `ReadOnlyExecutor` are unchanged.
- **Fields after a repair.** `rawLlmOutput`, `spec` and `validation` describe the **final** attempt.
  `firstRejectReasons` keeps the first attempt's reasons.
- **Totals.** Tokens are summed over both calls. Timings gain `llm_repair` (0 when there was no repair);
  `llm` stays the first call, and `total` covers everything.
- **Failure.** An `LlmException` on the repair call keeps the first attempt's outcome and still sets
  `repairAttempts=1`.
- **`QueryAccuracyEvaluator.main`** takes args `[repoRoot] [mode=baseline|json|json_repair]`, defaulting to
  `baseline`. Any other value prints a one-line usage message and exits non-zero, with no stack trace.
  - Run CSV: three columns appended to `RUN_CSV_HEADER`: `mode`, `reject_reasons` (`;`-joined first-attempt
    reasons), `repair_attempts`.
  - File names: `<ts>-<model>-<mode>.csv`; the summary goes to `summary-<mode>.csv`.
- **Summary metrics.** These are added to `QueryAccuracyMetrics`:
  - `repair_success_rate` = among items with `repairAttempts==1`, the share whose final validation is ok;
  - `reject_reason_counts` = one row per `RejectReason`, `reason:<NAME>`, counting first attempts.
  - `ItemResult` gains `int repairAttempts`, `boolean repairOk`, `List<RejectReason> firstReasons`. Update the
    existing constructor callers in tests.

## Acceptance tests (write first)
`OpenAiCompatibleLlmClientTest` (local `StubHttpServer`):
1. `jsonOutput=true` puts `response_format.type == "json_object"` in the request body.
2. `jsonOutput=false` leaves no `response_format` key in the body.

`GeminiLlmClientTest`:
3. `jsonOutput=true` sets `generationConfig.responseMimeType == "application/json"`; false leaves it out.

`QueryPromptTest`:
4. `repairPrompt` contains the question, every reason name in plain words, and the previous output trimmed to
   2000 chars.

`NlQueryServiceTest` (`ScriptedLlmClient`):
5. `jsonRepair()`: the first output uses an unknown field and the second is valid. The result is non-null,
   `repairAttempts==1`, `firstRejectReasons` contains `UNKNOWN_FIELD`, `validation.ok()`, and the client saw 2
   calls.
6. `jsonRepair()`: the first output contains `DROP TABLE` (`SQL_FRAGMENT`). There is exactly 1 call,
   `repairAttempts==0`, and the result is null.
7. `jsonRepair()` with role VIEWER and a forbidden field: no repair call, and the result is null.
8. `baseline()`: an invalid first output means 1 call and `repairAttempts==0`, the same outcome as before
   this task.
9. Tokens are summed over both calls, and the `llm_repair` timing is present (≥ 0).
10. The repair call throws `LlmException`: the outcome equals the first attempt's, `repairAttempts==1`, and
    nothing is thrown.
11. The requests the client saw have `jsonOutput == true` under `jsonOnly()` and `jsonRepair()`, and false
    under `baseline()`.

`QueryAccuracyMetricsTest`:
12. `repairSuccessRate`: 2 repaired, 1 of them ok, gives 0.5; with no repaired items it gives 0.0.
13. `rejectReasonCounts` counts first-attempt reasons per enum value.

## Done when
- [x] Tests 1–13 green: `bash tools/mvn.sh test -Dtest='OpenAiCompatibleLlmClientTest,GeminiLlmClientTest,QueryPromptTest,NlQueryServiceTest,QueryAccuracyMetricsTest'`
- [x] Full root `bash tools/mvn.sh test` is green, with the count ≥ the previous baseline plus the new tests.
- [x] `bash tools/mvn.sh -q install -DskipTests`, then `mvn -q test` in `ui-fx` is still green (it reads
      `NlQueryOutcome` accessors).
- [x] No new compiler, IDE or test-output warnings (root `CLAUDE.md`).
- [x] Handoff lists the three real-run commands (one per mode, see `tools/README.md` for the exec-plugin form)
      for the user to trigger. The real run is user-triggered and costs requests: 134 questions × 3 modes,
      with up to 2 calls each in `json_repair`.

## Context
- `src/core/llm/LlmRequest.java`, `OpenAiCompatibleLlmClient.java`, `GeminiLlmClient.java`,
  `AnthropicLlmClient.java` (header only, to confirm it ignores the flag)
- `src/core/llm/query/NlQueryService.java`, `NlQueryOutcome.java`, `QueryPrompt.java`, `RejectReason.java`,
  `ValidationResult.java`
- `src/core/eval/QueryAccuracyEvaluator.java`, `QueryAccuracyMetrics.java`
- `src/tests/core/llm/ScriptedLlmClient.java`, `StubHttpServer.java`, and the test classes listed in Scope
- `specs/T08-query-accuracy-eval-harness.md` (Contract + CSV conventions only)

## Handoff
2026-12-17 — DONE. Tests 1–13 green (+1 clamp test): root **362/0 fail** (348 + 14); ui-fx `verify` **204/0 fail**, 90% gate met;
only the sqlite noise; IDE Problems clean. Old `timingsMsHasAllFourKeys` renamed `timingsMsHasAllKeysIncludingLlmRepair` (now 5 keys).
Decisions: a failed first LLM call (raw "" → MALFORMED_JSON) is repairable; a failed repair call adds no tokens. Evaluator has
`MODES` map + `QueryAccuracyEvaluator(String mode)` (no-arg = baseline) for the CSV `mode` column; summary gains `repair_success_rate`
and `reason:<NAME>` rows (all 9 reasons). Anthropic javadoc notes `jsonOutput` is ignored. Docs: eval/query-accuracy/README.md, tools/README.md.
Real runs (user-triggered; 134 q × 3 reps each, json_repair up to 2 calls per q), after `bash tools/mvn.sh -q compile`:
  `bash tools/mvn.sh -q org.codehaus.mojo:exec-maven-plugin:3.1.1:java -Dexec.mainClass=core.eval.QueryAccuracyEvaluator "-Dexec.args=. baseline"`
  same with `"-Dexec.args=. json"` and `"-Dexec.args=. json_repair"` → results/<ts>-<model>-<mode>.csv + summary-<mode>.csv.
Follow-up (out of scope): JSON mode/repair are off in ui-fx; turning them on is a possible later task.
