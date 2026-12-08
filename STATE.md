# Omni chain state (handoff notes)

- Harness: ~/omni-chain/agent-chain.sh (discover|dispatch <task> [part]|verify [cmd]|dashboard)
- Work clone: /tmp/omni-clone-test (re-clone if gone: git clone --depth 1 https://github.com/obieda-hussien/OmniDev-Workspace.git)
- GitHub token: vault login "GitHub token for OmniDev-Workspace (fine-grained)", read with tools vault write-file; sandbox access allowed. Has admin on the repo.
- git identity for commits: obieda-hussien / bis.2410423@eia.edu.eg
- Muscles: opencode (npx -y opencode-ai run), agy (~/.local/bin/agy, signed in 20:37, token at ~/.gemini/antigravity-cli/antigravity-oauth-token)
- agy login if token lost: run `agy` under a pty (script -qfc agy /tmp/x.pty), choose Google OAuth, open URL in cloud browser signed in as bodybody15151@gmail.com, approve, read code at antigravity.google/oauth-callback, paste into the pty.
- Dashboard: run agent-chain.sh dashboard -> mission-control.html from the clone root.
- Verified 20:38: agy answers repo questions correctly in ~5s (opencode took 92s on the same class of question). Prefer agy for fast read/analysis tasks.

## Queue + last-link failover (8:52 PM)
agent-chain.sh: enqueue/queue/run-next/done. Queue in ~/omni-chain/queue/queue.jsonl (persistent). run-next sends a task through codex>claude>opencode>agy; if none delivers it becomes state=needs-brain (never dropped). Brain = dispatcher agent does it by hand, escalating to main. Each cycle: run `queue`, handle needs-brain first, then run-next. Tested: delivered path (opencode) and exhaustion path (all muscles missing).

## Durable queue (8:53 PM)
Queue is mirrored to branch `agent-state` (file queue.jsonl) in obieda-hussien/OmniDev-Workspace by state-sync.sh (push/pull, vault GitHub token). Harness enqueue/run-next/done push automatically; run-next pulls first. Fresh env: restore GitHub token via vault write-file, `~/omni-chain/state-sync.sh pull`. Proven: deleted local queue + clone, pulled, byte-identical.

## Claude (claude.ai, free plan, bodybody? no: his own account "عبيده", signed in on config-h)
Role: second opinion / review pass only, never a writer. `agent-chain.sh review-prep <PR>` builds the prompt; paste via cloud browser (form-input --value-file, send with JS click on button[aria-label*=Send]). No headless CLI. Not an automatic failover target. Verify its claims before acting (first review had an unverifiable npm 12 claim).
