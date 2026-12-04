#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if command -v javac >/dev/null; then c=(javac); else c=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
mkdir -p classes
OPENBLAS_NUM_THREADS=1 python fallback.py
"${c[@]}" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -d classes StepAdvice.java QuoteAdvice.java model/OmniSpecialistModels.java
java -cp classes StepAdvice steps.tsv > step-results.tsv 2> step-summary.txt
cat step-summary.txt
java -cp classes StepAdvice fresh.tsv > fresh-results.tsv 2> fresh-summary.txt
cat fresh-summary.txt
java -cp classes StepAdvice challenge.tsv > challenge-results.tsv 2> challenge-summary.txt
cat challenge-summary.txt
