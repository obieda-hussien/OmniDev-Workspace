# Contract intent retention v2

This host experiment adds a fitted routing policy to the [frozen v1 expert](../../../docs/CONTRACT_INTENT_TRAINING.md). It leaves the network, the historical training report, and the production eligibility flag unchanged. The [Android routing integration](../../../README.md#experimental-intent-routing) uses restricted second opinions from this experiment. A route proposal grants no access to tools.

## Reproduce

From the repository root with JDK 17, run `bash scripts/train_contract_intents.sh`. For a JVM with source and target compatibility only, use `bash scripts/train_contract_intents.sh --source-target-only`. The script checks the original exports, then writes the fitted dictionary to `build/contract-intents/retention-v2.tsv` and the comparisons to `build/contract-intents/retention-v2.txt`.

The 6,150-parameter network supplies a proposal. Training counts distinct scenario groups per normalized token on 2,270 training rows. A token must occur in at least three supported groups and identify a single domain. The resulting 314 tokens can corroborate a neural correction or flag a conflict. A correction still needs probability of at least 0.6 and margin above 0.15. Prior abstentions stay abstentions.

The English and Arabic topic and context files are hand-authored. Supported examples from training, development and calibration exclude ambiguous topic words. The remaining 124 topic cues help distinguish unsupported requests from weak expert rejections. Matching domain evidence takes precedence over an isolated topic cue. The strict rejection cutoff is 0.99. These scores do not establish calibrated probabilities. The exported table is 7,987 bytes with LF endings. This excludes JVM objects, the encoder and the network.

## Paired host results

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
