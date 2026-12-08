#!/usr/bin/env bash
set -euo pipefail

summary_lines=()

# Install opencode CLI if missing
if command -v opencode >/dev/null 2>&1; then
  summary_lines+=("opencode: present ($(command -v opencode))")
else
  npm install -g opencode-ai
  if command -v opencode >/dev/null 2>&1; then
    summary_lines+=("opencode: installed ($(command -v opencode))")
  else
    summary_lines+=("opencode: install attempted (not found on PATH after install)")
  fi
fi

# Install Antigravity CLI (agy) if missing
if command -v agy >/dev/null 2>&1; then
  summary_lines+=("agy: present ($(command -v agy))")
else
  curl -fsSL https://antigravity.google/cli/install.sh | bash
  if command -v agy >/dev/null 2>&1; then
    summary_lines+=("agy: installed ($(command -v agy))")
  else
    summary_lines+=("agy: install attempted (not found on PATH after install)")
  fi
fi

# Set repository-local git identity
git config user.name "obieda-hussien"
git config user.email "bis.2410423@eia.edu.eg"
summary_lines+=("git user.name: $(git config --get user.name)")
summary_lines+=("git user.email: $(git config --get user.email)")

# Do not use GITHUB_TOKEN here except noting runtime availability without writing/echoing it
if [[ -n "${GITHUB_TOKEN:-}" ]]; then
  summary_lines+=("GITHUB_TOKEN: set (not written to disk, not echoed)")
else
  summary_lines+=("GITHUB_TOKEN: not set (will be needed at runtime for gh auth if required)")
fi

echo "Summary:"
for line in "${summary_lines[@]}"; do
  echo "- ${line}"
done