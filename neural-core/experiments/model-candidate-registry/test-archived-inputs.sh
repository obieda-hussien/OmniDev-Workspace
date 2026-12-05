#!/usr/bin/env bash
set -euo pipefail
root=$(cd "$(dirname "$0")" && pwd)
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT
registry="$work/neural-core/experiments/model-candidate-registry"
mkdir -p "$registry" "$work/bin"
cp -R "$root/." "$registry"
git -C "$work" init --quiet

# In this fixture, reaching the verifier's temporary build step is a failure.
printf '#!/usr/bin/env bash\necho unexpected-build-step >&2\nexit 99\n' > "$work/bin/mktemp"
chmod +x "$work/bin/mktemp"
cd "$work"
export PATH="$work/bin:$PATH"

bash "$registry/verify.sh" --check-inputs
for checkpoint in title/redirect-int8.npz history/pointwise-switch-int8.npz read-advice/scoped-int8.npz; do
  cp "$registry/$checkpoint" "$registry/$checkpoint.original"
  printf 'corruption fixture' >> "$registry/$checkpoint"
  if output=$(bash "$registry/verify.sh" 2>&1); then
    printf 'Unexpected success with corrupted %s\n' "$checkpoint" >&2
    exit 1
  fi
  mv "$registry/$checkpoint.original" "$registry/$checkpoint"
  grep -Fq "${checkpoint##*/}: FAILED" <<< "$output"
  if grep -Fq 'unexpected-build-step' <<< "$output"; then
    printf 'Verifier continued to the build after detecting %s\n' "$checkpoint" >&2
    exit 1
  fi
  printf 'Rejected corrupted %s before rebuild\n' "$checkpoint"
done
