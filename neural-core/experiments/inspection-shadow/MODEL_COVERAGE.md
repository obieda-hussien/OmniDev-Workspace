# Omni internal-model validation coverage

This inventory distinguishes a checked-in test from a fresh whole-device result. No production checkpoint changes are included in the shadow comparison.

| Active area | Existing coverage | Next evidence to collect |
| --- | --- | --- |
| Opening title and history topic | Opening-title JVM evaluator, `ChatMetadataModelTest`, and offline metadata subword evaluation | Independent colloquial Arabic/English holdouts; title overrides and per-class F1; cold start and resident RAM |
| Inspection preflight / text intent / domain and refusal heads | Java gate evaluator, family holdout, text intent / contract tests; shadow prompt, scope, and quotation suite in this directory | Mixed-language unmarked speech and indirect requests; no added false positives; test on API 30 before adoption |
| Tool ranking and operation hints | Bundled INT8 asset contract/smoke and standalone fixtures; heuristic comparison | Rank and exact arguments separately; missing fields, unavailable tools, ambiguous requests; keep unauthorized writes excluded |
| Knowledge/support explanations | Bundled INT8 specialist fixtures and JVM/API30 asset/schema checks | Answerability, evidence attribution, safe abstention and Egyptian user-guide coverage |
| Memory/evidence reranking | Query memory probes and hybrid retrieval tests | Test same-language vs cross-language, exact IDs, relevance/OOD abstention and device footprint |
| Personalized wake-word | Personal wake model/enrollment tests | Consent-based held-out speaker and background-noise fixtures; false wakes, CPU and battery |
| Experimental FAQ, residual, utility and trust | Offline checkpoints and scripts; not assumed to be routed by the shipped app | Verify path and a clean rollout case before any promotion |
| External provider models, imported GGUF, Vosk and Android speech | Integration/runtime only; not trained by this repository | Evaluate accessible runtime/compatibility with legitimate local fixtures |

Run comparable tests on the target API 30 / 4 GB ARM profile before making latency, memory, energy, or production-readiness claims. Keep strong per-language regression gates: aggregate improvements can hide worse Egyptian quality or higher unintended activation.
