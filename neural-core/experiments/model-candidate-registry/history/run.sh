#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if command -v javac >/dev/null; then c=(javac); else c=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
mkdir -p classes
"${c[@]}" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -d classes HistoryFocusReplay.java model/*.java
java -cp classes HistoryFocusReplay conversations.tsv model/requests.tsv > results.tsv 2> summary.txt
cat summary.txt
java -cp classes HistoryFocusReplay extra.tsv > extra-results.tsv 2> extra-summary.txt
cat extra-summary.txt
