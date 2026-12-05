# Local model candidate registry: December wrap-up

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
