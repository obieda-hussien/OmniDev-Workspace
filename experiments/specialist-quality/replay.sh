#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/../.."
out=$(mktemp -d)
trap 'rm -rf "$out"' EXIT
if command -v javac >/dev/null; then compiler=(javac); else compiler=(java -m jdk.compiler/com.sun.tools.javac.Main); fi
lab=experiments/specialist-quality
suite=neural-core/experiments/compact-encoder
"${compiler[@]}" -encoding UTF-8 -source 8 -target 8 -Xlint:-options -d "$out" \
    neural-core/src/main/java/com/omnidev/workspace/domain/neural/OmniSpecialistModels.java \
    app/src/main/java/com/omnidev/workspace/domain/history/ContextRetention{,Weights}.java \
    "$lab"/{AdvisorReplay,RetentionReplay}.java
java -cp "$out" AdvisorReplay "$suite"/{tool-guidance,tool-advisor-fresh,tool-advisor-contrast}.tsv \
    "$lab"/{read-controls,read-unseen}.tsv
java -cp "$out" com.omnidev.workspace.domain.history.RetentionReplay neural-core/fixtures/context-retention/events.tsv
