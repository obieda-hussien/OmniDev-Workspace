#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export OPENBLAS_NUM_THREADS=1
bash run.sh >/dev/null
if command -v javac >/dev/null; then comp=(javac); else comp=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
"${comp[@]}" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -cp classes -d classes LearnedComparison.java
args=(prompts-jvm.txt reply_stress-jvm.txt unseen-jvm.txt legacy-jvm.txt quote_controls-jvm.txt)
python probe.py >/dev/null
java -cp classes LearnedComparison "${args[@]}" > unguarded-full.tsv 2> unguarded-summary.txt
python guarded.py >/dev/null
java -cp classes LearnedComparison "${args[@]}" > guarded-titles.tsv 2> guarded-summary.txt
