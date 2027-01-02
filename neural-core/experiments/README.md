# Experiment records

The experiment records that live beside the checkpoints: one section per experiment, with the cycle notes under their registry entry. Each record was written when its experiment finished, so the numbers in it are the ones measured then, not a later rerun.

## Contract intent retention v2

This host experiment adds a fitted routing policy to the [frozen v1 expert](../../docs/CONTRACT_INTENT_TRAINING.md). It leaves the network, the historical training report, and the production eligibility flag unchanged. The [Android routing integration](../../README.md) uses restricted second opinions from this experiment. A route proposal grants no access to tools.

### Reproduce

From the repository root with JDK 17, run `bash scripts/train_contract_intents.sh`. For a JVM with source and target compatibility only, use `bash scripts/train_contract_intents.sh --source-target-only`. The script checks the original exports, then writes the fitted dictionary to `build/contract-intents/retention-v2.tsv` and the comparisons to `build/contract-intents/retention-v2.txt`.

The 6,150-parameter network supplies a proposal. Training counts distinct scenario groups per normalized token on 2,270 training rows. A token must occur in at least three supported groups and identify a single domain. The resulting 314 tokens can corroborate a neural correction or flag a conflict. A correction still needs probability of at least 0.6 and margin above 0.15. Prior abstentions stay abstentions.

The English and Arabic topic and context files are hand-authored. Supported examples from training, development and calibration exclude ambiguous topic words. The remaining 124 topic cues help distinguish unsupported requests from weak expert rejections. Matching domain evidence takes precedence over an isolated topic cue. The strict rejection cutoff is 0.99. These scores do not establish calibrated probabilities. The exported table is 7,987 bytes with LF endings. This excludes JVM objects, the encoder and the network.

### Paired host results

Each cell gives v1 → v2. A loss means losing a supported answer that the original teacher got right. Errors count accepted wrong domains and accepted unsupported inputs. A missed supported answer can also be an abstention.

| Set | Supported correct | Unsupported refused | Accepted errors | Teacher losses |
|---|---:|---:|---:|---:|
| Observed regressions, 1,542 | 257 → 276 of 399 | 804 → 817 of 1,143 | 378 → 340 | 3 → 0 |
| Original authored test, 36 | 14 → 15 of 30 | 3 → 3 of 6 | 7 → 9 | 1 → 0 |
| Audit, 48 | 16 → 18 of 30 | 13 → 15 of 18 | 9 → 5 | 0 → 0 |
| Former holdout, 60 | 27 → 28 of 45 | 10 → 12 of 15 | 14 → 9 | 1 → 0 |
| Final boundary probe, 36 | 19 → 19 of 24 | 11 → 10 of 12 | 2 → 3 | 0 → 0 |

The first four sets informed design or debugging. In particular, the former holdout surfaced a conflict between documentation requests and calendar keywords. Only the final boundary probe was written after freezing the final decision logic. All new examples are authored and include parallel English, Arabic and mixed variants. The evaluator rejects normalized duplicate inputs and compares dense and sparse decisions. Related topics across sets remain possible.

**Keep this candidate experimental.** On the final probe the additional accepted error was in Arabic. The original 36-row set also has two more accepted errors. Further review needs independently labeled traffic or a separately reserved multilingual benchmark, plus Android memory and latency measurements. No real user messages were used.

## Inspection scope: opt-in shadow comparison

This host-only suite compares a committed Omni JVM gate with the experimental bilingual prompt/quotation scope filter. No changes to app packaging, model routing, prompts, scheduled jobs, telemetry, tool permissions, or execution. No network use by the suite, no customer content, and no auto-promotion. An experimental predicted inspection is not permission to inspect.

With Python 3.12, the pinned Python requirements, Java 21 or a compatible JDK, and full Git history available, run from the Omni checkout:
```sh
bash neural-core/experiments/inspection-shadow/run.sh
```
Use `--baseline <commit>` to compare a specific committed version (default HEAD); use `--output <new-or-empty-directory>` for synthetic diagnostics. By default outputs go to a fresh temporary directory. Training and pre-existing test fixtures are read from the frozen revision in evaluate.py. The regular app gate is rebuilt from the selected Git revision, never from an uncommitted worktree. Comparisons report each language, exact pairs, and false positives separately; a pair requires both requests to be classified correctly. Do not use `python -O` for the suite; overlap and subset checks use assertions.

The prior pinned baseline, last prototype, and new candidate scored 6/24, 8/24, and 14/24 exact on the new quotation suite, respectively, with 3, 4, and 0 false-positive suggestions. The proposed filter also removed two errors in the prior boundary suite. Two errors remain across older suites (one per suite). Small, authored examples; do not enable in production. Validate independently written multilingual cases and API 30 on-device costs before considering promotion. See MODEL_COVERAGE.md for non-inspection tracks.

## Local model candidate registry: December wrap-up

Host replays, not Android assets. Nothing here is discovered, loaded, or used by the app, and nothing executes tools. Run `bash neural-core/experiments/model-candidate-registry/verify.sh` with a JDK, Python, NumPy, SciPy and scikit-learn (and the original baseline git commit available). Use `bash neural-core/experiments/model-candidate-registry/verify.sh --check-inputs` to check the three archived checkpoints without training (Bash, Git, awk and sha256sum only). The default command first checks those same committed bytes, then rebuilds and checks the exact replay digests in a temporary directory. The rebuild does not evaluate the original checkpoint bytes directly. Device latency, memory, power, ASR and private account behaviors are not asserted.

| Family | Selected candidate or disposition | Evidence and release gap |
|---|---|---|
| Chat title | Cycle 17 candidate archived; keep current app head | Novel topic changes 6/12 vs 1/12; quote guard misses one true change |
| History taxonomy | Cycle 20 pointwise candidate archived; keep current app head | Correct switches 9/16 vs 3/16 without changing the 16 control decisions; synthetic coverage only |
| Read-only tool advice | Cycle 24 scoped composition archived; keep bundled advisor | Explicit ordered slates 12/12 vs 6/12 for splitting alone; indirect wording 0/4, dependent actions abstain |
| Memory search and answer admission | Retain current Android models | Cycle 15 compound extraction 0/8; high-ranking retrieval alone failed evidence verification |
| FAQ/knowledge and explanation, inspection, context retention | Retain incumbent routes, keep research separate | Candidate evidence insufficient for activation; inspection replay tracked independently in draft #466 |
| Wake word/ASR/TTS and external models | Leave unchanged | No authorized enrollment samples, device evidence, or trainable provider weights in this evaluation |

None of these changes alters refusal or authorization behavior. Training is paused after this wrap-up.

## Cycle 20: task-specific history-topic switch gate

Train two 8192-weight logistic classifiers on 184 synthetic matched pairs. Within a pair the old subject and proposed new subject are shared, but one message replaces the request and the other merely changes wording, quotes the new subject, or defers it. The pointwise arm trains on both messages. The contrast arm also trains on both signed feature differences. Both use 72 independent generated development pairs (distinct cue templates) to pick a safety-first threshold, before measuring on 16 hand-authored minimal-pair scenarios (10 Egyptian, six English), not used in fitting or calibration. Synthetic scope; previous issue repeated four times in the downstream replay to test retained trajectory.

| Metric | Frozen main | Always classify last | Pointwise | Contrast |
| --- | ---: | ---: | ---: | ---: |
| Gate correctly accepts actual switch, /16 | n/a | 16 | 10 | 10 |
| Gate falsely accepts hold, /16 | n/a | 16 | 0 | 0 |
| End-to-end switched to correct category, /16 | 3 | 14 | 9 | 9 |
| End-to-end correct no-switch category, /16 | 14 | 1 | 14 | 14 |
| Both resulting categories correct in a pair, /16 | 1 | 0 | 7 | 7 |

In isolation, the gate got 6/10 Egyptian and 4/6 English positive decisions, and accepted no hold. Zero observed errors is not a population safety guarantee. The underlying classifier still fails some examples and two incumbent hold categories are already wrong. Topic switch does not alter service tags; the harness asserts both candidate arms preserve rule-scoped tags on all cases. The pointwise arm is preferable to the contrast arm in this run: the extra objective changed neither decisions nor end-to-end results. FP64 and simulated INT8 agreed on 32/32 decisions for each arm. Each weight row is 8,192 coefficient bytes before scalars/runtime.

No changes to app code, permissions or user data. Host test only, based on exact Kotlin app's Java history model from pinned main 6c9e94e6a6a7ba996101c51cf11c6627713402b6; not an ARM benchmark. Keep the result as a candidate, and retest on broader, natural and multi-turn topic changes before promotion.

Run: `bash run-pair.sh && sha256sum -c cycle20.sha256` with Python/numpy/scipy/scikit-learn and JDK.

## Cycle 24: ordered read-only operation advice

Replay the packaged single-operation head at Omni main 6c9e94e6a6a7ba996101c51cf11c6627713402b6. Compare blind splitting at explicit sequencing phrases, guarded splitting with all recognized segments required, and guarded splitting with the frozen Cycle 22 INT8 student as fallback only when the packaged head abstains. No policy/UI changes; these are suggestions, never tool execution or a plan the app will execute. A strict mask keeps eligible read-only operation keys, and fixtures test withdrawing each expected operation independently.

| Cohort | Packaged single operation | Blind split | Scoped with packaged | Scoped plus frozen student |
| --- | ---: | ---: | ---: | ---: |
| 12 explicit ordered requests | 0 | 6 | 6 | 12 |
| 12 main non-requests/single-request controls | 6 | 7 | 9 | 9 |
| 8 dependency/reverse-order cases expected to defer | 0 | 0 | 8 | 8 |
| 4 newly written ordered requests | 0 | 4 | 4 | 4 |
| 4 newly written controls | 2 | 2 | 3 | 3 |
| 4 newly written dependency cases | 0 | 0 | 4 | 4 |

The single-head architecture can only return zero or one operation so the exact ordered-match score on two operations is zero by construction; this is not an estimate of Omni's full Agent Pipeline. Controlled examples intentionally include recognized connectors. All four additional natural connector variants such as `followed by` missed the ordered-list target. The scoped branch over-deferred four additional natural controls (expected NONE); it did not suggest those tools. Connections between outputs and later inputs are not supported, and a required URI or other value is not validated by this benchmark. Keep this experimental and broaden segment/scope tests before considering integration.

Run `bash run-step.sh && sha256sum -c step-repeat.sha256` using a JDK plus numpy and scikit-learn. Frozen adapter and predictions repeat byte-identically.

## Omni titles: learned correction detection with conservative replay

The detector is logistic regression over hashed character/word features, trained on 538 synthetic opening messages (662 candidate segments). A separate 102 generated dev messages with held-back cues selected the cutoff. The classifier proposes the user clause, never reads the assistant response, and does not revise title weights. The exact pinned Java title path from main 6c9e94e6a6a7ba996101c51cf11c6627713402b6 processes the chosen user text and original reply. No integration or repo changes. Plain Linux CPU; no phone measurements.

| Cohort | baseline | strict rules | learned | strict plus learned and quote guard |
| --- | ---: | ---: | ---: | ---: |
| New redirect wording /12 | 1 | 1 | 6 | 6 |
| New unchanged controls /12 | 12 | 12 | 12 | 12 |
| Prior vague or stale reply redirects /12 | 3 | 6 | 5 | 7 |
| Prior vague or stale reply unchanged /12 | 10 | 10 | 9 unguarded | 10 |
| Added redirects near quoted text /6 | 1 | 1 | 6 unguarded | 5 |
| Added unchanged near quoted text /6 | 5 | 5 | 5 | 5 |

Numbers count whether the title mentions the annotated topic; they are not a measure of polished title text. The guarded detector does not evaluate a sentence if it overlaps a quoted span. This fixed one old false redirection introduced by the unguarded model (case A16); the recall cost was one true redirection near a quote. The guarded deployment candidate is still incomplete. It should stay local until broader natural bilingual data support the desired safety and quality bar. It left 70 archived titles unchanged.

Weights: 4096 INT8 coefficients (4096 bytes without metadata/runtime). Inference simulates dequantized weights, not optimized INT8 ARM kernels. Guarded quantized vs FP64 focus selection matched every one of 166 cases (36+24+24+70+12). Both arms use exactly the same weights/checksum; only inference filtering changes. Second full run reproduced all reported rows. Prior examples are regression sets; the quote controls were specifically designed after seeing A16 and are a diagnostic rather than unbiased performance measurement.

Run `bash run-cycle17.sh` with Python, numpy, scikit-learn and a JDK, then `sha256sum -c cycle17.sha256`.

## Initial counterfactual trust result

Frozen base, four fitted selectors; selected tanh8/seed42 (186 parameters). This snapshot is explicitly ineligible for production.

On 1,462 previously observed held-out rows (399 supported, 1,063 refusals), accepted-correct=247, unsupported refused=678, earlier-correct losses=2. New negative-only public rows:27/40 Arabic and29/40 English refusals. These are no longer unseen after this evaluation.

Real training controls found592 counterfactual rows:553 use targets,39 keep targets. Strata:ar:keep20,ar:use281,en:keep19,en:use267,mixed:use5. **No mixed-language keep counterfactual was available.** Only four raw-expert rejections of a correct teacher were present across all training rows.

The next separately frozen rehearsal protocol addresses this training coverage gap. This snapshot's weights, report and losses remain archived; it cannot be described as a fresh positive/generalization success. Existing application, permissions, Room and finish authority remain unchanged.

## Context-dependent companion feedback

Train the actual Kotlin exploitation and gradient-sketch exploration networks with 512 explicit synthetic feedback events in each of eight runs. The two simulated profiles have opposite REST/PEEK preferences in four typing/working states. Actions are sampled uniformly and each label flips with probability 0.1. Evaluate at 0, 32, 128 and 512 updates on independently sampled positions and personality settings within the same four states. Random seeds are paired across profiles. This evaluates fitting a known feedback rule, not new situations, independent users or the complete UI action policy.

Compare the unmodified neural score, a context-specific empirical reward averaged with four neural pseudo-observations, and a counts-only control using the same four neutral pseudo-observations. The optional adapter uses sixteen integer counters. Counters are experimental and ephemeral. The CI artifact contains eight personal-memory-format neural checkpoints with synthetic replay histories and accuracy.csv. Each neural checkpoint is reloaded for exact score parity. No checkpoint is installed as a user default.
