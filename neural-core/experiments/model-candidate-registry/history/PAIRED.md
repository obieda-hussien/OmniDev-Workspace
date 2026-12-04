# Cycle 20: task-specific history-topic switch gate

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
