#!/usr/bin/env bash
set -euo pipefail
repo=$(git rev-parse --show-toplevel)
root="$repo/neural-core/experiments/model-candidate-registry"
usage() { printf 'Usage: bash %s [--check-inputs]\n' "$0" >&2; exit 2; }
case "${1-}" in
  ""|--check-inputs) (( $# <= 1 )) || usage ;;
  *) usage ;;
esac

# The manifests list both checked-in inputs and regenerable outputs. Verify the
# archived weights before copying anything or running scripts that rebuild them.
check_archived_weight() (
  cd "$root/$1"
  awk -v file="$3" '
    $2 == file && NF == 2 {
      if (length($1) != 64 || $1 !~ /^[0-9a-f]+$/) exit 2
      print $1 "  " file
      n++
    }
    END { if (n != 1) exit 2 }
  ' "$2" | sha256sum --check --strict
)
check_archived_weight title cycle17.sha256 redirect-int8.npz
check_archived_weight history cycle20.sha256 pointwise-switch-int8.npz
check_archived_weight read-advice step-repeat.sha256 scoped-int8.npz
if [[ "${1-}" == --check-inputs ]]; then exit 0; fi

snapshot=6c9e94e6a6a7ba996101c51cf11c6627713402b6
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
for group in title history read-advice; do
  cp -R "$root/$group" "$work/$group"
  mkdir -p "$work/$group/model"
done
for name in ChatMetadataModel OpeningTitleWeights HistoryTopicWeights; do
  git -C "$repo" show "$snapshot:app/src/main/java/com/omnidev/workspace/domain/history/$name.java" > "$work/title/model/$name.java"
done
for name in neural-core/smoke/OpeningTitleEvaluation.java neural-core/fixtures/opening-titles/pairs.tsv neural-core/fixtures/history-topics/requests.tsv; do
  git -C "$repo" show "$snapshot:$name" > "$work/title/model/${name##*/}"
done
cp "$work/title/model/"{ChatMetadataModel,OpeningTitleWeights,HistoryTopicWeights}.java "$work/history/model/"
cp "$work/title/model/requests.tsv" "$work/history/model/"
git -C "$repo" show "$snapshot:app/src/main/assets/omni-models/specialists-v1.bin.gz" > "$work/read-advice/model/specialists-v1.bin.gz"
git -C "$repo" show "$snapshot:neural-core/src/main/java/com/omnidev/workspace/domain/neural/OmniSpecialistModels.java" > "$work/read-advice/model/OmniSpecialistModels.java"
export OPENBLAS_NUM_THREADS=1
(cd "$work/title"; bash run-cycle17.sh; sha256sum -c cycle17.sha256)
(cd "$work/history"; bash run-pair.sh; sha256sum -c cycle20.sha256)
(cd "$work/read-advice"; bash run-step.sh; sha256sum -c step-repeat.sha256)
