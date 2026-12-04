# Inspection scope: opt-in shadow comparison
This host-only suite compares a committed Omni JVM gate with the experimental bilingual prompt/quotation scope filter. No changes to app packaging, model routing, prompts, scheduled jobs, telemetry, tool permissions, or execution. No network use by the suite, no customer content, and no auto-promotion. An experimental predicted inspection is not permission to inspect.

With Python 3.12, the pinned Python requirements, Java 21 or a compatible JDK, and full Git history available, run from the Omni checkout:
```sh
bash neural-core/experiments/inspection-shadow/run.sh
```
Use `--baseline <commit>` to compare a specific committed version (default HEAD); use `--output <new-or-empty-directory>` for synthetic diagnostics. By default outputs go to a fresh temporary directory. Training and pre-existing test fixtures are read from the frozen revision in evaluate.py. The regular app gate is rebuilt from the selected Git revision, never from an uncommitted worktree. Comparisons report each language, exact pairs, and false positives separately; a pair requires both requests to be classified correctly. Do not use `python -O` for the suite; overlap and subset checks use assertions.

The prior pinned baseline, last prototype, and new candidate scored 6/24, 8/24, and 14/24 exact on the new quotation suite, respectively, with 3, 4, and 0 false-positive suggestions. The proposed filter also removed two errors in the prior boundary suite. Two errors remain across older suites (one per suite). Small, authored examples; do not enable in production. Validate independently written multilingual cases and API 30 on-device costs before considering promotion. See MODEL_COVERAGE.md for non-inspection tracks.
