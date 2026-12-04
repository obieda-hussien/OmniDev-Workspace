#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
if command -v javac >/dev/null; then comp=(javac); else comp=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
mkdir -p classes
"${comp[@]}" -source 8 -target 8 -Xlint:-options -encoding UTF-8 -d classes model/*.java OpeningFocusEvaluation.java
java -cp classes OpeningFocusEvaluation prompts.tsv model/pairs.tsv > rows.tsv
java -cp classes OpeningTitleEvaluation model/pairs.tsv model/requests.tsv | tail -4
