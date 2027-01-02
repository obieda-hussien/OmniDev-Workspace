# Local model experiments

The record of the local decision specialists: the algorithm research, the offline training runs, the probes and risk audits, the refusal and rejection work, the support-retrieval experiments, and the validation on Android. The documents are in the order the plan gives, roughly the order the work happened in. Each was written at the time of its experiment; where a later document corrects an earlier one, the later one is the record. The eight experiment files that `neural-core-ci.yml` references stay as files and are linked from here rather than folded in.

## Algorithm research for Omni's lightweight decision specialists

Sources inspected on 2026-11-13. These are research candidates, not implemented
algorithms or reproduced performance results unless explicitly stated below.
Our actual [bilingual experiment](BILINGUAL_REFUSAL_TRAINING.md) remains separate.
The subsequent [independent domain-presence baseline](MULTI_INTENT_REFUSAL.md) is also
implemented and measured; it is not a reproduction of any algorithm in the table.

### Findings and boundaries

| Approach | Primary source | Useful property | Cost or evidence boundary for Omni |
| --- | --- | --- | --- |
| fastText | [Joulin et al., EACL 2017](https://aclanthology.org/E17-2068/), [author implementation](https://github.com/facebookresearch/fastText) | Compact text classification with learned representations and word n-gram features | Our fixed hashed character/word encoder is not fastText or a pretrained semantic encoder. Word-order/embedding ablations need retraining and explicit feature versions. No direct benchmark transfer. |
| ProtoNN / Bonsai | [Gupta et al., ICML 2017](https://proceedings.mlr.press/v70/gupta17a.html), [Microsoft EdgeML](https://github.com/microsoft/EdgeML) | Learned compressed prototypes or projected shallow trees designed for tiny runtimes | Strong candidates for a memory-bounded baseline. Simple centroid lookup is not a faithful ProtoNN implementation: the original jointly learns projection, prototypes and labels. |
| SetFit | [Tunstall et al., 2022](https://arxiv.org/abs/2209.11055), [author implementation](https://github.com/huggingface/setfit) | Contrastive fine-tuning of a pretrained sentence encoder, then a small classifier | Meaningful multilingual features require a suitable multilingual encoder. The small classifier head does not account for the encoder's weights, latency or memory. Teacher/distillation is a future experiment, not performed here. |
| SNGP | [Liu et al., NeurIPS 2020](https://proceedings.neurips.cc/paper/2020/hash/543e83748234f7cbab21aa0ade66565f-Abstract.html) | Distance-aware uncertainty via spectral normalization and a Gaussian-process output approximation | Addresses confident unknown inputs, but requires the actual representation/training changes and overhead measurement. A distance threshold alone is not SNGP or an OOD guarantee. |
| Energy-based OOD detection | [Liu et al., 2020](https://arxiv.org/abs/2010.03759) | Score or train the logit energy rather than trusting only normalized softmax | Relatively cheap scoring is worth an ablation, but our bounded hashed representation and shifted language data may still fail. Threshold selection must be separate from test evaluation. |
| Multi-cluster boundaries | [Xu et al., July 2026 preprint](https://arxiv.org/abs/2607.07974) | Reject outside local known-intent regions instead of forcing a closed-set label | Its MiniLM embedding and full router/expert pipeline must be counted; it is not evidence that an entire system fits in a few thousand parameters. Primary abstract was retrieved by search; the direct page fetch failed. Results have not been reproduced. |
| GLAD | [Duan et al., 2026](https://www.sciencedirect.com/science/article/pii/S0950705126006751) | Prototype graphs, contrastive objectives and selective model checking | The reported combination is a different system. The linked public code endpoint returned 404 when inspected, so implementation/reproducibility was not verified. No adoption or paper benchmark claim. |
| Selective semantic routing | [Sun and Sang, EMNLP 2026](https://aclanthology.org/2026.emnlp-industry.257/) | Retrieve candidate exemplars and escalate ambiguous inputs under a budget | Their comparisons explicitly show no single routing policy dominates all points. Cloud/model escalation must preserve provider abstraction, permissions and cost limits; it is optional, not a mandatory backend. |
| Conformal prediction | [Barber et al., 2022](https://arxiv.org/abs/2202.13415), [NLP survey](https://doi.org/10.1162/tacl_a_00715) | Explicit prediction sets/coverage under stated assumptions | Standard coverage requires exchangeability and appropriate calibration separation. It is not a blanket guarantee against arbitrary unknown topics or domain shift. Current synthetic/grouped data do not establish those assumptions. |

Jev's [official introduction](https://typesafe.ai/blog/introducing-system-one-models-and-jev)
describes typed probabilistic outputs and Reinforcement Learning for Calibrated Decisions.
That interface is a useful design reference. The announcement is not a complete
reproducible local weight/training specification. Our supervised heads, temperature
selection and refusal cascade are not Jev, RLCD or equivalent frontier intelligence.

### Engineering decision

The current experiment found that expanding training and hidden width alone can hurt
development generalization. Retaining an immutable best development snapshot is now
implemented without changing the old trainer path. The original domain head stays
frozen. A two-head refusal cascade is evaluated explicitly as a follow-up on observed
regressions, not as an independent test or any algorithm above.

The next comparison should isolate the representation bottleneck: a compact word
n-gram baseline and a properly bounded prototype/distance baseline, followed by a
multilingual contrastive teacher/distillation experiment only if its complete encoder
cost and data provenance are acceptable. This ordering is an engineering inference
from our local failures and the cited methods, not a proven optimum.

Each new family needs an unchanged independent test protocol, source/license records,
Arabic/mixed accepted-correctness and false-refusal measurements, unknown-topic tests,
and host/ART/physical-device timing and memory evidence. No learned score authorizes a
tool, changes a flavor's permissions, or replaces P0/P2/P5/P6. No speculative algorithm
is enabled in the production APK.

## Offline decision training (experimental)

This is a narrow numerical decision specialist, not a reproduction of Jev's model or RLCD training.
It does not understand arbitrary natural-language questions. The caller supplies an ordered feature
schema and a fixed label contract. Text feature extraction and a representative labelled corpus are
still required before claiming Arabic/English tool-routing quality.

`TinyDecisionModel` wraps immutable TinyNeuralRuntime logits with stable softmax, temperature,
caller-defined choice labels and explicit abstention on low probability, small margins or ties.
Probability is a model estimate, not verified correctness, permission or an out-of-distribution detector.
It never executes a tool or creates evidence. The module remains outside the APK.

`OfflineDecisionTrainer` is desktop-only code under `neural-core/training`, excluded from the library
and Android dependency. It supports a linear softmax baseline and a one-hidden-layer tanh network,
supervised cross-entropy, seeded SGD and L2 regularization. Training inputs must be finite normalized
vectors, with explicit limits on examples, dimensions, classes, hidden units and epochs. No external
ML dependency, network calls, credentials or private user conversations are involved.

The fitted rich-text experiment permits up to 1,024 input dimensions with a separate
20,000-trained-parameter cap. All original <=256-dimensional shapes remain supported;
the inference runtime's 100,000-parameter cap is unchanged. Wider linear binary heads
can export an immutable calibrated log-odds layer for fused inference.

Use scenario/group identifiers to keep paraphrases together. Call `requireDisjointGroups` on train,
development, calibration and holdout before fitting. Select architecture on development only, fit
temperature on separate calibration data, and inspect holdout only after both choices are fixed.
Calibration rejects groups seen during training. These mechanisms cannot detect incorrectly assigned
group identifiers or a developer manually tuning against holdout results.

`Model.runtime()` exports immutable learned parameters. `javaSource(temperature)` emits a Java 8
checkpoint class with its temperature; the training check compiles and reloads that class and checks
prediction parity. Binary log-odds exports support the existing six-feature NeuralToolRanker and
five-feature NeuralEvidenceReranker shapes. Real data must use those exact feature meanings and order;
shape compatibility alone is not evidence of ranking quality.
Exported arrays use helper methods with at most 256 assignments, keeping JVM methods bounded.
The export/reload check also covers the original maximum-width trainer fixture (256 inputs, 64 hidden units,
32 classes; 18,528 parameters), independently of the small learning fixture.

Run `bash scripts/test_neural_training.sh` with a full JDK. It trains both architectures using a fixed
synthetic numerical fixture and prints split sizes, development log loss, selected architecture,
heldout log loss and FP32 weight bytes. Outputs are temporary and are removed afterward; no fixture
checkpoint is bundled for production. `--source-target-only` is an explicit local fallback for images
missing Java release signatures; CI always uses `--release 8` and Gradle JUnit tests.

The fixture proves training, split guards, portable export and scorer interoperability. It is not an
Omni accuracy benchmark, a device latency/memory measurement, or a comparison against Jev. Weight bytes
exclude the JVM, arrays, activations, features and application memory. No model is enabled automatically.
Before application integration: curate independently labelled real tasks, evaluate ranking/abstention
and calibration against deterministic baselines, test API 30 on hardware, then use shadow-only rollout.

The separate [bilingual text experiment](TEXT_INTENT_EXPERIMENT.md) now exercises a bounded text encoder,
an authored multilingual corpus, a centroid comparison and text-checkpoint parity. Its results do not
authorize production integration.

### Public bilingual follow-up

See [PUBLIC_BILINGUAL_TRAINING.md](PUBLIC_BILINGUAL_TRAINING.md) for 2,240 pinned public Arabic/English utterances, conservative refusal training and a separate six-class classifier. The latter improves selective performance but fails development preservation and regresses older correct cases; it is explicitly not eligible for production.

### Bounded residual follow-up

See [BOUNDED_RESIDUAL_TRAINING.md](BOUNDED_RESIDUAL_TRAINING.md) for the six-fit teacher-anchored experiment. Its selected gain is zero and no quality improvement is claimed. The isolated test APK adds 859 selected/forced-active numerical probes; this does not activate the adapter in the app.

### Utility-aware expert follow-up

See [UTILITY_AWARE_EXPERT_TRAINING.md](UTILITY_AWARE_EXPERT_TRAINING.md) for mini-batch AdamW, correct-teacher distillation, domain-specific selection and training rehearsal. V2 improves measured outcomes but loses three earlier correct cases and remains ineligible for production. The standalone test APK adds 995 utility probes without changing normal APK dependencies.

## Local structured decision probe

Status: experimental, opt-in, diagnostic only. This is not part of the production AUTO router.

### Why this uses the existing local engine

Workspace already has a GGUF loader and a JNI inference path through `llama.cpp`, plus the deterministic `IntentClassifier` and the bounded local `ModeDecisionModel`. The probe reuses a user-selected model that is already loaded; it does not download or bundle a model, add MediaPipe, or start inference during normal chat.

Jev is a hosted TypeSafe decision API, not downloadable on-device weights. It can inspire a typed decision contract, but a locally prompted LLM is not the same model or an equivalent accuracy guarantee:
- TypeSafe API access: https://systemonemodels.org/guides/how-to-get-jev-access/
- SmolLM2-135M-Instruct model card: https://huggingface.co/HuggingFaceTB/SmolLM2-135M-Instruct
- MediaPipe mobile deployment and model packaging: https://ai.google.dev/gemma/docs/integrations/mobile and https://ai.google.dev/gemma/docs/conversions/hf-to-mediapipe-task
- XGrammar constrained decoding: https://github.com/mlc-ai/xgrammar

MediaPipe LLM Inference uses compatible LiteRT/Task Bundle assets; an arbitrary GGUF file is not a drop-in `model.bin` for that API. Since Workspace already uses GGUF via llama.cpp, adding a second mobile inference stack is deferred until benchmarks demonstrate a concrete advantage.

### What the probe measures

For one manually entered request, it compares:
1. Omni's existing local heuristic mode.
2. A candidate from the already-loaded GGUF model.
3. Strict JSON validity, model file size, available system RAM before the call, process PSS before/peak/delta, and elapsed time.

Accepted output must be one JSON object with exactly these keys:
- `schema_version`: integer `1`
- `mode`: `CHAT`, `AGENT`, or `SWARM`
- `needs_code`, `needs_device`, `needs_research`, `parallelizable`: JSON booleans
- `reason`: non-empty string, at most 160 characters

Stringified booleans/numbers, unknown keys, duplicate object keys, nested objects in scalar fields, surrounding prose, malformed JSON, and oversized reasons are rejected. A prompt and temperature of zero do **not** guarantee valid JSON or a semantically correct decision; invalid output is discarded rather than repaired heuristically.

### Safety and resource limits

The current probe rejects before inference if:
- The input exceeds 2,048 characters or the stricter context-derived character budget.
- The active GGUF context size or model file size is unknown.
- The active context cannot fit the reserved fixed prompt, the minimum 48-token output budget, and at least one input character.
- The selected model file exceeds 400 MiB.
- Available system RAM is below 384 MiB.
- Current process PSS is already at or above 400 MiB.


The probe reads the active native context size from the engine. It reserves 320 tokens for fixed instructions and chooses an output budget between 48 and 96 tokens, capped by the context size. A context-derived character ceiling is used as an early preflight. Before inference, the exact prompt is also passed through the model's native llama.cpp tokenizer with the same special-token flags as generation; if the tokenizer is unavailable or prompt tokens plus the reserved output budget exceed the context, inference is skipped and the request is rejected. This relies on the same tokenizer as generation rather than treating character count as a token-count guarantee.

During inference it asks for at most 96 new tokens, times out the collection after 15 seconds, and samples process PSS every 100 ms. If a sample reaches 400 MiB, cancellation is requested and the candidate is discarded.

**These are safeguards, not a hard memory guarantee.** PSS sampling can miss a brief spike between samples, and JNI generation shutdown depends on the native loop responding to its stop signal. An inference already in native code can take time to return during cancellation. The model's file size is also not its runtime RAM footprint: the mapped weights, KV cache, working buffers and the rest of the Android app all contribute. Do not claim a 400 MiB runtime ceiling until device measurements substantiate it.

The input, raw model output and reason are not persisted or logged by the probe. The candidate is diagnostic-only: it cannot call tools, grant permissions, approve actions, or override production routing. It is not consulted by AUTO.

### Evaluation plan before any routing integration

Use the intended device (initial target: Infinix X689 / Android 11 / Helio G85) and a fixed held-out dataset with Arabic, English and code-switched requests. Include clear chat, single-step execution, multi-domain independent work, ambiguous requests, prompt-injection strings, and requests requiring device/research/code capabilities.

Report separately:
- Strict-schema acceptance rate (not semantic accuracy).
- Agreement with the baseline router and adjudicated intent accuracy.
- False SWARM rate and missed independent-work rate.
- Median/p95 latency, tokens generated, peak PSS, and failures/OOM/cancellation.
- Cold model load cost separately from warm inference.

Do not promote the model into production AUTO merely because it emits valid JSON or agrees with the heuristic. Require a meaningful held-out accuracy gain without unacceptable latency/memory regressions, and preserve user-controlled mode switching and all existing permission/tool gates.

## Frozen-model decision risk audit

Starting main: `117f0c720d7685f3f1d1edbfe12c0556705c7a80`. This is evaluation infrastructure,
not an improved checkpoint or production activation. The original encoder, corpus, parameters,
temperature and 0.60/0.15 thresholds are unchanged. The runner loads the compiled checkpoint from
the existing text training/export check; challenge rows never enter fitting or threshold selection.

The new 25-row Arabic/English/mixed challenge fixture is hand-authored, not an independently annotated
production benchmark. Ten rows combine domains or omit a specific objective, ten request topics outside
the five narrow training domains, and five are known-domain positive controls. The declared single-choice
evaluation contract requires abstention on the first twenty. This does not imply that Omni itself cannot
handle those tasks: a broader agent could clarify, decompose or route them. A domain prediction is never
execution authorization. Negation/action-consent detection is not claimed by this domain classifier.

`DecisionRiskMetrics` accumulates at most one million observations without retaining texts or predictions.
It reports coverage, accepted errors, selective error and required/refused abstention counts. Known-class
top-label ECE uses ten equal-width probability bins and includes known rows even when refused. Ambiguous
and out-of-scope rows have no correct class probability, so they do not enter ECE or known-class accuracy.
An accepted choice on a required-abstention row counts as an error. Zero coverage has undefined selective
error (`null`), not a perfect accuracy score. These are descriptive fixture metrics, not safety guarantees.

The runner rejects duplicate IDs, normalized text repeated within the challenge or original corpus,
unknown labels/languages/kinds, mismatched expectations and missing groups before predicting or printing
results. Reports include challenge SHA-256 and always set `production_eligible:false`. Existing scripts
exercise the actual runner's rejection paths and retain all earlier training/export regressions.

Observed locally with the frozen checkpoint: all five positive controls were correct, but only 2/20
required abstentions occurred. Nine ambiguous and nine out-of-scope rows were accepted. Across all 25 rows,
23 choices were accepted and 18 violated the evaluation contract (selective error 18/23). Known-row ECE
was about 0.016 on just five easy controls; that low number did not establish OOD safety. Neither this
small fixture nor the earlier 27/30 result supports production deployment or a comparison against Jev.

Run `bash scripts/test_neural_training.sh` (or the documented local source/target-only fallback).
Do not tune against these now-observed challenges and call them unseen evaluation. Future work requires
independently reviewed training/development/calibration material, a new sealed test set, measured OOD
abstention and hardware evaluation. This change does not touch APK dependencies, flavor permissions,
P0/P2/P5/P6, provider routing, model weights or any tool execution path.

## Bilingual text intent experiment

Started from main `2415a4a36d1b756235b39d9a1811157da93667a0`. This adds an actual text-to-features-to-trained-choice
path to the isolated neural module. It remains outside the APK and does not select or execute tools, grant
permissions, reconcile effects, or verify completion. It is not a Jev replica or a general language model.

`BilingualTextEncoder` uses 256 signed FNV-hashed word/character n-gram features, log counts and L2 normalization.
Normalization is locale-independent and handles Arabic diacritics, tatweel and common alef/ya variants. Inputs
over 2,048 UTF-16 characters, including NFKC expansion, are rejected instead of silently truncated. This is
lexical representation, with hash collisions and no pretrained semantic knowledge. `TextIntentModel` binds
the feature version and input shape, and forces abstention on text without lexical features.

The versioned TSV contains 120 hand-authored fixtures, not collected user tasks or independently annotated
production data. Five broad domains are repository, build, device, knowledge and chat. Each scenario has Arabic,
English and mixed-language paraphrases in the same split. Split sizes are 60 train / 15 development / 15 calibration /
30 holdout. A group cannot cross splits or labels; duplicate normalized texts and missing split classes are rejected.
The corpus hash is included in each evaluation. Group IDs cannot prove that an author avoided all semantic overlap.

The fixed experiment compares linear softmax and a 16-hidden-unit tanh network on development NLL, chooses
temperature on calibration, then measures holdout once the choices are fixed. The comparison baseline is a
nearest class centroid learned only from training with the same lexical features. It is not the production P4
tool selector. Probability/margin thresholds are fixed at 0.60/0.15 before evaluation. Reports include counts,
accuracy, macro F1, NLL, multiclass Brier score and accepted/correct counts, separately for each language.

The initial local run selected MLP16 (4,197 parameters, temperature 0.75). Both it and the centroid baseline
classified 27/30 holdout examples correctly. The network accepted 28 predictions, including three errors.
Thus there is **no demonstrated accuracy gain over this baseline**, and confidence did not eliminate mistakes.
These small authored-fixture results do not establish real-world accuracy, robustness to ambiguous or unrelated
requests, performance on Egyptian dialect generally, or latency/memory on a phone. No promotion is authorized by
the report. Evaluation prints `production_eligible:false` unconditionally.

Run `bash scripts/test_neural_training.sh` on a full JDK (the documented source/target-only fallback is available
locally). This trains and exports both numerical and text experiments, compiles the generated checkpoints,
verifies exact prediction/schema/calibration reload parity, and exercises actual corpus rejection paths.
The temporary text checkpoint includes its encoder version, label order and temperature. No fixture weights
are bundled in production. Repeating the fixed run for parity is not model tuning.

Freeze this corpus and model configuration as a development regression fixture now that its results are known.
Future quality claims require a separate independently reviewed corpus and a fresh evaluation set kept out of
feature/hyperparameter decisions, including ambiguity, out-of-domain, negation and mixed-task challenges.
Only demonstrated improvements over deterministic baselines and real API 30 hardware measurements can justify
a shadow adapter in the app. P0/P2/P5/P6 and flavor authorization remain final authorities.

The [frozen-model risk audit](DECISION_RISK_EVALUATION.md) adds separate ambiguity/out-of-scope
challenges and selective-error/calibration metrics. Its observed failures reinforce the deployment block.

## Independent domain-presence follow-up

The [binary-refusal experiment](BILINGUAL_REFUSAL_TRAINING.md) exposed weak rejection
of cross-domain requests. This follow-up trains explicit independent domain-presence
labels rather than collapsing every multi-domain request into one heterogeneous reject
class. It uses the same already-observed corpus; **all evaluation results are regressions,
not independent confirmation**. The [fixed protocol](../neural-core/fixtures/bilingual-refusal/multi-intent-protocol.json)
and [actual exported weights/report](../neural-core/checkpoints/multi-intent-v1/) are retained.

Each of five domains has a binary linear absent/present head. Known rows activate one
domain; composed cross-domain rows activate both verified parent domains; unsupported
and vague rows activate none. Parents, scenario groups, source partitions and normalized
duplicate guards remain unchanged. No old challenge enters fitting.

For each head, two seeds use the existing early-stopped trainer, balanced by target and
language. Development macro NLL chooses the seed/best epoch. Calibration macro NLL
chooses its temperature. A shared threshold and either multi-domain-only refusal or
unique-matching-domain refusal are selected **only on development**, under the same 5%
per-language extra-known-refusal budget. Ties prefer fewer known losses then the first
configuration. No numerical quality target is asserted on regression/test observations.

The five selected linear heads have 2,570 FP32 parameters total. Their selected epochs
are 20/5/5/10/5 in repository/build/device/knowledge/chat order, all seed 97; temperatures
are 1/0.5/0.75/2/0.5. Development chose threshold 0.75 and multi-domain-only refusal.
The complete original+prior-gate+presence system has 10,913 parameters. Head count is
fixed at five and additional parameters are capped at 10,000 in the adapter.

`MultiIntentRefusalModel` encodes once and reuses `GatedTextIntentModel`'s internal
feature path. It first respects every prior refusal, then may refuse a choice if
multiple domains are active. The optional stricter policy also refuses zero active
domains or a unique domain that disagrees with the prior proposal. Neither policy may
invent/rewrite a label, change the original probability distribution, authorize tools,
or upgrade a refusal. Returned probabilities belong to the original classifier; they
are not calibrated joint confidence for the presence detector. Arrays/heads are copied
or immutable, and malformed dimensions, budgets, temperatures and thresholds are rejected.

### Observed tradeoff: still not production eligible

| Observed group | Previous refusal gate | Presence adapter |
| --- | ---: | ---: |
| Cross-domain composed refusals | 28/120 | 58/120 |
| All regression required refusals | 62/160 | 92/160 |
| Regression accepted correct / known accepted | 85/90 | 80/85 |
| Regression accepted errors / accepted | 103/188 | 73/153 |
| Original authored accepted correct / accepted | 25/28 | 24/27 |
| Same-domain composed accepted correct | 30/30 | 26/30 |
| New-test required refusals | 72/92 | 72/92 |
| Held-out English topic refusals | 25/40 | 25/40 |
| Old challenge refusals | 3/20 | 4/20 |

Explicit domain presence rejects more mixed requests, but also rejects five additional
correct known regressions: one original and four same-domain compositions. Development
coverage constraints do not prevent that distribution shift. Unknown-topic rejection
does not improve. This candidate **must not be described as an unconditional accuracy
upgrade or silently enabled**. It remains outside the app dependency. Its trained
presence checkpoints are not included in the Android fixtures and this adapter's
behavior has not been exercised on ART; no ART/phone or latency claim is made for it.
The earlier binary cascade's separate ART checks do not establish this new adapter's
Android result. No P0/P2/P5/P6, tier permission, provider, Room or chat path changes.

### Reproduce

```bash
bash scripts/train_multi_intent.sh
## Recompile and check an existing local artifact directory without fitting the ten candidates again:
bash scripts/train_multi_intent.sh --verify-artifacts
```

The script exports five independent checkpoint classes and a versioned-order manifest,
compiles them, and checks their fitted typed decisions on all 1,551 rows. It also checks
metadata, exact dense/sparse parity and preservation of original labels, scores and
refusals. The same observations are checked again against the committed checkpoints.
JSON reports identify corpus/protocol/checkpoint hashes. The verifier rejects stale
metadata or changed source hashes. Unit tests cover multiple/zero/foreign domain votes,
prior refusal preservation, caller-array mutation and malformed/budgeted contracts.

Local source/target-8 fitting and compiled checks were run. Strict `--release 8`, JUnit
and application regressions for the revised PR remain CI work until observed passing.
This is an independent binary-head baseline, not ProtoNN, SetFit, SNGP, fastText, Jev
or a trained semantic language encoder. The [research review](NEURAL_ALGORITHM_RESEARCH.md)
records those separate candidates and their limits. The next experiment needs improved
representations and fresh reviewed bilingual data rather than tuning these now-observed
regression thresholds to make a better-looking report.

## Separate refusal gate experiment

Android parity and measurement harness: [standalone validation](NEURAL_ANDROID_VALIDATION.md).

Starting main: `b07e2e4aef20d3562df759245d27a4596e99cd82`. The previous joint six-class
model improved a narrow English subset but changed the original five-domain classifier,
reducing raw correctness on the old authored regression from 27/30 to 23/30. This new
experiment freezes that original domain head and trains only a binary refusal head.
Both remain outside the APK; production eligibility is always false.

`GatedTextIntentModel` encodes input once, runs the unchanged domain head, preserves its
existing refusals, and can only turn a choice into abstention. It never changes the
domain label or its probability distribution, grants authorization, or executes tools.
Empty lexical input always abstains. Binary output index 1 means refusal. Constructor
checks cover dimensions, encoder version, temperatures and refusal cutoff. The caller
must pair weights with the correct exported metadata; dimension checks cannot prove
semantic weight provenance.

The runner reuses the original/CLINC parsers without changing their behavior. Split and
normalized-text guards precede fitting. The binary head uses the same 260 unique training
rows as the prior experiment, balanced to 320 observations. Only training rows enter
fitting. Architecture choice uses development NLL, temperature uses calibration, and
cutoff uses development rows only: maximize unsupported-topic refusals with zero known
false refusals; on ties choose the highest cutoff from a fixed grid. That budget is a
development constraint, not a guarantee about future requests. Test rows do not select
any settings. Their results are explicitly labelled previously observed regressions.

The returned probability/margin belongs to the frozen domain head, not a combined
calibrated confidence or refusal posterior. Consumers must inspect the final status.

Local result: MLP16 refusal head, 4,146 parameters, temperature 1.5, cutoff 0.6. Domain
and refusal heads together have 8,343 parameters. Results at the unchanged base choice
thresholds (0.60 probability, 0.15 margin):

| Metric | Frozen original | Separate gate | Prior joint model |
| --- | ---: | ---: | ---: |
| Old authored raw correct | 27/30 | 27/30 | 23/30 |
| Old authored accepted correct | 25 | 25 | 23 |
| Old authored choices accepted | 28 | 28 | 30 |
| English known raw correct | 31/40 | 31/40 | 37/40 |
| English required refusals achieved | 18/40 | 34/40 | 37/40 |
| English accepted errors / accepted | 24/54 | 8/38 | 5/42 |
| Old challenge required refusals achieved | 2/20 | 3/20 | 7/20 |

Raw-domain retention is guaranteed by freezing the head, but useful accepted coverage is
not. The counters therefore separately expose known rows accepted and accepted correct
predictions. On this old authored set these also stayed unchanged. The prior joint model
still performs better on several English metrics, and ambiguous/OOD behavior remains
weak. This is a different tradeoff, not a universal improvement or a fresh benchmark.
The CLINC subset is English-only and its rejected topics also occur in training. No new
independent Arabic/mixed test data is introduced. Existing source/license/provenance
notices remain in `neural-core/fixtures/clinc-subset`.

The full-text host benchmark compares three paths using identical frozen domain weights
and sparse-input inference: the original single head, a naive two-encoder gate, and
shared encoding. It includes normalization, encoding, inference and score consumption,
rotates measurement order, and reports median batch means after warmup. Local medians
were about 14–15 microseconds single-head, 29–33 naive dual-head, and 17–18.5 shared gate.
Thus sharing reduces duplicate encoding cost; the gated pipeline is still slower than
the original single head. Timings vary with the shared host/JIT. They are not phone
measurements, single-call percentile latency, app/provider latency or heap measurements.
No speed threshold is asserted in CI.

The existing training script trains, exports, compiles and reloads the refusal checkpoint
with its encoder version, binary label order, temperature and cutoff, checks every corpus
row for checkpoint parity, and verifies frozen domain distributions remain bit-identical.
New JUnit tests cover the refusal-only property, random head combinations, empty input,
unchanged choices and malformed contracts. Existing tests remain intact. Full Android CI
runs asynchronously; a pending check is not reported as passed and merge remains gated.

Before any app integration: independently reviewed bilingual data, a fresh test set kept
out of model decisions, ambiguity/unknown-topic validation, accepted-coverage requirements
and actual API 30 hardware measurements are still required. P0/P2/P5/P6 and tier-specific
authorization remain authoritative. This experiment does not change those paths.

## Explicit rejection training and optional sparse inference

Starting main: `71d1c6b01c3cc4f490bd4789be6adda5cd790417`. The earlier model had no learned
rejection class. This experiment adds `__reject__`, 360 attributed English utterances
from a pinned CLINC150 revision, and class-balanced training. See the subset's NOTICE,
LICENSE and provenance manifest. Its remapped eight-intent subset is not a CLINC150
benchmark score. Domain mappings are ours; the text and upstream annotations are external.

Training uses the original 60 authored examples plus 200 external train examples, balanced
by deterministic within-class repetition to 600 observations. Development and calibration
each use 15 authored and 40 upstream validation examples. All scenario IDs stay within
one split; duplicate normalized text is rejected. No test row or old challenge is used
for fitting, architecture choice, temperature or thresholds. Linear/MLP16 choice uses
development NLL; temperature uses calibration. Probability/margin thresholds remain
0.60/0.15. Configuration is frozen now that test results have been observed.

`RejectingTextIntentModel` converts a winning rejection label into ABSTAIN, preserving
the score distribution for auditing. `Decision.asAbstention()` can only refuse; it cannot
upgrade an abstention. Neither method invokes tools, grants permissions or verifies tasks.

Initial local result (MLP16, 4,214 parameters, temperature 0.50):

| Evaluation | Original model | Rejection-trained model |
| --- | ---: | ---: |
| External English known-label raw correct | 31/40 | 37/40 |
| External required refusals achieved | 18/40 | 37/40 |
| External accepted errors / accepted | 24/54 | 5/42 |
| External coverage | 54/80 | 42/80 |
| Old authored known-label raw correct | 27/30 | 23/30 |
| Old challenge required refusals achieved | 2/20 | 7/20 |

The external improvement comes with lower coverage and a regression on the old authored
test. It is not a general bilingual improvement or production acceptance. Old authored
holdout/challenges are known regressions, not fresh evidence. `production_eligible` stays
false. No APK dependency, active model, runtime authorization or P0/P2/P5/P6 path changes.

`TinyNeuralRuntime.withSparseInput()` is opt-in and shares immutable weights. It skips
zero-valued inputs only in the first layer when at least half the inputs are zero and
the width is at least 64. Other layers and dense inputs retain the original path.
Nonzero terms keep their original accumulation order; zero sums replay the dense loop
to preserve signed zero. Default inference remains dense. Tests cover raw float-bit
parity, activations, density fallback, multiple layers and invalid inputs; the experiment
also checks dense/sparse parity on every corpus row and compiled checkpoint parity.

The runner warms and interleaves both paths, then reports the median of 12 batches of
1,000 inferences using pre-encoded original training inputs. Local kernel batch medians
were approximately 4.4–4.5 microseconds dense versus 2.2 microseconds sparse. These are
shared-host observations, not phone results, single-call percentile latency, end-to-end
text timing, a fixed speedup guarantee, or heap measurements. Timing is not a CI assertion.

Run the existing `scripts/test_neural_training.sh` check. The new checkpoint is exported
temporarily with encoder version, label order and temperature, compiled and reloaded.
Future deployment requires fresh independent bilingual evaluation, regression repair,
OOD/ambiguity coverage and actual API 30 hardware latency/memory measurements. Do not
tune against the already-observed tests and report them as unseen generalization.

The [separate refusal gate](SEPARATE_REJECTION_GATE.md) explores freezing the original
domain head to avoid the joint model's domain-score regression. It retains explicit
accepted-coverage counters and includes whole-text timing, not just kernel timing.

## Recovering refused Omni support answers

v11 located 14 refused questions with a correct first reference in one authored set. v12 keeps this reference fixed and compares three ways to decide whether a first-stage refusal should answer. Explicit v10 vetoes stay final. The baseline and all comparisons use identical query IDs. The selected retrieval-only rule costs one score comparison; the alternative logistic rule uses six coefficients and one frozen query/reference score.

### Research decisions

- Selective question answering under domain shift evaluates how often a system can answer at a given accuracy. Its learned calibrator motivates combining evidence signals. Omni fits its small calibrator on first-stage refusals only. The authors studied out-of-domain calibration examples. This experiment only has authored Omni examples. [Kamath et al.](https://aclanthology.org/2020.acl-main.503/)
- SelectiveNet jointly learns selection and prediction. Freezing retrieval here allows a controlled comparison with its existing first choice and isolates changes in acceptance. [Geifman and El-Yaniv](https://proceedings.mlr.press/v97/geifman19a)
- SQuAD 2.0 uses plausible questions that a passage cannot answer. The six new topic groups each include a supported question and a related unsupported request in three languages. Translations share semantics, so 36 questions represent six topic groups. [Rajpurkar et al.](https://aclanthology.org/P18-2124/)
- MS MARCO MiniLM models score passage relevance. The English ranking benchmarks do not measure whether a bilingual Omni FAQ answers a user's specific question. v12 compares a retrieval score against the existing bilingual answerability score directly. [Model card](https://huggingface.co/cross-encoder/ms-marco-MiniLM-L6-v2)
- Learn then Test separates model fitting from statistical testing and accounts for multiple candidate policies. v12 selects both arm and threshold on DEV. Zero incremental errors there is a selection constraint. A statistical risk claim would require appropriate independent calibration data and testing. [Paper](https://arxiv.org/abs/2110.01052) and [reference code](https://github.com/aangelopoulos/ltt).

### Paired outcomes

Cells give additional correct / additional wrong answers over frozen v10. Historical totals include fitting and development rows. The new 36 were reserved before fitting.

| Recovery rule | Development 135 | Historical 2,016 | New 36 |
|---|---:|---:|---:|
| Retrieval threshold (selected) | 6 / 0 | 80 / 15 | 1 / 0 |
| Pair score | 0 / 0 | 0 / 0 | 0 / 0 |
| Logistic combination | 3 / 0 | 24 / 1 | 0 / 0 |

Seven of the selected rule's 15 new historical errors answer unsupported queries. Eight select a wrong reference for a supported question. The new cohort moves from 9 correct and 3 wrong to 10 correct and 3 wrong. On the previous v11 cohort, the same rule gains one correct and adds one wrong. The logistic alternative's historical trade-off merits independent evaluation. These findings do not justify enabling automatic recovery in the app. No new physical-device latency or memory measurements.

Reproduce with `bash scripts/train_topic_rerank.sh`. The script checks the v11 replay, refits the v12 coefficients and thresholds, and verifies the committed report, including error IDs and language breakdowns.

## Topic-held-out selective recovery

The v13 experiment compares training only on first-stage refusals with training on every first reference. Both arms use v12's six logistic coefficients and optimizer. The target is a first reference that actually answers the question. All arms decide only on refusals at inference. Inputs include the retrieval score, coverage, score gap and frozen answerability signal.

The 108 new questions span 18 topics. Each topic has a supported question and a closely related unsupported request in English, Egyptian Arabic and mixed language. Mixed examples substitute a product term into the Arabic wording. The split by topic (8/4/6) applies to the new selector. The upstream models already know these product topics. Source documents and existing labels were not independently reviewed. The result measures FAQ topic selection and acceptance; it is not a general tool-use benchmark.

| Policy | Added correct / wrong on DEV 24 | Prior 2,052 | Held-out 36 | Both sides correct on held-out pairs |
|---|---:|---:|---:|---:|
| Frozen v10 | 0 / 0 | 0 / 0 | 0 / 0 | 4 / 18 |
| v12 retrieval only | 1 / 0 | 81 / 15 | 4 / 1 | 7 / 18 |
| v12 logistic | 1 / 1 | 24 / 1 | 0 / 0 | 4 / 18 |
| v13 refused training | 1 / 0 | 0 / 0 | 0 / 0 | 4 / 18 |
| v13 all-hit training (selected) | 2 / 0 | 15 / 1 | 0 / 0 | 4 / 18 |

The selected arm fit 48 rows with 21 correct first references. Of the 28 eligible held-out refusals, 11 contained a correct first reference, including four Arabic and five mixed. All eleven remained refused. v12 retrieval recovered one Arabic and one mixed answer and two English answers, at the cost of one incorrect English answer. Final selected counts remain 6 correct and 2 wrong. No model promotion.

A secondary retrospective audit rotates the held-out topic over all 18 groups. Each fold refits both arms on 13 topics and selects its arm and threshold using four other topics. Across 108 out-of-fold decisions this recovered 6 correct and added 4 wrong, including 3 unsupported. The rotations share training data and are not 18 independent replications.

Run `bash scripts/train_topic_rerank.sh` to replay all prior gates, refit and compare the v13 checkpoint and reproduce all 2,160 policy decisions in Java. The Java check uses exported runtime features on the host. It does not measure inference latency on a phone.

### Lexical filtering follow-up (v14)

A separately reserved 36-question cohort tests whether answer recovery can use which words of a question occur in the proposed FAQ. Two numeric positives ask for the documented WhatsApp bridge port and the history engine's maximum number of short user inputs. Their unsupported partners ask for a second parallel-account port and a per-message character limit. These pairs exercise reliance on the requested fact, including its unit. This is a small authored stress test.

Two supervised filters train on 450 existing contrast examples from 19 topics. Four distinct topics (114 examples) govern threshold and arm selection. Six other topics supply the 36 new questions. Older test examples were explicitly repurposed for fitting; the historical aggregate is descriptive. The contrast labels stay with their translations. Neither the six-feature numeric model nor the 2,054-coefficient lexical model changes the retrieval rank. The lexical model shares weights for signed hashed words and character trigrams, with different keys for words present and absent in the bilingual FAQ.

All three arms recovered five correct answers and added zero errors on development. The preregistered simplicity tie-break selects the unfiltered retrieval rule.

| Stage | Incremental correct / wrong on prior 2,160 | Incremental correct / wrong on new 36 | Final correct / wrong on new 36 |
|---|---:|---:|---:|
| Unfiltered retrieval (selected) | 87 / 16 | 2 / 3 | 11 / 7 |
| Numeric filter | 83 / 9 | 1 / 1 | 10 / 5 |
| Numeric and lexical filter | 85 / 9 | 1 / 1 | 10 / 5 |

The extra lexical features offer no fresh-set gain over the numeric filter. Both recover one Arabic answer. Both still accept the unsupported mixed-language question about a per-message character limit. A different quantity (the number of messages) is documented for that same topic. The results support keeping these policies offline; they provide no evidence of a stronger deployed assistant. The replay script checks all fitted coefficients and metrics against the committed artifacts.

## Quantity evidence in local FAQ acceptance

The v15 experiment applies a deterministic Java veto to the frozen v14 selected policy. It recognizes a small vocabulary of quantitative requests in English, Egyptian Arabic and mixed wording. A recognized history-input limit or local bridge port requires a matching affirmative sentence in the proposed topic's canonical English FAQ answer. The result carries the article ID, verbatim sentence and captured value. Changed values are read from the source. Missing evidence, multiple matching sentences, an invalid port, recognized incompatible units and recognized scope changes cause abstention. PASS leaves the parent decision intact. Only SUPPORTED provides a witness. Decisions never upgrade a refusal.

This is a hand-written specialist for two FAQ facts. The experiment adds no learned parameters. The vocabulary does not cover arbitrary requests, scopes or paraphrases. A witness identifies a relevant sentence and value under these limited rules. It is not a general entailment score. A rewrite of a documented fact may require a new extraction pattern. Queries over 512 UTF-16 units abstain.

| Evaluated questions | Before correct / wrong | After correct / wrong | Wrong prevented | Correct lost |
|---|---:|---:|---:|---:|
| Previously observed 2,196 | 1,036 / 67 | 1,036 / 57 | 10 | 0 |
| New 36 | 7 / 4 | 7 / 0 | 4 | 0 |
| New English 12 | 2 / 2 | 2 / 0 | 2 | 0 |
| New Egyptian Arabic 12 | 2 / 0 | 2 / 0 | 0 | 0 |
| New mixed 12 | 3 / 2 | 3 / 0 | 2 | 0 |

The new examples are 12 authored groups with three related language variants. Their IDs and evaluation protocol were reserved before implementation. The rule author had access to the questions. This small targeted regression set does not provide a blind accuracy estimate.

Supplying the named reference directly isolates the check from retrieval. Of 15 supported requests, six quantitative requests returned source sentences and nine ordinary ones passed. Of 21 unsupported requests, 19 abstained. Two mixed questions about a hosted relay or a separate handset passed the rule, but the upstream model had already refused them. Reporting only the final zero wrong answers hides these misses. The full system still declined eight supported requests.

The host script replays the v14 baseline row by row and checks the decisions, original sentence text and captured values against committed fixtures. The API 30 instrumentation contract compares all 36 named-reference outcomes against the same goldens. Run the host experiment with `bash scripts/train_topic_rerank.sh`. The Android check runs in the neural-core CI emulator. No production activation or physical handset measurement is included.

## Fitted lexical representation and fused intent presence

This experiment builds on PR #253 at `905e1cc603024e0988c1c3bafdc38121833dafe2`.
It improves the observed retention/refusal tradeoff without changing the original
domain classifier. It is not a pretrained semantic encoder, fastText reproduction,
Jev equivalent or production promotion. Normal application dependencies, permissions,
Room, providers, chat paths and P0/P2/P5/P6 remain unchanged.

### Representation and training

`RichTextEncoder` combines the original 256 hash features with up to 768 explicit
word and adjacent-word-pair counts in a fixed 1,024-dimensional
vector. The hash and fitted-vocabulary branches are normalized separately with
`sqrt(0.5)` scale. When no fitted terms occur, that branch stays zero; the unchanged
hash backoff still covers the bounded full text. Words beyond length 64 break pair
adjacency and the fitted branch considers at most 256 words. All text retains the
existing 2,048-character bound and normalization. Vocabulary terms are immutable,
sorted and bounded; a SHA-256 of version, ordered terms and FP32 IDFs binds the
checkpoint to its actual fitted encoder rather than dimensions alone.

Only the 796 fitting rows from the frozen bilingual corpus enter vocabulary fitting.
Document frequency is counted per original scenario group, unioning its paraphrases.
Terms appearing in at least two groups are ranked by maximum domain-presence chi-square.
Up to 192 Arabic and 192 non-Arabic terms reserve space before filling to 768; ties
are lexical. IDF is `1 + log((groups + 1)/(DF + 1))`. Neither vocabulary, IDF nor feature
selection reads development, calibration, observed regressions or the reserved new test.
This is supervised lexical feature selection; it does not supply pretrained meaning.

Five binary domain-presence heads use the previous multilabel targets, two seeds per
head and the existing bounded early stopping. Architecture stays linear. Development
macro NLL chooses the seed/checkpoint; calibration chooses the temperature. Unlike the
previous 5% development coverage budget, every configuration losing even one prior
known development choice is rejected. A fixed threshold/policy grid maximizes refusal
recall only among feasible development configurations. Selection chose threshold 0.9,
multi-domain-only refusal. Development retention is a constraint, not a future guarantee.

The desktop example width limit rises to 1,024 with a 20,000-trained-parameter cap.
All previously valid <=256-dimensional shapes remain valid. The runtime's existing
100,000-parameter limit is unchanged. The smaller training cap bounds generated Java
checkpoint classes as widths grow. Legacy fitting update order, default encoder and
saved model contracts remain compatible and are checked by the original training suite.

### Fused execution and speed boundaries

Each calibrated binary linear classifier can be expressed as a difference of its
two logit weight rows. Concatenating five such rows gives one 1,024-by-5 sigmoid
layer: **5,125 FP32 parameters**, versus 10,250 for five separate two-output heads.
This reduces the presence-layer parameter count by half, not the full system size.
Together with the original domain/refusal heads it uses 13,468 weight parameters,
plus vocabulary/IDFs and object/storage overhead. This is not a measured peak-heap claim.

Normalization is shared, rich encoding is skipped when the prior already refuses,
and absent vocabulary slots skip `log1p(0)` and zero normalization divisions. Sparse
first-layer inference is opt-in through the existing immutable runtime. Checkpoint
arrays keep the existing chunked Java exporter; no Python/JNI is needed for inference.

FP32 fusion changes the numerical expression. Its maximum observed probability
difference from independent calibrated heads is below `2e-6`; all 1,665 old+additional
observations also retain identical typed fused/unfused decisions. This is observed
parity, not universal equivalence for every future input near a cutoff.

Host measurements include normalization, encoding, prior, refusal inference and score
consumption. Four modes rotate over eight warmed batches, each with 64 Arabic, 64 English
and 64 mixed fitting inputs. Raw batch means and medians are retained. One local run
measured about 56us fused versus 77us equivalent unfused, while the simpler prior was
38us and previous smaller presence adapter 43us. Thus fusion reduces this representation's
cost, but the richer path is still slower than the simpler baselines on that host.
No speed assertion, phone speed, individual-call percentile or app latency claim follows.

### Data and observed results

The prior 1,551 rows are already-observed regressions. Before fitting, 114 previously
unused English upstream test utterances were reserved from positions 20-29 of the
eight mapped CLINC intents and four already category-held-out topics. Exact old texts,
IDs and challenges are excluded before any scores are inspected. Six utterances were
excluded; 34 supported and 80 unsupported remain. Source revision/license, exclusions,
dataset/protocol hashes and deterministic import recipe are retained under
[`fixtures/rich-text`](../neural-core/fixtures/rich-text/NOTICE.md). The source is public
English CLINC, not new Arabic data or the standard CLINC150 benchmark.

| Observed metric | Prior refusal gate | Previous presence | Rich fused |
| --- | ---: | ---: | ---: |
| Cross-domain composed refusals | 28/120 | 58/120 | 44/120 |
| Regression known choices retained | 90 | 85 | 90 |
| Regression accepted correct | 85 | 80 | 85 |
| Regression accepted errors / accepted | 103/188 | 73/153 | 87/172 |
| Original authored accepted correct / accepted | 25/28 | 24/27 | 25/28 |
| Same-domain composed accepted correct | 30/30 | 26/30 | 30/30 |
| Additional English accepted correct / known choices | 25/28 | 24/27 | 25/28 |
| Additional English required refusals | 49/80 | 49/80 | 49/80 |
| Prior topic-held-out English refusals | 25/40 | 25/40 | 25/40 |

The rich model rejects 16 additional composed negatives over the prior while restoring
the five correct known cases lost by the previous presence model. It rejects fewer
mixed requests than that more aggressive model. It retains all observed prior known
choices/correctness in these groups; that is not a general false-refusal guarantee.
Unknown-topic performance and old ambiguity challenges do not improve. The additional
English set gives no improvement over the prior and cannot support Arabic accuracy.
Synthetic composition templates still limit generalization. The fixed extra English
set was first evaluated after export; subsequent unchanged-model reproduction is not
another independent test. **Production eligibility remains false.**

### Reproduction and verification

```bash
python3 scripts/prepare_fresh_intent_eval.py --verify
python3 scripts/test_rich_text_data.py
bash scripts/train_rich_text.sh
## Compile/check existing local artifacts without fitting again:
bash scripts/train_rich_text.sh --verify-artifacts
```

The script compiles actual training/runtime classes, fits ten candidates, exports model
and vocabulary, and verifies metadata, numeric scores and decisions against in-memory
observations on all 1,665 inputs. It compares the committed checkpoints as well. Source,
protocol and corpus hashes identify artifacts; paired-vocabulary mismatches are rejected.
New tests cover order-sensitive features, unchanged hash backoff, bounds, copied arrays,
foreign vocabulary pairing, prior refusal preservation and wider-training/fusion limits.
The reserved-test guards reject leaked texts/IDs, changed remappings and upstream train IDs.

The standalone test APK includes these committed checkpoints only in androidTest. Its
139 public regressions gain rich feature hashes, sigmoid-score tolerance checks,
typed decisions and exact dense/sparse checks. Six rotated Android timing modes include
rich dense/sparse paths. Runner report freshness and cleanup protections stay intact.
The Android job must actually pass before claiming ART verification of this revision.
The full app still does not depend on neural-core or these checkpoints. No physical
Android device, memory or battery benchmark has been performed.

Local source/target-8 fitting/export/reload and legacy checks were run; that fallback
is not strict Java-8 API or Android compilation. CI separately runs strict release-8
and JUnit checks, rich retraining, standalone API 30 validation and normal app checks.
Pending CI is not reported as passed. Further work needs reviewed bilingual evaluation,
stronger representations/unknown-topic rejection and physical-device measurements.

## Pairwise documentation support training

### Measured result and release boundary

Four real fits replace independent pair classification with a query-balanced ranking objective. The selected **experimental candidate** is a 13-parameter linear head (52 raw FP32 weight bytes), compared with v1's 113-parameter head. The complete retriever still includes the fixed FAQ corpus, lexical index, feature/cache structures and objects. Weight bytes are not whole-application memory or evidence of phone speed.

On 117 newly authored wordings, the raw candidate accepts 33 correctly labelled references and three wrong ones, versus v1 raw's 23 correct and four wrong. It improves raw top-1 from 49/87 to 52/87, but the lexical control still reaches 55/87. The proposed guarded candidate also introduces two wrong acceptances versus the frozen v1 guard's zero. It is therefore **not promoted**. The exported default create method deliberately retains the prior v1 guard; candidate weights require explicitly named experimental constructors. Production eligibility stays false.

No application runtime, permission, provider, Room schema, P0/P2/P5/P6 authority or existing intent-routing checkpoint changes in this experiment. The earlier history title/recovery review fixes are handled separately in PR261. The new learned weights remain outside the normal APK.

### Data and evaluation ownership

The same 58 reviewed English/Arabic FAQ documents are used. Training, development and calibration retain the original 114/36/36 v1 query partitions. The observed 48-question v1 test remains a regression set and never enters fitting, selection or calibration.

A separate 117-row challenge was committed before the first pairwise fit: one English/Arabic/mixed wording for each of 29 topics, plus ten unsupported families with three translations each. That is 87 supported and 30 unsupported questions. Validation pins the file hash, rejects normalized overlaps with all v1 questions and canonical FAQ questions, verifies language/topic coverage, groups translations and rejects false independent-label/readiness claims.

This is a new authored-wording challenge against a fixed, fully searchable corpus. It includes previously trained topics; it is **not semantic OOD, unseen-document evaluation, independently reviewed labels or user traffic**. Its first scores were produced after candidate weights and calibrated policies were exported. Subsequent runs reproduced those fixed results; the challenge is now observed and must not be reused as unseen evaluation.

Only reviewed documentation-derived query/reference pairs enter training. Source code, private chats, credentials, databases and logs do not. The provenance manifest hashes source files to bind implementation identity; it does not turn source code into training text.

### Objective and controlled comparison

The pairwise component follows the probabilistic ranking idea in [RankNet's original paper](https://www.microsoft.com/en-us/research/wp-content/uploads/2005/08/icml_ranking.pdf). This is a small adapted linear objective, not a reproduction of that paper's benchmarks or a claim of a modern semantic language model.

For each training query, correct-topic hits are compared with up to eight wrong-topic candidates from the existing lexical pool. The loss is .75 times the average pairwise logistic loss plus .25 times balanced binary relevance loss. Per-query normalization prevents long candidate lists from dominating. Unsupported training queries contribute negative relevance loss. No expected topic, query identity or split enters runtime features.

The 12 lexical input features remain frozen. A linear logit is initialized around a lexical anchor: coefficient zero is 5, other coefficients and bias zero. Two anchor penalties (.02/.1) and seeds42/97 produce exactly four fits. AdamW uses batch16 queries, learning rate .01, norm clipping5, decay .0001 on displacement from the anchor, maximum80 epochs and patience12.

Checkpoint selection uses development top-1, MRR and NLL with a per-language top-1 floor against the lexical control. Final model selection includes the zero-parameter lexical control, preferred when a learned candidate offers no ranking gain. Calibration alone chooses score/margin cutoffs using the existing accepted-correct minus three-times-accepted-wrong utility. The fresh challenge and old observed test are scored only after export.

| Anchor /seed | Selected epoch /epochs run | Development top-1 /24 | Development MRR |
|---|---:|---:|---:|
| .02 /42 | 5 /17 | 13 | .671843 |
| .02 /97, selected | 3 /15 | 13 | .675694 |
| .1 /42 | 27 /39 | 12 | .650347 |
| .1 /97 | 9 /21 | 12 | .650347 |
| Lexical control | No fit | 12 | .642824 |

Selected candidate minimum .875, margin0. Lexical minimum .925, margin0. These policies are not retuned after new-wording scoring. The default-retention wrapper is rollout protection, not a second trained model or a fresh-evaluation gain.

### Full results, including failed gates

All five modes use the same eligible candidate pool and original source quotations.

| New authored wordings | Lexical | V1 raw | V2 raw candidate | V1 guard /retained default | V2 candidate guard |
|---|---:|---:|---:|---:|---:|
| Top-1 correct /87 | 55 | 49 | 52 | 49 | 52 |
| Correct topic in top-3 /87 | 72 | 66 | 68 | 66 | 68 |
| MRR | .732742 | .681349 | .703385 | .681349 | .703385 |
| Accepted correct | 27 | 23 | 33 | 18 | 27 |
| Accepted wrong /117 | 2 | 4 | 3 | 0 | 2 |
| Unsupported refused /30 | 30 | 29 | 30 | 30 | 30 |

The retained default has v1's ranking and selective acceptance. Candidate scoring improves over v1 raw but remains below lexical ranking. The candidate guard's higher coverage does not justify its added wrong acceptances.

| Raw top-1 by language /29 supported each | Lexical | V1 | V2 candidate |
|---|---:|---:|---:|
| English | 21 | 19 | 20 |
| Arabic | 14 | 10 | 14 |
| Mixed | 20 | 20 | 18 |

Mixed-language ranking still regresses. The old observed 48-question regression set gives raw v2 13 accepted-correct/one wrong, versus v1's11/four; it is not a fresh test. Individual previously accepted-correct losses and candidate-guard new wrong IDs remain in retention.json. Aggregate gains do not erase those losses.

The quality/provenance report records failed lexical-top1 and guarded-error gates, missing independent labels and absent physical-device verification. No model activation follows a green integrity build.

### Verification and Android integration

Locally verified with the available JVM and Java8 source/target compilation:

- Six data guards for pinned new questions, translation/topic/language coverage, observed duplicates, split contamination and false review claims.
- An independent central finite-difference check of all13 objective coordinates on a supported and an unsupported real training query: 26 coordinates. Actual fitting rejects non-training rows; checkpoint selection rejects non-development rows.
- Repeated four-fit reproduction, exported/committed source and 1,755 prediction comparisons across351 questions ×five modes. Article identities, offsets and decisions match exactly; host probabilities are serialized to nine decimals. Default output remains identical to frozen v1 on all351 probes.
- Original quote preservation, lexical guard non-upgrade checks and explicit individual regression reports.
- The actual Android-packaged support contract runs on the host with 1,755 predictions, 351 default checks and five corrupt-fixture rejections. Existing original/public/residual/utility/prototype/trust host contracts remain passing.

The opt-in neural Android test APK receives the two experimental checkpoint factories and reviewed documentation/probes in generated androidTest sources/assets only. Its new instrumentation test checks the same contract on ART and writes a run-ID-bound report. CI requires exactly58 documents,351 questions,1,755 predictions and351 retained-default checks from the current run; a stale/missing report fails. ART probability tolerance is1e-6 while source identities, offsets and decisions stay exact. Fixture inputs include the new scripts, documentation and corpus so Gradle cannot reuse stale generated inputs.

Strict Java8 API compilation and new API30 ART execution are delegated to CI and reported separately. No physical Infinix, peak heap, latency or battery benchmark was performed. Thirteen weights and removal of tanh reduce head arithmetic, but do not establish end-to-end mobile speed.

### Reproduce and next evaluation

```sh
python3 scripts/test_ranked_support.py
bash scripts/train_ranked_support.sh
bash scripts/prepare_neural_android_fixtures.sh /tmp/omni-neural-support
./gradlew :neural-core:test
```

The constrained-host fallback is --source-target-only. Files are under fixtures/product-support-v2, checkpoints/product-support-v2, the two RankedSupport training classes and matching scripts/smokes. The runtime reuse remains ProductSupportModel, OmniRamLite and TinyNeuralRuntime.

Next work should address the mixed-language representation/candidate limitations using training/development evidence and independent answerability review, with a separately reserved future evaluation. This revision does not claim complete product knowledge, universal troubleshooting, trained title generation, P9 completion or production readiness.

## Documentation support retrieval experiment

### Result and current boundary

Four real bounded AdamW fits trained a tiny neural **document reranker**, not a generative language model. The selected 12-input/tanh8/one-output network has **113 learned FP32 parameters (452 raw weight bytes)**. The corpus, index, cached lexical features, JVM objects and allocations cost additional memory. This is not a 452-byte total assistant.

The intended role is to retrieve original documented Omni facts for a larger model to explain. It cannot independently diagnose a live device, invent a setting, authorize a tool, generate a chat title or prove task completion. The normal APK does not enable this experiment; the history title/category path remains its separate local baseline. Earlier intent routing checkpoints and their failed retention gates are unchanged.

The raw learned reranker improved Recall@3 slightly but regressed first-result accuracy and unsupported-question rejection. It **must not replace the lexical baseline**. An additional baseline-veto wrapper reduced accepted errors on the already observed probes at the cost of coverage. That wrapper was introduced after the first evaluation; its result is explicitly a post-hoc safety diagnostic, not fresh held-out accuracy or proof of production quality. Production eligibility remains false.

### Reviewed documentation and frozen questions

Training reads only the reviewed FAQ export: 58 English/Arabic documents across 29 product topics. Source code, user transcripts, credentials, database rows and logs are not training text. Source-file hashes in the provenance manifest pin the implementation; hashing code is not using it as training examples.

The authored protocol and 234 query rows were committed before fitting. Entire FAQ topics, including both paraphrases in each of English/Arabic/mixed language, share one partition. Fifteen topics train, four develop, four calibrate and six test. Twenty unsupported question families are split 8/4/4/4 with their translations together. Counts:

| Partition | Supported questions | Unsupported questions | Total |
|---|---:|---:|---:|
| Train | 90 | 24 | 114 |
| Development | 24 | 12 | 36 |
| Calibration | 24 | 12 | 36 |
| Initial test | 36 | 12 | 48 |

All 58 FAQ documents remain searchable in every partition, as in a fixed-corpus retrieval task. Held out query topics do **not** mean unseen documents. Questions and relevance/unsupported annotations were deliberately authored during this engineering work, without independent human review. Exact unknown values, absent logs, private information and undocumented features are outside this narrow support corpus. Some limitation questions can still have useful contextual references; independent answerability review is required. The initial test is now observed and must not be presented as unseen in future iterations.

The validator pins the FAQ export and query hashes, enforces group/split isolation, rejects normalized duplicate questions and invalid labels, and requires supported/unsupported examples in all three languages per partition. It generates document tables from the allowlisted FAQ export only.

### Runtime and training architecture

ProductSupportModel reuses OmniRamLite candidate retrieval and TinyNeuralRuntime inference. It can score only the existing top 20 quote hits and collapses duplicate topic results. Twelve generic lexical pair features describe query/quote/question overlap, IDF, character trigrams, language mix, service-token overlap, query length and lexical score. No expected topic, query ID, split identity or permission enters inference features. This is lexical feature learning, not a pretrained semantic encoder.

Four mini-batch AdamW fits compare linear/tanh8 with seeds 42/97. The positive class receives bounded weighting for class imbalance. Learning rate .01, batch 64, gradient norm cap 5, weight decay .0001, maximum 100 epochs and patience 15. Development MRR selects checkpoints with NLL tie-breaking. Temperatures are not fitted. Calibration alone selects minimum-score and margin policies using accepted-correct minus three times accepted-wrong. Both network and policy sources were exported before initial test scoring.

| Fit | Selected epoch / epochs run | Development MRR | Development NLL |
|---|---:|---:|---:|
| Linear seed42 | 2 /17 | .705026 | .457506 |
| Linear seed97 | 2 /17 | .695536 | .465606 |
| Tanh8 seed42 | 6 /21 | .699074 | .270939 |
| Tanh8 seed97, selected | 2 /17 | .716369 | .393230 |

Selected minimum .55 and margin 0. The independently calibrated lexical baseline uses .925 and margin 0. The checkpoint binds the exact article content, identity, feature version, status and edition metadata through a corpus fingerprint. A changed corpus fails closed until deliberately versioned/re-evaluated.

Articles and queries are bounded: 128 articles maximum, 2,048 UTF-16 units/article, 512/query, 20 candidate quotes and at most 10 returned topics. Original quote text and offsets are retained. Query features are computed once per ranking request; title/passages are cached from documentation only. The synchronized passage cache has a strict cap of three entries per article, including concurrent requests and public feature probes. Queries are not retained in that cache. There is no service, cloud inference or Android framework dependency in the runtime.

### Initial evaluation, including regressions

The identical candidate pool and separately calibrated lexical baseline make these a local authored comparison, not a public benchmark.

| Metric | Lexical baseline | Raw learned reranker |
|---|---:|---:|
| Top-1 correct /36 supported | 27 (75%) | 25 (69.44%) |
| Top-3 contains correct topic /36 | 31 (86.11%) | 32 (88.89%) |
| MRR | .815586 | .794907 |
| Candidate recall | 34/36 | 34/36 |
| Accepted correct | 9 | 11 |
| Accepted wrong, all 48 | 1 | 4 |
| Unsupported refused /12 | 12 | 9 |

By language, raw top-1 is English 10/12 versus baseline 9/12; Arabic 6/12 versus 8/12; mixed 9/12 versus 10/12. This is mixed progress and a failed raw quality gate. Higher top-3 recall does not compensate for more accepted wrong references.

The exported default create method adds a deterministic veto: the neural policy must accept, the separately calibrated baseline must accept, and both must select the same topic. The raw method remains available only for explicit experiments. A guard can remove a proposal but cannot upgrade a baseline refusal or switch its accepted topic. This property holds without knowing the true answer; it does not make the baseline correct.

On the now observed 48 initial-test probes, the guard accepted **8**, all 8 correctly labelled, and refused all 12 unsupported questions. It also refused 28/36 supported questions. The lexical control accepted 9 correct and one wrong. This is a precision/coverage tradeoff on a tiny authored sample. The guard was added after seeing the raw failure, so no fresh-evaluation claim is made. Independent labels, a fresh reserved challenge, useful coverage and device measurements are required before activation.

### Validation and reproducibility

Locally passed on the available JVM with Java 8 source/target compilation:

- 89 neural-core JUnit tests, including nine new runtime tests for bounded/immutable source quotes, article/checkpoint binding, finite features, baseline-veto behavior, foreign evidence, concurrent deterministic inference and cache bounds.
- Five support data guards and the existing three documentation export guards.
- Repeated complete four-fit runs with identical selected weights, report measurements and 234-row exported/committed checkpoint parity.
- All 234 probes preserve exact article IDs, quote offsets/text and scores. All guarded accepted topics remain baseline-accepted topics.
- Flavor boundaries, project language/catalog, documentation links, shell syntax and workflow parsing.

The descriptive host benchmark records eight rotating batch means per mode, 32 requests/batch and 64 warmups/mode. Raw samples and median batch means are checked in separately. These are host end-to-end retrieval samples including lexical search, feature construction and ranking, not phone timings, peak heap or battery measurements. No improvement over an uncached implementation is claimed.

The CI job refits under strict Java 8 API checks, verifies frozen documentation and query provenance, compares generated/committed checkpoints, validates both raw and guarded reports, and uploads failed quality evidence. A green integrity build means the experiment reproduces, not that its model is production eligible. New specialist ART/physical-phone execution has not been performed locally; normal Android builds and API 30 UI checks are reported independently.

Reproduce:

```sh
python3 scripts/test_product_support.py
bash scripts/train_product_support.sh
./gradlew :neural-core:test
```

A constrained-host fallback uses --source-target-only. Generated checkpoints are stored outside src/main and are not added to the normal application dependency graph. P0/P2/P5/P6 completion and mutation-recovery rules, flavor permissions, provider routing and ordinary chat behavior are unchanged.

The next useful improvement is independently reviewed support/unsupported labels and more training topics, followed by a separately frozen evaluation. Do not repeatedly optimize this observed 48-question sample or call a small lexical network a general language model.

## Omni Neural Core — isolated Java experiment

This module is **inside OmniDev-Workspace** to make cross-repository state and
CI unnecessary. It is NOT wired into the active AgentPipeline, P0, P1, P2, P3,
Smart Tool Surface, mode decisions or permissions. It is not shipped in the
APK because the app does not declare a dependency on this module.

### What exists
* TinyNeuralRuntime: immutable, bounded dense FP32 inference (up to 100,000
  parameters / 8 layers), Java 8 bytecode, no Python / JNI / external ML SDK.
* OmniRamLite: fully local bounded BM25 + character n-gram chunk retrieval;
  source document IDs, exact UTF-16 offsets, exact quotations and abstention on
  no lexical overlap; Arabic diacritic/alef normalization.
* WeightEditGate: offline no-gradient candidate/holdout MSE gate. It evaluates
  **pre-existing** original and proposed models; it does not generate/edit
  weights itself, train a model or install new weights automatically.
* NeuralEvidenceReranker: optional output-preserving rescore of existing hits
  with a **user-supplied** 5-input/1-output neural network. The influence is
  clamped to 0..0.5. No bundled neural checkpoint or quality claim.
* EvidenceMetrics: labelled recall@k, reciprocal rank and nDCG@k plus exact
  quote verification.
* NeuralToolRanker: optional shadow-only six-feature scorer of existing
  eligible tool candidates. Returns the same candidates, no tool invocation,
  eligibility changes or permission decisions.
* TinyDecisionModel: typed choices over numerical features, stable softmax,
  explicit abstention and caller-provided calibration temperature. No language
  encoder, tool execution or permission decisions. Desktop-only supervised
  training and portable checkpoint experiments are described in
  [Offline decision training](NEURAL_DECISION_TRAINING.md).

### Important limits
* NOT a port of Racore's Mega-RAM-100K weights/architecture. It neither
  processes 10M tokens nor claims the published 3–20ms latency.
* Retrieval is in-memory, bounded to 128 documents / 1,000,000 Java chars,
  900-character overlapping chunks. No persistence or incremental indexing.
* This is an evaluation harness, not an LLM, an intent classifier, an
  autonomous tool selector, or production RAG.
* No network, filesystem, Shizuku, root, runtime permissions or telemetry.
* Source text is UNTRUSTED data, not execution instructions.
* Neural ranking must never grant permissions, approve actions, attribute
  evidence to a fake P3 step, or override the P0 completion gate.

### Verification
Locally with Gradle and JDK 17:
    ./gradlew :neural-core:test
Standalone smoke with Java 8-compatible compilation (no Gradle):
    mkdir -p out/neural
    javac --release 8 -encoding UTF-8 -d out/neural \
      neural-core/src/main/java/com/omnidev/workspace/domain/neural/*.java \
      neural-core/smoke/NeuralPrototypeSmoke.java
    java -cp out/neural NeuralPrototypeSmoke

CI: .github/workflows/neural-core-ci.yml, separate from Android CI.
This workflow compiles without invoking Android build tools and also runs
Gradle JUnit tests. No APK, device benchmark or Python numerical parity
has been asserted yet.

### Next independent milestones
1. Verify original Mega-RAM license, source revision and exact numerical
   fixtures; build a separate parity port if warranted, no false claims.
2. Curate labelled Arabic/English/Kotlin search corpora and compare with
   LocalCodeRetriever, SQLite FTS and BM25; measure recall@5, nDCG@10, MRR,
   invalid citations and abstentions. Keep held-out examples untouched.
3. Build an on-disk incremental index and safe document invalidation; run
   10k/100k/1M-token memory and performance tests on Android API 30
   hardware with p50/p95 and peak heap.
4. Evaluate an independently verified reranker checkpoint and an optional
   tool-intent specialist in shadow mode (never granting access).
5. Only then integrate a behind-flag adapter with Existing P0/P2/P3 and
   Smart Tool Surface, and check all five product flavors.


### Prototype support experiment

[PROTOTYPE_SUPPORT_TRAINING.md](PROTOTYPE_SUPPORT_TRAINING.md) documents a bounded 60 KiB support bank around the frozen utility expert, its retention/refusal tradeoff, a newly exposed mixed-language failure and reproducible host/ART test contracts. No normal APK integration or production-quality claim is introduced.


### Source-anchored intent coverage

[CONTRACT_INTENT_TRAINING.md](CONTRACT_INTENT_TRAINING.md) records a frozen authored corpus and four-fit comparison against a retuned old-weight control. Normal APK behavior stays unchanged; both retained regressions and independent/device validation gaps remain explicit.

## Experimental neural Android validation

`neural-android` is a standalone library with an instrumentation test APK, enabled
only with `-PincludeNeuralAndroidTests=true`. Its main manifest is empty; neural
runtime dependencies and generated checkpoints are **androidTest only**. No app
flavor depends on it. Normal builds do not configure it. This does not enable
neural tool selection, change permissions, or modify P0/P2/P5/P6.

The separate refusal gate preserves the original domain distribution, but its
rejection quality remains insufficient for production. Android compatibility and
latency evidence cannot fix that limitation. See [the experiment](SEPARATE_REJECTION_GATE.md).

### Correctness contract

Fixture preparation reproduces the existing seeded domain/gate experiments with
unchanged training, development, calibration and refusal settings. It packages the
generated Java checkpoints and 139 public probes: 30 authored holdout rows, 80
CLINC-derived test rows, 25 prior challenges, and four empty/non-lexical cases.
All are previously observed regression inputs, **not an independent accuracy test**.
CLINC attribution/license and source/checkpoint/probe hashes accompany the assets.
No network fetch, personal data, model reasoning or credentials enter preparation.

The same contract runs on the host before test packaging and on Android ART:

- Exact encoder feature hashes and exact dense/sparse logits and decisions.
- JVM/ART probability agreement within `1e-6`, with identical choices/refusals.
- The gate preserves domain probabilities and never invents or upgrades a choice.
- Fixed probe count/order and bounded, finite, normalized observations.

The committed bilingual refusal checkpoint adds a separate golden status/choice
file over the same 139 inputs. Correctness additionally checks the two-refusal-head
cascade against JVM observations, exact dense/sparse parity and preservation of
every prior refusal. This is still regression validation, not a fresh quality test.
The timing benchmark covers the original single gate and the rich presence path;
the two-refusal-head binary cascade has no timing claim in this experiment.

An additional ART test rejects null, oversized or normalization-expanded text and
non-finite thresholds before inference. The benchmark is a third opt-in test.

Host smoke also corrupts feature hashes, row counts and statuses to verify rejection.
Cross-runtime probability tolerance accounts for math-library differences; encoding
or decisions that differ fail the test and must be investigated, not silently accepted.

### Run on a connected Android device

Use JDK 17, Android SDK/platform 36 and an authorized API 24+ device. Run at the
repository root (ADB/device selection is explicit when multiple devices exist):

```bash
export ANDROID_HOME=/path/to/android-sdk
export ANDROID_SERIAL=your-adb-serial
NEURAL_BENCHMARK=true bash .github/scripts/run-neural-android-tests.sh
```

The script builds before measuring, preserves test APKs for report extraction,
and writes `neural-android/build/reports/probe/{correctness,benchmark}.json` plus
provenance. It installs only a standalone test package (`com.omnidev.workspace.neuralprobe`),
does not launch Omni, and does not change system performance settings or permissions.
Omit `NEURAL_BENCHMARK=true` for correctness only. No remote provider is required.
Each scripted run passes a fresh ID and rejects reports from another invocation.

### Rich representation extension

The rich fitted-vocabulary checkpoint is also androidTest only. Additional goldens on
the same 139 inputs verify paired vocabulary hashes, exact feature hashes, five sigmoid
scores within `2e-6`, typed decisions and exact dense/sparse behavior. These are runtime
regressions, not an additional language-quality test. The runner requires the new rich
parity field and the invocation ID before accepting a correctness report.

The opt-in Android benchmark now rotates six modes over twelve batches: the original
dense/sparse single and gated paths, plus rich dense/sparse. It still excludes model
construction/cold start and has no timing assertions or physical-phone claim. See
[the full experiment](RICH_TEXT_PRESENCE.md) for quality and host-cost tradeoffs.

### Measurement limits

The opt-in measurement compares dense/sparse single-head, shared gated and rich
presence classification, including encoding, inference, decision allocation and
consumption of all returned probabilities. Construction, correctness checks and
file I/O are outside the timed region. Each mode receives 256 warmup calls and
twelve batches of 139 calls over all probes. Six mode orders rotate each round.
Reports contain raw batch averages and their median, not individual-request p95.
There are no flaky timing assertions or automatic promotion based on speed.

Reports identify SDK, model, hardware and ABIs and include an emulator heuristic.
They conservatively mark physical-device verification false. CI executes an API 30
x86_64 emulator in the neural workflow, separate from the main application's API 30
UI regression suite. Emulator timing is **not** Infinix/Helio G85 timing. These
measurements do not establish cold startup, peak heap, battery use, real app latency,
or production quality. The physical device, thermal/power conditions and repeated
runs still need separate inspection before making a phone performance claim.

Local fallback `--source-target-only` preparation can exercise generation on an
incomplete JDK; it does not prove `--release 8` or ART compatibility. CI uses full
JDK 17 and the stricter release-8 compilation before Android tests.

### Public checkpoint parity extension

The standalone test APK also verifies the public refusal and separate six-class checkpoints on 699 observations (139 prior inputs plus 560 public test utterances). `public_parity_passed` and an exact `public_probes` count are required in the fresh correctness report. These are runtime-parity checks; the separate classifier failed its quality-preservation gate and remains experimental. No normal APK dependency or physical-device claim is introduced. See [PUBLIC_BILINGUAL_TRAINING.md](PUBLIC_BILINGUAL_TRAINING.md).

### Residual numerical parity

See [BOUNDED_RESIDUAL_TRAINING.md](BOUNDED_RESIDUAL_TRAINING.md) for the six-fit teacher-anchored experiment. Its selected gain is zero and no quality improvement is claimed. The isolated test APK adds 859 selected/forced-active numerical probes; this does not activate the adapter in the app.

### Utility policy parity extension

See [UTILITY_AWARE_EXPERT_TRAINING.md](UTILITY_AWARE_EXPERT_TRAINING.md) for mini-batch AdamW, correct-teacher distillation, domain-specific selection and training rehearsal. V2 improves measured outcomes but loses three earlier correct cases and remains ineligible for production. The standalone test APK adds 995 utility probes without changing normal APK dependencies.


### Bounded prototype support follow-up

The isolated test APK adds 1,070 bank/policy probes and requires `prototype_parity_passed` with the exact count in a fresh run report. Host generation additionally rejects corrupted bank metadata, cutoffs, decisions and truncated fixtures. This verifies runtime compatibility; the new authored mixed-language retention failure still blocks production. See [PROTOTYPE_SUPPORT_TRAINING.md](PROTOTYPE_SUPPORT_TRAINING.md).


### Counterfactual trust selector

The isolated test APK adds1,150 trust-v1 cases and requires fresh `trust_parity_passed`/`trust_probes` results. Full frozen-base fingerprints, fixed numerical risk inputs, whole-text decisions, dense/sparse identity and corruption rejection are verified. Both the initial and paired-rehearsal models fail retention; neither is activated in the app. See [EXPERT_TRUST_TRAINING.md](EXPERT_TRUST_TRAINING.md).


### Source-anchored intent coverage

The isolated test APK adds 1,366 new-weight/policy cases and requires fresh `contract_parity_passed`/`contract_probes` fields. Protected and raw diagnostic outputs remain separate; only the protected path preserves prior abstentions. Source-definition anchors are not execution evidence. See [CONTRACT_INTENT_TRAINING.md](CONTRACT_INTENT_TRAINING.md) for the four-fit data experiment, real improvements and unresolved retention failures.

## Dot-inspired capabilities for OmniDev Workspace

Build alongside Autopilot, not inside an unrestricted event executor. Reuse the existing Kotlin/Compose and local stores. Keep API 30 and a 4 GB phone in the acceptance matrix. A source-level match is not evidence that a connector or a physical device is configured.

| User-facing idea | What Omni already has | Next useful addition |
| --- | --- | --- |
| Activity outside chat | A [durable background chat registry](../app/src/main/java/com/omnidev/workspace/data/background/BackgroundChatTaskStore.kt), Scheduled Tasks and in-chat execution evidence | **First slice:** Scheduled Tasks → Work activity, showing aggregate recorded run states on demand. Next: a list with one row per run and a safe jump to its originating conversation. |
| File and artifact delivery | Project files, attachments and [durable generated media](CHAT_MEDIA_AND_UNLOCK_RECOVERY.md) | One artifact list with provenance, clear export preview and native Android sharing only when explicitly chosen. |
| Browser collaboration | [Headless browser sessions](../app/src/main/java/com/omnidev/workspace/data/tools/HeadlessBrowserManager.kt) and a visible browser viewer | Hand the exact current session to the owner for a login or decision; continue only once control is explicitly returned. No copying credentials between sessions. |
| Connected apps | A [tool and skill catalog](TOOL_AND_SKILL_CATALOG.md) and [Google connection roadmap](GOOGLE_CONNECTIONS_ROADMAP.md) | Report Not linked / Ready / Needs permission per operation using real runtime state. Registration alone is not readiness. |
| Voice and companion | [Local wake phrase](HI_OMNI_LOCAL_WAKE.md) and [virtual companion](virtual-companion.md) | Improve visual state feedback for listening, thinking and waiting before introducing another wake path. |
| Concurrent background work and event watches | [Live steering](LIVE_AGENT_STEERING.md), scheduled jobs and [notify-only Autopilot](AUTOPILOT_EVENT_TASKS.md) | Keep this separate: bounded, durable event execution with explicit stop/restart behavior. |

### Work activity first-slice acceptance

- The panel opens next to Notification Autopilot. It is read-only, takes a snapshot when opened or refreshed, and does not start or reschedule work.
- It reports only known persisted states plus Unknown. It does not read chat bodies, export workspace paths or errors, display session IDs, or claim a remote delivery succeeded.
- On Android 11, start a chat run, open the panel and check the running count; let it finish and refresh; check that it moves to the matching terminal count. Also check an empty installation and large font sizes. This is a manual acceptance procedure, not a completed device test.
