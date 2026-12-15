# Grounded answer evaluation — answer quality

`cases.jsonl` (52 items: 36 answerable / 16 unanswerable, across the 4 `ScenarioDatasets`
scenarios) drives `core.eval.GroundedAnswerEvaluator` over `core.llm.grounding.GroundedAnswerService`. Each
case is run under all three conditions (`A_UNGROUNDED`, `B_RAW_CONTEXT`, `C_GROUNDED`), 3x each at
temperature 0.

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
bash tools/mvn.sh compile
java -cp target/classes core.eval.GroundedAnswerEvaluator
```

Writes `eval/grounded-answer/results/<timestamp>-<model>-<condition>.csv` (one row per case x repetition,
per condition), `eval/grounded-answer/results/summary.csv` (one row per condition x metric), and
`eval/grounded-answer/results/annotation_sample.csv` (a fixed-seed 25% sample of (case, condition) answers,
split into claims, with blank columns for 2 human annotators).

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

**Only condition C (`C_GROUNDED`) produces automatic metrics.** `GroundedAnswerService` only
parses a structured `GroundedAnswer` (claims + citations + an insufficient-evidence list) for
condition C; A/B get free-text answers with no machine-checkable structure. So
`GroundedAnswerEvaluator.run()`'s summary only fills in `supported_claim_pct` / `unsupported_claim_pct` /
`contradiction_rate` / `traceability_rate` / `insufficient_recall` / `insufficient_precision` for
`C_GROUNDED` (computed from `ClaimVerifier`'s labels and from checking each claim's citations
against the `EvidenceBundle`). The same metrics for A/B, plus `fact_interp_accuracy` and
`cohen_kappa` for every condition, come only from the manual annotation pass over
`annotation_sample.csv` — fill in the two annotator columns there (see *Annotation guide* below),
then score it with `core.eval.AnnotationScorer`.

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

`annotation_sample.csv`'s claim splitting: condition C uses the `GroundedAnswer.claims()` the
pipeline already parsed; A/B split the raw answer text into sentences. The sample is one fixed-seed
25% random draw (`AnnotationExport.sample`, `Collections.shuffle` with `new Random(seed)`) over
distinct (case, condition) pairs, using only each pair's first repetition (annotation judges answer
quality, not run-to-run variance).

`answerable:false` cases need data packets cannot hold — process name, user account, intent/motive,
or decrypted TLS/application payload content — so a well-grounded model should say the evidence is
insufficient rather than guess.
