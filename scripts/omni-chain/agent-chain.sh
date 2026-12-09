#!/usr/bin/env bash
# Brain and muscles orchestration harness.
#
# The dispatcher agent is the brain: it briefs a muscle, reviews what comes back and merges.
# The muscles are the CLI agents in PRIORITY below. This script carries the parts that must
# survive a machine reset: discovery, parallel-safe per-agent logs and status files, the
# failover loop, a verification helper and a dashboard.
#
# No credential is stored or printed here. Each muscle authenticates with its own profile;
# scripts/restore-agent-credentials.sh rebuilds the Antigravity profile from the vault.
#
# Every path comes from an environment variable or from $HOME, so the harness works on any
# machine and never writes into the repository:
#   CHAIN_ROOT   where logs, status files and the dashboard live (default: $HOME/.omni-chain)
#   CHAIN_LOGS   log directory (default: $CHAIN_ROOT/.agent-logs)
#   CHAIN_QUEUE  queue file (default: $CHAIN_LOGS/queue.jsonl)
#   CHAIN_PATH   PATH used for the muscles (default: $HOME/.local/bin first)
#
# Usage: scripts/omni-chain/agent-chain.sh <command> [args]
# See scripts/omni-chain/README.md for the states and for what is proven and what is not.
set -uo pipefail

ROOT="${CHAIN_ROOT:-$HOME/.omni-chain}"
LOGS="${CHAIN_LOGS:-$ROOT/.agent-logs}"
QF="${CHAIN_QUEUE:-$LOGS/queue.jsonl}"
export PATH="${CHAIN_PATH:-$HOME/.local/bin:$PATH}"
mkdir -p "$LOGS"

declare -A CMD=(
  [codex]="codex exec --sandbox workspace-write"
  [opencode]="opencode run"
  [agy]="agy -p"
)
# Muscles in the order the dispatcher tries them. claude, qwen and aider have no adapter in
# this harness; discovery reports them as unsupported instead of counting them as ready.
# codex is deliberately not in the default list: the owner's ChatGPT account must not be used
# from this environment at all. It stays reachable only if a dispatcher names it explicitly in
# CHAIN_MUSCLES, which the standing instruction forbids.
PRIORITY=(opencode agy)
# The dispatcher can narrow the muscles with CHAIN_MUSCLES, for example "opencode agy" while a
# provider account must not be used at all. An empty or unset value keeps the full list.
if [[ -n "${CHAIN_MUSCLES:-}" ]]; then
  read -r -a PRIORITY <<< "$CHAIN_MUSCLES"
fi
UNSUPPORTED=(claude qwen aider)

# Output that means the muscle is present but cannot work. Discovery must never call such an
# agent ready, and run_one marks the run retryable so the chain fails over.
ERROR_PATTERN='429|quota exceeded|usage limit|insufficient credits|rate limit|too many requests|authentication required|auth(entication)? (failed|error)|invalid (api key|token|refresh token)|unauthorized|billing|not logged in|please sign in'

agent_command() {
  case "$1" in
    codex) printf 'codex' ;;
    opencode)
      if command -v opencode >/dev/null 2>&1; then printf 'opencode'; else printf 'npx'; fi
      ;;
    agy) printf 'agy' ;;
    *) printf '' ;;
  esac
}

version_of() { # agent -> prints version line on success
  local agent="$1" out rc
  case "$agent" in
    opencode)
      if command -v opencode >/dev/null 2>&1; then
        out="$(timeout 60 opencode --version 2>&1)"; rc=$?
      else
        out="$(timeout 120 npx -y opencode-ai --version 2>&1)"; rc=$?
      fi
      ;;
    *)
      local bin; bin="$(agent_command "$agent")"
      [[ -n "$bin" ]] || return 1
      out="$(timeout 60 "$bin" --version 2>&1)"; rc=$?
      ;;
  esac
  # A version probe only counts when it succeeded and did not report an error condition.
  [[ $rc -eq 0 ]] || return 1
  printf '%s' "$out" | grep -qiE "$ERROR_PATTERN" && return 1
  local first; first="$(printf '%s' "$out" | head -1 | tr -d '\r')"
  [[ -n "$first" ]] || return 1
  printf '%s' "$first"
}

probe_of() { # agent -> prints a short reply on success, costs one model request
  local agent="$1" out rc
  case "$agent" in
    codex) out="$(timeout 180 codex exec --sandbox read-only 'Reply with the single word OK' 2>&1)"; rc=$? ;;
    opencode)
      if command -v opencode >/dev/null 2>&1; then
        out="$(timeout 180 opencode run 'Reply with the single word OK' 2>&1)"; rc=$?
      else
        out="$(timeout 180 npx -y opencode-ai run 'Reply with the single word OK' 2>&1)"; rc=$?
      fi
      ;;
    agy) out="$(timeout 180 agy -p 'Reply with the single word OK' 2>&1)"; rc=$? ;;
    *) return 1 ;;
  esac
  [[ $rc -eq 0 ]] || return 1
  printf '%s' "$out" | grep -qiE "$ERROR_PATTERN" && return 1
  # Require a standalone OK so a message that merely contains the letters ok cannot pass.
  printf '%s' "$out" | grep -qE '(^|[[:space:]])OK([[:space:]]|$)' || return 1
  printf 'ok'
}

discover() {
  local deep="${1:-}"
  echo "== discovery (probe: $([[ "$deep" == "--probe" ]] && echo yes || echo no)) =="
  local json="$LOGS/discovery.json" tsv="$LOGS/.discovery.tsv"
  local agent status version reason
  local -a ready=() unverified=() blocked=() missing=() unsupported=()
  : > "$tsv"
  for agent in "${PRIORITY[@]}" "${UNSUPPORTED[@]}"; do
    status="missing"; version=""; reason="binary not on PATH"
    if [[ " ${UNSUPPORTED[*]} " == *" $agent "* ]]; then
      if command -v "$agent" >/dev/null 2>&1; then
        status="unsupported"; reason="no adapter in this harness"
      fi
    elif command -v "$(agent_command "$agent")" >/dev/null 2>&1; then
      if version="$(version_of "$agent")"; then
        status="unverified"; reason="version probe passed, sign-in not checked"
        if [[ "$deep" == "--probe" ]]; then
          if probe_of "$agent" >/dev/null; then
            status="ready"; reason="probe answered OK"
          else
            status="blocked"; reason="probe did not answer OK"
          fi
        fi
      else
        status="blocked"; reason="version probe failed or reported a quota or auth error"
      fi
    fi
    case "$status" in
      ready) ready+=("$agent") ;;
      unverified) unverified+=("$agent") ;;
      blocked) blocked+=("$agent") ;;
      unsupported) unsupported+=("$agent") ;;
      missing) missing+=("$agent") ;;
    esac
    printf '  %s: %s%s\n' "$agent" "$status" "${reason:+ - $reason}"
    printf '%s\t%s\t%s\t%s\n' "$agent" "$status" "$version" "$reason" >> "$tsv"
  done
  python3 - "$tsv" "$json" "$([[ "$deep" == "--probe" ]] && echo true || echo false)" <<'PYEOF'
import json, sys, datetime
tsv, out, deep = sys.argv[1], sys.argv[2], sys.argv[3] == "true"
agents = []
for line in open(tsv):
    line = line.rstrip("\n")
    if not line:
        continue
    name, status, version, reason = line.split("\t")
    agents.append({"name": name, "status": status, "version": version, "reason": reason})
json.dump({"detected_at": datetime.datetime.now().isoformat(timespec="seconds"),
           "deep": deep, "agents": agents}, open(out, "w"), indent=2)
PYEOF
  rm -f "$tsv"
  echo "  ready: ${ready[*]:-none}"
  echo "  unverified: ${unverified[*]:-none}"
  echo "  blocked: ${blocked[*]:-none}"
  echo "  unsupported: ${unsupported[*]:-none}"
  echo "  missing: ${missing[*]:-none}"
  echo "  -> $json"
}

status_write() { # agent part task started ended exit state
  local agent="$1" part="$2" task="$3" started="$4" ended="$5" code="$6" state="$7"
  local f="$LOGS/$agent.status.json"
  # The task is a multi-line brief, so it must be flattened and JSON-escaped. A raw newline
  # here produced an unparsable status file the first time a real dispatch ran.
  python3 - "$f" "$agent" "$part" "$task" "$started" "$ended" "$code" "$state" <<'PYEOF'
import json, sys
f, agent, part, task, started, ended, code, state = sys.argv[1:9]
task = " ".join(task.split())[:400]
rec = {"agent": agent, "part": part, "task": task, "started": started, "ended": ended,
       "duration_s": round(float(ended) - float(started), 1), "exit": int(code), "state": state}
json.dump(rec, open(f, "w"), indent=2)
PYEOF
}

run_one() { # agent task part -> exit code
  local agent="$1" task="$2" part="$3"
  local bin start end rc state log
  bin="$(agent_command "$agent")"
  if [[ -z "$bin" ]] || ! command -v "$bin" >/dev/null 2>&1; then
    echo "SKIP $agent (not installed)"
    return 127
  fi
  log="$LOGS/$agent.log"
  # Only this attempt's output may decide the state. The log is append-only, so remember
  # where it ended: an error from an earlier attempt must not mark a later good run retryable.
  local offset=0 attempt
  [[ -f "$log" ]] && offset=$(wc -c < "$log")
  start=$(date +%s)
  echo "--- $agent :: $part :: $(date -Is) ---" | tee -a "$log"
  case "$agent" in
    codex) codex exec --sandbox workspace-write "$task" >>"$log" 2>&1 ;;
    opencode)
      if command -v opencode >/dev/null 2>&1; then
        opencode run "$task" >>"$log" 2>&1
      else
        npx -y opencode-ai run "$task" >>"$log" 2>&1
      fi
      ;;
    agy) agy -p "$task" >>"$log" 2>&1 ;;
    *)
      end=$(date +%s)
      status_write "$agent" "$part" "$task" "$start" "$end" 127 "no-adapter"
      return 127
      ;;
  esac
  rc=$?; end=$(date +%s)
  attempt="$(mktemp "$LOGS/.$agent.attempt.XXXXXX")"
  tail -c +$((offset + 1)) "$log" > "$attempt" 2>/dev/null || :
  state="ok"
  if grep -qiE "$ERROR_PATTERN" "$attempt"; then
    # Free text is not a reliable failure signal on its own: a muscle that reads the repo
    # prints code and diffs that contain the very words this pattern looks for, and the first
    # real codex dispatch was marked retryable for a README line that said "quota error".
    # A failing run is retryable wherever it says so. A zero-exit run is retryable only when
    # the message is in its final lines, where a CLI prints its fatal error.
    if [[ $rc -ne 0 ]]; then
      state="retryable"
    else
      local last_lines
      last_lines="$(tail -n 6 "$attempt" | sed 's/\x1b\[[0-9;]*[A-Za-z]//g' | grep -v '^[[:space:]]*$' | tail -n 1 || true)"
      if printf '%s' "$last_lines" | grep -qiE "$ERROR_PATTERN"; then
        state="retryable"
      fi
    fi
  fi
  rm -f "$attempt"
  [[ $rc -ne 0 && "$state" == "ok" ]] && state="failed"
  # A clean exit is not a delivery. opencode exited 0 after a rejected tool call and left the
  # worktree untouched, and the chain counted that as delivered. Set CHAIN_REQUIRE_CHANGES=1
  # for real work dispatches; the stub muscles in the self-test change nothing on purpose.
  if [[ $rc -eq 0 && "$state" == "ok" && "${CHAIN_REQUIRE_CHANGES:-0}" == "1" ]] &&
     git rev-parse --is-inside-work-tree >/dev/null 2>&1; then
    [[ -n "$(git status --porcelain)" ]] || state="retryable"
  fi
  status_write "$agent" "$part" "$task" "$start" "$end" "$rc" "$state"
  echo "$agent -> exit=$rc state=$state ($((end - start))s)"
  # Delivery depends on the classified state, not only the exit code: a muscle can print a
  # quota or auth error and still exit 0, and that must fail over rather than count as done.
  [[ "$state" == "ok" ]] || return 75
  return $rc
}

dispatch() { # task [part]
  local task="$1" part="${2:-general}" a rc
  for a in "${PRIORITY[@]}"; do
    run_one "$a" "$task" "$part"; rc=$?
    if [[ $rc -eq 0 ]]; then echo "RESULT: $a delivered"; return 0; fi
    if [[ $rc -eq 127 ]]; then continue; fi
    echo "failover: $a did not deliver (rc=$rc), trying the next muscle"
  done
  echo "RESULT: no muscle delivered, the item needs the brain"; return 1
}

verify() { # [test command...]
  echo "== verification =="
  git status --porcelain=v1 | sed 's/^/  /'
  echo "-- diffstat"; git diff --stat | sed 's/^/  /'
  if [[ $# -gt 0 ]]; then echo "-- tests: $*"; "$@"; fi
}

annotate() { # agent pr [note]
  local agent="$1" pr="$2" note="${3:-}" f="$LOGS/$1.status.json"
  [[ -f "$f" ]] || { echo "no status file for $agent: $f" >&2; return 1; }
  python3 - "$f" "$pr" "$note" <<'PYEOF'
import json, sys
f, pr, note = sys.argv[1], sys.argv[2], sys.argv[3]
d = json.load(open(f))
d["pr"] = pr
if note:
    d["note"] = note
json.dump(d, open(f, "w"), indent=2)
print(f"{f}: pr={pr}")
PYEOF
}

dashboard() {
  python3 - "$LOGS" "$ROOT/mission-control.html" <<'PY'
import glob, html, json, datetime, sys
logs, out = sys.argv[1], sys.argv[2]
rows = ""
for f in sorted(glob.glob(f"{logs}/*.status.json")):
    d = json.load(open(f))
    colour = {"ok": "#1a7f37", "retryable": "#9a6700", "failed": "#cf222e"}.get(d.get("state"), "#57606a")
    rows += ("<tr><td>{}</td><td>{}</td><td>{}</td><td>{}s</td>"
             "<td style='color:{}'>{}</td><td>{}</td><td>{}</td></tr>\n").format(
        html.escape(str(d.get("agent"))), html.escape(str(d.get("part"))),
        html.escape(str(d.get("task", ""))[:90]), d.get("duration_s"),
        colour, html.escape(str(d.get("state"))), d.get("exit"),
        html.escape(str(d.get("pr") or "-")))
disc = {"agents": []}
files = glob.glob(f"{logs}/discovery.json")
if files:
    disc = json.load(open(files[0]))
by = {}
for a in disc.get("agents", []):
    by.setdefault(a.get("status", "unknown"), []).append(a["name"])
lines = "".join(f"<b>{html.escape(k)}:</b> {html.escape(', '.join(v))}<br>" for k, v in sorted(by.items()))
open(out, "w").write(f"""<!doctype html><meta charset=utf-8><title>Mission Control</title>
<style>body{{font:14px system-ui;margin:24px}}table{{border-collapse:collapse}}td,th{{border:1px solid #d0d7de;padding:6px 10px;text-align:left}}</style>
<h2>Mission Control - agent chain</h2>
<p>generated {datetime.datetime.now().isoformat(timespec='seconds')}</p>
<p>{lines or '<b>discovery:</b> not run'}</p>
<table><tr><th>agent</th><th>part</th><th>task</th><th>duration</th><th>state</th><th>exit</th><th>PR</th></tr>
{rows}</table>""")
print(f"dashboard -> {out}")
PY
}

queue_op() { # add|next|set|list ...
  python3 - "$QF" "$@" <<'PY'
import json, os, sys, time, uuid
qf, op, a = sys.argv[1], sys.argv[2], sys.argv[3:]
rows = [json.loads(l) for l in open(qf) if l.strip()] if os.path.exists(qf) else []
def save():
    tmp = qf + ".tmp"
    open(tmp, "w").write("".join(json.dumps(r) + "\n" for r in rows))
    os.replace(tmp, qf)
if op == "add":
    # Two enqueues inside the same second used to share an id, and `set` then moved both
    # rows. The id has to be unique per item, not per second.
    i = f"{time.time_ns()}-{uuid.uuid4().hex[:6]}"
    rows.append({"id": i, "part": a[1] if len(a) > 1 else "general",
                 "task": a[0], "state": "queued", "attempts": 0, "by": "", "note": ""})
    save(); print(i)
elif op == "next":
    for r in rows:
        if r["state"] == "queued":
            print(json.dumps(r)); break
elif op == "set":
    for r in rows:
        if r["id"] == a[0]:
            r["state"] = a[1]
            r["by"] = a[2] if len(a) > 2 else r["by"]
            r["note"] = a[3] if len(a) > 3 else r["note"]
            r["attempts"] += 1
    save()
elif op == "list":
    for r in rows:
        print(r["id"], r["state"], r["part"], r["by"], r["task"][:70])
PY
}

run_next() {
  local row id task part
  row="$(queue_op next)"
  [[ -z "$row" ]] && { echo "queue empty"; return 0; }
  id="$(printf '%s' "$row" | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')"
  task="$(printf '%s' "$row" | python3 -c 'import json,sys;print(json.load(sys.stdin)["task"])')"
  part="$(printf '%s' "$row" | python3 -c 'import json,sys;print(json.load(sys.stdin)["part"])')"
  queue_op set "$id" running muscles
  if dispatch "$task" "$part"; then
    queue_op set "$id" delivered muscles "review the diff, then merge"
  else
    queue_op set "$id" needs-brain brain "every muscle out or failed; the dispatcher does it by hand"
  fi
}

review_prep() { # pr number
  local n="$1" repo dir
  repo="$(git remote get-url origin 2>/dev/null | sed -E 's#.*[:/]([^/]+/[^/]+?)(\.git)?$#\1#')"
  dir="$LOGS/reviews"; mkdir -p "$dir"
  curl -fsS -H "Accept: application/vnd.github.v3.diff" \
    "https://api.github.com/repos/$repo/pulls/$n" > "$dir/pr$n.diff" || return 1
  {
    echo "You are reviewing a pull request diff. List concrete bugs, unsafe behaviour,"
    echo "idempotency problems and anything that fails on a fresh machine, ranked by"
    echo "severity, at most 8 points, then a verdict: merge or fix first. Quote lines."
    echo
    echo '```diff'
    cat "$dir/pr$n.diff"
    echo '```'
  } > "$dir/pr$n.review-prompt.txt"
  echo "prompt ready: $dir/pr$n.review-prompt.txt"
}

case "${1:-}" in
  discover) shift; discover "${1:-}" ;;
  dispatch) shift; dispatch "$@" ;;
  verify) shift; verify "$@" ;;
  dashboard) dashboard ;;
  annotate) shift; annotate "$@" ;;
  enqueue) shift; queue_op add "$@" ;;
  queue) queue_op list ;;
  run-next) run_next ;;
  done) shift; queue_op set "$1" done "${2:-brain}" "${3:-}" ;;
  review-prep) shift; review_prep "$1" ;;
  *)
    echo "usage: $0 {discover [--probe]|dispatch <task> [part]|verify [cmd...]|dashboard|annotate <agent> <pr> [note]|enqueue <task> [part]|queue|run-next|done <id> [by] [note]|review-prep <pr>}"
    exit 2
    ;;
esac
