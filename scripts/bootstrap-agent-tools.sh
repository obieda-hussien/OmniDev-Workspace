#!/usr/bin/env bash
set -euo pipefail

summary_lines=()
root="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
command -v git >/dev/null 2>&1 || { echo "git is required" >&2; exit 1; }
git -C "$root" rev-parse --show-toplevel >/dev/null
export PATH="$HOME/.local/bin:$PATH"

# Set repository-local git identity
git -C "$root" config user.name "obieda-hussien"
git -C "$root" config user.email "bis.2410423@eia.edu.eg"
summary_lines+=("git user.name: $(git -C "$root" config --get user.name)")
summary_lines+=("git user.email: $(git -C "$root" config --get user.email)")

# Install opencode CLI if missing
if command -v opencode >/dev/null 2>&1; then
  summary_lines+=("opencode: present ($(command -v opencode))")
else
  command -v node >/dev/null 2>&1 || { echo "Node.js is required to install opencode" >&2; exit 1; }
  command -v npm >/dev/null 2>&1 || { echo "npm is required to install opencode" >&2; exit 1; }
  npm install -g --prefix "$HOME/.local" opencode-ai
  if command -v opencode >/dev/null 2>&1; then
    summary_lines+=("opencode: installed ($(command -v opencode))")
  else
    echo "opencode installation did not produce an executable on PATH" >&2; exit 1
  fi
fi

# Install Codex CLI if missing
if command -v codex >/dev/null 2>&1; then
  summary_lines+=("codex: present ($(command -v codex))")
else
  command -v npm >/dev/null 2>&1 || { echo "npm is required to install codex" >&2; exit 1; }
  npm install -g --prefix "$HOME/.local" @openai/codex
  if command -v codex >/dev/null 2>&1; then
    summary_lines+=("codex: installed ($(command -v codex))")
  else
    echo "codex installation did not produce an executable on PATH" >&2; exit 1
  fi
fi

# Install Antigravity CLI (agy) if missing
if command -v agy >/dev/null 2>&1; then
  summary_lines+=("agy: present ($(command -v agy))")
else
  command -v curl >/dev/null 2>&1 || { echo "curl is required to install agy" >&2; exit 1; }
  # Google's documented vendor install route. Executes the current HTTPS script without checksum pinning.
  # https://antigravity.google/docs/cli/tutorial/
  tmp="$(mktemp)"
  trap 'rm -f "${tmp:-}"' EXIT
  curl -fsSL -o "$tmp" https://antigravity.google/cli/install.sh
  env -u GITHUB_TOKEN bash "$tmp"
  rm -f "$tmp"
  if command -v agy >/dev/null 2>&1; then
    summary_lines+=("agy: installed ($(command -v agy))")
  else
    echo "agy installation did not produce an executable on PATH" >&2; exit 1
  fi
fi

# Restore the agent sign-ins that live outside this repository. The vault writes each
# credential into $HOME/.vault (mode 0600) and scripts/restore-agent-credentials.sh
# rebuilds the tool profile from it without printing any value.
if [[ -f "$root/scripts/restore-agent-credentials.sh" ]]; then
  if restore_out="$(bash "$root/scripts/restore-agent-credentials.sh" 2>&1)"; then
    summary_lines+=("agent credentials: $(printf '%s' "$restore_out" | tr '\n' ';' | sed 's/;/; /g; s/; $//')")
  else
    summary_lines+=("agent credentials: restore failed, a tool that needs a sign-in will not work")
  fi
fi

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
echo 'export PATH="$HOME/.local/bin:$PATH"'
