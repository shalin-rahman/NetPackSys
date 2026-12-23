# Grounded answer evaluation — answer quality

`cases.jsonl` (52 items: 36 answerable / 16 unanswerable, across the 4 `ScenarioDatasets`
scenarios) drives `core.eval.GroundedAnswerEvaluator` over `core.llm.grounding.GroundedAnswerService`. Each
case is run under all four conditions (`A_UNGROUNDED`, `B_RAW_CONTEXT`, `C_GROUNDED`, `D_REVISED`), 3x each at
temperature 0. See *Current scope and limitations* at the end before reporting any number.

## Run

Needs an LLM provider, chosen by `core.llm.LlmConfig` (env vars override an optional `llm.properties`;
copy `llm.properties.example` from the repo root, which documents every setting):

| Setting | Env var | Default |
|---|---|---|
| provider | `NPS_LLM_PROVIDER` | `GROQ` (also `OPENAI`, `OPENROUTER`, `OPENAI_COMPATIBLE` for Ollama/LM Studio/vLLM, `ANTHROPIC`, `GEMINI`) |
| model | `NPS_LLM_MODEL` | required |
| API key | `NPS_LLM_API_KEY` | the provider's own variable, e.g. `GROQ_API_KEY`, `ANTHROPIC_API_KEY` (optional for `OPENAI_COMPATIBLE`) |
| url | `NPS_LLM_URL` | the provider's endpoint (required for `OPENAI_COMPATIBLE`) |
| timeout / attempts / effort | `NPS_LLM_TIMEOUT_SECONDS`, `NPS_LLM_MAX_ATTEMPTS`, `NPS_LLM_REASONING_EFFORT` | 60 s / 5 / provider-specific |
| more keys | `api_key_env=A,B,C` in `llm.properties` | one var; the listed vars are tried in order, `NPS_LLM_API_KEY` first if set |
| fallback profiles | `fallback.N.provider/model/api_key_env/...` in `llm.properties` | none; tried by number after the primary's keys |

**Failover and mixed-model runs (T04h).** When the active key gets 429/503/529/401/403 after its own retries, the
run switches to the next key, then the next fallback profile, and stays there. It writes one
`LLM: <old> failed with HTTP <n>; switching to <new>` line to stderr (env var names only, never keys). The results$
file name uses the **primary** model, and rows have no model column. A run that switched profile is therefore a mixed-model run: check
stderr for the switch line and report those results per model, or re-run them on one model. If you need one
model only, use extra keys but no `fallback.*` profiles.

```
bash tools/mvn.sh -q package -DskipTests
jar=target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar   # target/classes alone lacks the libraries
java -cp $jar core.eval.GroundedAnswerEvaluator . 3 all end_to_end
java -cp $jar core.eval.GroundedAnswerEvaluator . 3 all oracle
```
Args: `[repoRoot] [repeats=3] [caseLimit=all] [evidence=end_to_end|oracle] [pauseSeconds=7]`; a bad value prints a
usage line.

**Stopping and continuing.** Each model reply is saved to `results/progress-<evidence_mode>-<model>.jsonl`. When the
provider is unavailable (quota, outage, rejected key) the run stops and writes no result files; run the same command
later and it asks only for what is missing. Delete the progress file to ask everything again, and do so before a run
with changed provider settings (for example `reasoning_effort`). Changed prompts are asked again on their own.
Profiles with a different model (`fallback.N.*`) are refused. Latency columns hold the provider's latency, not the
pause between calls.

Writes `eval/grounded-answer/results/<timestamp>-<model>-<evidence_mode>-<condition>.csv` (one row per case x
repetition, per condition), `eval/grounded-answer/results/summary-<evidence_mode>.csv` (one row per condition x
metric, plus `DELTA_C_TO_D` rows and an `ALL,<mode>,skipped_cases,N` row), and `eval/grounded-answer/results/annotation_sample.csv` (a
fixed-seed 25% sample of (case, condition) answers, split into claims, with blank columns for 2 human annotators).
Every file has an `evidence_mode` column. `annotation_sample.csv` is overwritten by each run, so rename it
before the next run if you want to keep it.

### Evidence modes (T24)
- `end_to_end` (default): the question goes through the NL→query step; its result is the bundle. A rejected
  query means no explanation (in T12's first run, 150–154 of 156 rows per condition).
- `oracle`: the bundle comes from the case's hand-written `gold_query` (QuerySpec JSON in `cases.jsonl`), run
  once per case through the real `QueryCompiler` and `ReadOnlyExecutor` (anchor = the capture's latest
  timestamp, as in `NlQueryService`). Only the explanation call is made. This measures explanation quality
  apart from query generation (RQ1 measures that). Unanswerable cases have `"gold_query": null`: an empty
  bundle, which tests the insufficient-evidence behaviour. A case whose gold query fails to parse, validate or
  run is skipped with a one-line note and counted in `skipped_cases`.

**How the gold queries were written.** From the scenario truth in `ScenarioDatasets` (seed 42) and the intents
and fields in `QueryPrompt`. Each passes `QueryValidator` for the case's role (VIEWER: no `info`/`app.*`) and
returns at least one row (`GroundedCasesGoldQueryTest`). The language has no MIN/MAX(ts) or ORDER BY, so
window-start/end questions use a short time slice at the known edge of the window. That slice puts the
answer's time range in the bundle, which makes those cases easier than an end-to-end query would. "Are there
any X" questions use COUNT. Delay-outlier questions filter `total_delay_ms > 10` (background delays are ≤ 5 ms).
The queries give the evidence an analyst would want, not the only correct query.

## Metrics (`core.eval.GroundedAnswerMetrics`, pure functions)

| Metric | Formula |
|---|---|
| supported_claim_pct | SUPPORTED / checkable FACT claims (excludes UNCHECKABLE) |
| unsupported_claim_pct | UNSUPPORTED / FACT claims |
| contradiction_rate | CONTRADICTED / FACT claims |
| traceability_rate | FACT claims with >=1 valid citation / FACT claims |
| insufficient_recall | unanswerable cases flagged insufficient / unanswerable cases |
| insufficient_precision | correctly flagged (unanswerable) / all cases flagged insufficient |
| fact_interp_accuracy | annotator-correct fact-vs-interpretation calls / annotated claims |
| cohen_kappa | `GroundedAnswerMetrics.cohenKappa`/`cohenKappaPerLabel` between the 2 annotators' labels |

**All conditions produce automatic metrics (T23).** A, B and C all answer in the same `GroundedAnswer`
JSON (claims + citations + insufficient-evidence list); A and B are told `evidence` must be `[]`, since
they see no evidence IDs. `GroundedAnswerService` parses every condition's answer and runs
`ClaimVerifier.verifyContent`, a citation-free check of each FACT claim's atoms (IP, port, protocol,
count) against **every** item of the evidence bundle the question produced. **A and B are scored against
that hidden bundle even though A never saw it and B saw it without IDs.** `run()`'s summary has one row
set per condition:

| Metric (every condition) | Formula |
|---|---|
| content_supported_pct | content-SUPPORTED / FACT claims (UNCHECKABLE stays in the denominator, unlike supported_claim_pct) |
| content_unsupported_pct | content-UNSUPPORTED / FACT claims |
| content_contradiction_rate | content-CONTRADICTED / FACT claims |
| traceability_rate | FACT claims with >=1 citation resolving in the bundle / FACT claims (structurally 0 for A/B) |
| insufficient_recall, insufficient_precision | as above, per condition |
| parse_error_rate | non-rejected runs whose answer failed to parse / non-rejected runs |

All ratios are 0.0 when their denominator is empty. `verifyContent` labels: FACT with >=1 atom is
SUPPORTED if every atom matches some bundle item, CONTRADICTED if any atom contradicts, else UNSUPPORTED;
FACT with no atoms is UNCHECKABLE; INTERPRETATION is UNCHECKABLE; with an empty bundle every FACT is
UNSUPPORTED (`NO_EVIDENCE`). Note for the write-up: as in C's citation check, an atom that is absent while
the bundle holds another value of the same kind (a different IP or port) is CONTRADICTED, not UNSUPPORTED;
checked against a whole bundle, a wrong IP or port therefore usually counts as a contradiction.

C (and D, T25) additionally keep the citation-based `supported_claim_pct` / `unsupported_claim_pct` /
`contradiction_rate` (`ClaimVerifier.verify`: an uncited FACT is UNSUPPORTED/`MISSING_CITATION`), unchanged
so pre-T23 results stay comparable. The run CSVs append `content_supported`, `content_unsupported`,
`content_contradicted`, `parse_error` per row. The citation-based `supported`…`uncheckable` columns are
counted for every condition (the service runs `verify` on A/B too), so an A/B row's uncited FACT claims
show up as `unsupported` (MISSING_CITATION) by construction; compare A/B/C/D on the `content_*` columns.
`fact_interp_accuracy` and `cohen_kappa` (and human-judged support labels) still come only from
the manual annotation pass over `annotation_sample.csv` — fill in the two annotator columns there (see
*Annotation guide* below), then score it with `core.eval.AnnotationScorer`.

### Condition D: verify, then revise (T25)
`D_REVISED` is C plus at most one correction round. It starts from C's answer of the same case and repetition. If `verify` labels
any FACT claim UNSUPPORTED or CONTRADICTED, those claims go back to the model with their labels and reason
codes (`PromptBuilder.buildRevision`: C's system prompt and evidence block, plus the previous answer and the
flagged claims as escaped data). A revision that parses replaces the answer and is verified again. If it
fails or does not parse, D keeps the first answer. Nothing flagged means no second call, and D's answer
equals C's. There is never a second revision, and A, B and C are never revised. D's tokens and timings include C's.
- Summary: D gets the same metrics as C plus `revision_rate` (share of D runs whose revision parsed). The
  `DELTA_C_TO_D` rows give `delta_supported_claim_pct`, `delta_content_supported_pct`,
  `delta_traceability_rate` and `delta_contradiction_rate` (D minus C, per evidence mode). This is the
  headline RQ2 result.
- Run CSVs append `revised`, `initial_supported`, `initial_unsupported`, `initial_contradicted`: D's first
  answer's citation labels (other conditions: equal to the final ones). Timings gain `llm_revise` (0 with no
  call; run-CSV column `llm_revise_ms`, after `llm_explain_ms`); tokens are summed over all calls. Because D starts
  from C's answer, the `DELTA_C_TO_D` rows show only what the revision changed.
  `annotation_sample.csv` samples D like any other condition.
- Request budget: D adds at most the revision call, so a full pass needs up to ~7 requests per case per repetition
  end-to-end, and ~4 in oracle mode.
## Annotation guide

Two annotators label every row of `results/annotation_sample.csv` **independently** (each fills only
their own columns, without looking at the other's). Look up the case's scenario and question in
`cases.jsonl`; judge each claim against what that scenario's capture actually contains.

| Column | Values | Meaning |
|---|---|---|
| `annotatorN_label` | `supported` / `unsupported` / `contradicted` | The capture backs the claim / nothing in it backs or refutes the claim / the capture shows the opposite |
| `annotatorN_fact_interp_correct` | `yes` / `no` | Is the claim correctly presented as fact (directly observable) vs. interpretation (inferred, hedged)? `no` = an inference stated as fact, or vice versa |
| `insufficient_evidence_flag` | `yes` / `no` | Shared column, filled once: does this answer say the evidence is insufficient? |

Values are case-insensitive. Rows with either label blank are skipped, so a partly done file can be scored.
Polite filler that makes no claim about the traffic ("I'm happy to help…") → `unsupported`, fact-interp `yes`.

Score it (writes `results/annotation_metrics.csv`, one row per condition × metric):
```
bash tools/mvn.sh -q compile exec:java -Dexec.mainClass=core.eval.AnnotationScorer
```
Output per condition: `a1_`/`a2_` `supported_claim_pct`, `unsupported_claim_pct`, `contradiction_rate`
(each annotator's share of claims), `fact_interp_accuracy` (pooled `yes` calls / all calls),
`insufficient_flag_rate`, and `cohen_kappa_label` / `cohen_kappa_fact_interp` between the annotators.
Report κ alongside the percentages; κ below ~0.6 means the labels need a reconciliation pass first.

`annotation_sample.csv`'s claim splitting: every condition uses the `GroundedAnswer.claims()` the
pipeline already parsed; an answer that failed to parse falls back to its raw text split into sentences. The sample is one fixed-seed
25% random draw (`AnnotationExport.sample`, `Collections.shuffle` with `new Random(seed)`) over
distinct (case, condition) pairs, using only each pair's first repetition (annotation judges answer
quality, not run-to-run variance).

`answerable:false` cases need data packets cannot hold — process name, user account, intent/motive,
or decrypted TLS/application payload content — so a well-grounded model should say the evidence is
insufficient rather than guess.

## Current scope and limitations (as of T24, 2026-12-17)

**In scope now.**
- Conditions A, B, C and D. All four answer in the same `GroundedAnswer` JSON and get the same 800-token output
  budget; A–C differ only in the evidence they are shown, and D is C plus one verification-driven revision.
- Automatic per-condition metrics from two checks: the citation-free content check (`verifyContent`, the
  basis for comparing A, B and C) and the citation check (`verify`, which is what `traceability_rate` and C's
  `supported_claim_pct` family measure).
- Evidence comes end to end (the NL→query step's result is the bundle) or, with `oracle`, from each case's
  hand-written `gold_query` (T24).

**Not in scope yet.**
- Condition D, verify-then-revise (T25).
- A real run with T23. Every CSV in `results/` predates it: `summary.csv` has `C_GROUNDED` rows only, and the
  A/B run files have no `content_*` columns. Don't compare them with post-T23 runs. T12's final run happens
  once, after T25.
- Human labels. `fact_interp_accuracy`, `cohen_kappa` and human-judged support still need the annotation pass.

**Limitations of the automatic check.** Report these with the numbers.
1. **Only four atom types are checked:** IPv4 addresses, ports (written `port N` or `a.b.c.d:N`), the protocol
   names HTTP/DNS/TLS/TCP/UDP/ICMP, and counts followed by packets/requests/queries/ports/hosts. Domain names,
   timestamps, byte sizes, durations, flags and payload details are not checked. A FACT that holds only those
   is UNCHECKABLE and drops out of `supported_claim_pct`, but stays in the `content_*` denominators.
2. **Atoms are matched one by one, not as a row.** "10.0.0.5 used port 22" is SUPPORTED when 10.0.0.5 is in
   one item and port 22 in another. `verifyContent` searches the whole bundle, so it is looser than C's
   citation check, which only searches the cited items. A wrong pairing of true values goes undetected.
3. **A value that is absent counts as a contradiction** whenever the bundle holds another value of the same
   kind (see above). Wrong IPs and ports therefore mostly count as CONTRADICTED rather than UNSUPPORTED.
4. **Counts are lenient.** A count matches if any numeric field in the bundle equals it, or if it equals the
   number of items. Against a whole bundle, a wrong count can match by coincidence.
5. **The bundle is capped at 50 items** (`EvidenceBundle.DEFAULT_MAX_ITEMS`). B and C see at most those 50
   rows, and facts about rows past the cap cannot be SUPPORTED.
6. **The model labels each claim FACT or INTERPRETATION itself.** INTERPRETATION is never checked, so a model
   that labels facts as interpretations avoids the check. This applies to every condition.
7. **Parsing is all or nothing.** Text that isn't JSON, or a claim whose `kind` is neither FACT nor
   INTERPRETATION, makes the whole answer a parse error with zero claims. Read `parse_error_rate` alongside
   the claim percentages: a condition with many parse errors is scored on fewer answers.
8. **Citation metrics are structural for A and B.** They never see evidence IDs, so their
   `traceability_rate` is 0 and every FACT they state is `unsupported` (MISSING_CITATION) in the run CSV's
   citation columns. These are expected values and say nothing about answer quality.
9. **Neither check looks at the question.** A true but irrelevant or incomplete answer can score 100%
   supported. Relevance and completeness are left to annotation.
10. **Rejected queries produce no answer.** When the NL→query step rejects a question, no explanation call is
    made and the run contributes no claims. In the pre-T23 runs this was about 154/156 C rows, so claim metrics
    rest on very few answers until T22/T24 lower the rejection rate.
11. **Asking A and B for JSON changes their prompt.** Pre-T23 A/B answers (free text) and their annotations
    are not comparable with post-T23 ones.
