#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
export OPENBLAS_NUM_THREADS=1
python fit_switch.py
bash run.sh >/dev/null
if command -v javac >/dev/null; then c=(javac); else c=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
"${c[@]}" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -cp classes -d classes TransferReplay.java PairReplay.java
java -cp classes PairReplay decisions.tsv > topic-decisions.tsv 2> topic-summary.txt
cat topic-summary.txt
