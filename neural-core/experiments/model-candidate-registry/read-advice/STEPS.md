# Cycle 24: ordered read-only operation advice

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
