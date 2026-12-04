# Omni titles: learned correction detection with conservative replay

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
