# Omni chain: the brain and the muscles

The dispatcher agent is the brain. It briefs one muscle at a time or several in parallel,
reviews every diff against the source, and merges only when every gate is green at the
current head. The muscles are the CLI agents in the priority list below. This directory
holds the harness that makes that loop reproducible, so a reset of the machine does not
take the orchestration with it.

Everything here derives its paths from `$HOME` or from an environment variable, so it runs
on any machine and never writes inside the repository. No credential is stored, read or
printed by these scripts.

## Quick start

```bash
scripts/omni-chain/agent-chain.sh discover            # what is installed
scripts/omni-chain/agent-chain.sh discover --probe    # what can actually sign in
scripts/omni-chain/agent-chain.sh dispatch "<brief>" <part>   # one task through the chain
scripts/omni-chain/agent-chain.sh enqueue "<brief>" <part>    # durable queue
scripts/omni-chain/agent-chain.sh run-next            # take the next queued item
scripts/omni-chain/agent-chain.sh dashboard           # render mission-control.html
scripts/omni-chain/agent-chain.sh annotate opencode 488       # name the PR on that agent's row
scripts/omni-chain/agent-chain.sh verify ./gradlew test       # git status, diffstat, tests
scripts/omni-chain/agent-chain.sh review-prep 486     # pull a PR diff and build a review prompt
```

Logs and status files land in `$CHAIN_ROOT/.agent-logs`: one `<agent>.log` per muscle and
one `<agent>.status.json` per attempt. The dashboard reads those files. `annotate` records
the pull request a dispatch produced on that agent's status row, so the dashboard names the
agent and the PR together.

## Environment

| Variable | Default | Purpose |
| --- | --- | --- |
| `CHAIN_ROOT` | `$HOME/.omni-chain` | where logs, status files and the dashboard live |
| `CHAIN_LOGS` | `$CHAIN_ROOT/.agent-logs` | log and status directory |
| `CHAIN_QUEUE` | `$CHAIN_LOGS/queue.jsonl` | durable queue file |
| `CHAIN_PATH` | `$HOME/.local/bin:$PATH` | PATH the muscles are resolved from |

## States

Discovery reports one status per agent:

| Status | Meaning |
| --- | --- |
| `ready` | the version probe passed and a one-word probe answered `OK` (`--probe` only) |
| `unverified` | the version probe passed; the sign-in was not checked |
| `blocked` | the binary is present but the probe failed or reported a quota, auth or billing error |
| `unsupported` | the binary is present but this harness has no adapter for it |
| `missing` | no binary on PATH |

A run records one state per attempt:

| State | Meaning |
| --- | --- |
| `ok` | the muscle exited 0 and its log carried no quota or auth message |
| `retryable` | the log carried a quota, rate limit, auth or billing message; fail over |
| `failed` | non-zero exit with no such message |
| `no-adapter` | the harness has no command for that agent |
| `delivered` | queue state: a muscle delivered and the diff is waiting for review |
| `needs-brain` | queue state: every muscle was missing, blocked or failed; the dispatcher does the work by hand |

## What is proven, and what is not

Proven by running it:

- Parallel dispatch with one log and one status file per agent. Two real muscles ran at the
  same time on 9 December 2026: agy on the page watch decision policy and opencode on the
  vault card selector audit, each in its own worktree, both recorded `ok`.
- Final verification, done by the dispatcher by hand on every merge: the diff read against
  the production sources, every CI gate green at the head, the merge state read back.
- Discovery honesty and the failover loop, against stub muscles: `test-agent-chain.sh`
  proves that a quota message is reported as `blocked` and never as installed, that a clean
  version with a broken sign-in is `unverified` and becomes `blocked` under `--probe`, that
  the chain walks the priority list after a `retryable` failure, and that a fully blocked
  chain escalates instead of dropping the item.

Not proven:

- Failover after a real quota or auth failure. The mechanics are proven with stubs only. A
  real proof needs a real muscle to fail mid-task, which is not something to manufacture.
- `discover --probe` against the real muscles, because each probe costs one model request.
- The dashboard reflecting real work. The harness has not yet carried the dispatches that
  the loop actually runs; until it does, `mission-control.html` shows only what was
  dispatched through it.

## Muscles

`codex`, `opencode` and `agy` have adapters. `claude`, `qwen` and `aider` are listed in the
discovery output but have no adapter, so they are reported as `unsupported` rather than
counted as available.

Sign-in is the muscle's own business. `scripts/restore-agent-credentials.sh` rebuilds the
Antigravity profile from the vault; opencode runs on its built-in provider and keeps no
credential on disk.

## What the first review found

The harness self-test passed before the first review and still missed three bugs.
A muscle printed a quota error and exited 0. The harness recorded it as retryable but
announced it as delivered, so failover never ran. Error classification searched the whole
append-only agent log, so an old quota error marked later good attempts as retryable.
Two enqueues in the same second shared a queue ID, and one update moved both rows.
Each bug now has a self-test case.
