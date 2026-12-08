#!/usr/bin/env bash
# Durable agent state: queue.jsonl lives on branch `agent-state` of obieda-hussien/OmniDev-Workspace (orphan, no PR, never merged).
# Usage: state-sync.sh push|pull    Needs the vault GitHub token restored via `tools vault write-file` first.
set -euo pipefail
export GIT_AUTHOR_NAME=obieda-hussien GIT_AUTHOR_EMAIL=bis.2410423@eia.edu.eg GIT_COMMITTER_NAME=obieda-hussien GIT_COMMITTER_EMAIL=bis.2410423@eia.edu.eg
H="$HOME/omni-chain"
Q="${CHAIN_QUEUE:-$HOME/omni-chain/queue}"; S="${CHAIN_STATE_CLONE:-$HOME/omni-chain/.state-clone}"; B=agent-state
TOK=/home/sandbox/.vault/github-token-for-omnidev-workspace-fine-grained-103826/password
URL=https://github.com/obieda-hussien/OmniDev-Workspace.git
G=(git -c "credential.helper=!f() { echo username=obieda-hussien; echo password=\$(cat $TOK); }; f" -c user.name=obieda-hussien -c user.email=bis.2410423@eia.edu.eg)
mkdir -p "$Q"
[[ -d "$S/.git" ]] || git init -q "$S"
cd "$S"
case "${1:-}" in
  pull)
    "${G[@]}" fetch -q "$URL" "$B" 2>/dev/null || { echo "no remote state yet"; exit 0; }
    git checkout -q -f -B "$B" FETCH_HEAD
    cp -f queue.jsonl "$Q/queue.jsonl"; [[ -d skills ]] && { mkdir -p "$H/skills"; cp -rf skills/. "$H/skills/"; }; for f in agent-chain.sh state-sync.sh restore-agy-token.sh STATE.md methods.md; do [[ -f $f ]] && [[ ! -f "$H/$f" ]] && cp $f "$H/$f"; done; echo "restored $(wc -l <"$Q/queue.jsonl") queue rows" ;;
  push)
    if "${G[@]}" fetch -q "$URL" "$B" 2>/dev/null; then git checkout -q -f -B "$B" FETCH_HEAD; else git checkout -q --orphan "$B" 2>/dev/null || true; fi
    cp -f "$Q/queue.jsonl" queue.jsonl; for f in agent-chain.sh state-sync.sh restore-agy-token.sh STATE.md methods.md; do cp -f "$H/$f" . ; done; mkdir -p skills; cp -rf "$H/skills/." skills/ 2>/dev/null || true; git add skills queue.jsonl agent-chain.sh state-sync.sh restore-agy-token.sh STATE.md methods.md
    git diff --cached --quiet && { echo "queue unchanged"; exit 0; }
    git commit -q -m "agent queue state $(date -Is)"; "${G[@]}" push -q "$URL" "HEAD:refs/heads/$B"; echo "pushed $(wc -l <queue.jsonl) rows" ;;
  *) echo "usage: $0 push|pull"; exit 2 ;;
esac
