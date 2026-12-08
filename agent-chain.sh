#!/usr/bin/env bash
# Brain & Muscles orchestration harness - Linux/bash port of the spec's run-muscle.ps1.
set -uo pipefail
ROOT="${CHAIN_ROOT:-$PWD}"
export PATH="${CHAIN_PATH:-$HOME/.local/bin:$PATH}"
LOGS="$ROOT/.agent-logs"; mkdir -p "$LOGS"

declare -A CMD=(
  [codex]="codex exec --sandbox workspace-write"
  [claude]="claude -p"
  [opencode]="npx -y opencode-ai run"
  [agy]="agy -p"
  [qwen]="qwen -p"
  [aider]="aider --yes-always --message"
)
PRIORITY=(codex claude opencode agy qwen aider)

discover() {
  echo "== discovery =="
  local found=()
  for a in "${PRIORITY[@]}"; do
    local bin="${CMD[$a]%% *}" v=""
    if [[ "$a" == "opencode" ]]; then
      if npx -y opencode-ai --version >/dev/null 2>&1; then v=$(npx -y opencode-ai --version 2>/dev/null | tail -1); fi
    elif command -v "$bin" >/dev/null 2>&1; then
      v=$("$bin" --version 2>&1 | head -1 | tr -d '\r')
    fi
    if [[ -n "$v" ]]; then
      echo "  $a: installed ($v)"
      found+=("$a")
    else
      echo "  $a: missing"
    fi
  done
  printf '%s\n' "${found[@]}" > "$LOGS/detected.txt"
  python3 - "$LOGS" "${found[@]}" <<'PY'
import json,sys,datetime
logs=sys.argv[1]; found=sys.argv[2:]
json.dump({"detected_at":datetime.datetime.now().isoformat(timespec="seconds"),
           "agents":[{"name":a,"installed":True} for a in found],
           "missing":[a for a in ["codex","claude","opencode","agy","qwen","aider"] if a not in found]},
          open(f"{logs}/discovery.json","w"),indent=2)
PY
  echo "  -> $LOGS/discovery.json"
}

status_write() { # agent part task started ended exit reason
  python3 - "$LOGS" "$@" <<'PY'
import json,sys,os,datetime
logs,agent,part,task,started,ended,code,reason=sys.argv[1:9]
p=f"{logs}/{agent}.status.json"
rec={"agent":agent,"part":part,"task":task,"started":started,"ended":ended,
     "duration_s":round(float(ended)-float(started),1),"exit":int(code),"state":reason}
json.dump(rec,open(p,"w"),indent=2)
PY
}

run_one() { # agent task part -> exit code
  local agent="$1" task="$2" part="$3"
  local bin="${CMD[$agent]%% *}"
  command -v "$bin" >/dev/null 2>&1 || { echo "SKIP $agent (not installed)"; return 127; }
  local log="$LOGS/$agent.log" start end
  start=$(date +%s)
  echo "--- $agent :: $part :: $(date -Is) ---" | tee -a "$log"
  if [[ "$agent" == "opencode" ]]; then
    npx -y opencode-ai run "$task" >>"$log" 2>&1
  elif [[ "$agent" == "codex" ]]; then
    codex exec --sandbox workspace-write "$task" >>"$log" 2>&1
  elif [[ "$agent" == "agy" ]]; then
    agy -p "$task" >>"$log" 2>&1
  else
    echo "no adapter for $agent" >>"$log"; end=$(date +%s); status_write "$agent" "$part" "$task" "$start" "$end" 127 "no-adapter"; return 127
  fi
  local rc=$?; end=$(date +%s)
  local state="ok"
  if grep -qiE '429|quota exceeded|usage limit|insufficient credits|authentication required|auth(entication)? (failed|error)|billing' "$log"; then state="retryable"; fi
  [[ $rc -ne 0 && "$state" == "ok" ]] && state="failed"
  status_write "$agent" "$part" "$task" "$start" "$end" "$rc" "$state"
  echo "$agent -> exit=$rc state=$state ($(echo "$end $start" | awk '{printf "%.1f", $1-$2}')s)"
  return $rc
}

dispatch() { # task part
  local task="$1" part="${2:-general}"
  for a in "${PRIORITY[@]}"; do
    run_one "$a" "$task" "$part"; local rc=$?
    if [[ $rc -eq 0 ]]; then echo "RESULT: $a delivered"; return 0; fi
    if [[ $rc -eq 127 ]]; then continue; fi
    echo "failover: $a did not deliver (rc=$rc), trying next muscle"
  done
  echo "RESULT: no muscle delivered -> escalating to the brain (last link)"; return 1
}

# ---- persistent queue; survives runs and clone wipes (lives in $QDIR, not the clone) ----
QDIR="${CHAIN_QUEUE:-$HOME/omni-chain/queue}"; mkdir -p "$QDIR"; QF="$QDIR/queue.jsonl"; touch "$QF"
qpy() { python3 - "$QF" "$@" <<'PY'
import json,sys,time,os
qf,op=sys.argv[1],sys.argv[2]; a=sys.argv[3:]
rows=[json.loads(l) for l in open(qf) if l.strip()]
def save():
    t=qf+".tmp"; open(t,"w").write("".join(json.dumps(r)+"\n" for r in rows)); os.replace(t,qf)
if op=="add":
    i=str(int(time.time()));
    rows.append({"id":i,"part":a[1] if len(a)>1 else "general","task":a[0],"state":"queued","attempts":0,"by":"","note":""}); save(); print(i)
elif op=="next":
    for r in rows:
        if r["state"]=="queued": print(json.dumps(r)); break
elif op=="set":
    for r in rows:
        if r["id"]==a[0]:
            r["state"]=a[1]; r["by"]=a[2] if len(a)>2 else r["by"]; r["note"]=a[3] if len(a)>3 else r["note"]; r["attempts"]+=1
    save()
elif op=="list":
    for r in rows: print(r["id"],r["state"],r["part"],r["by"],r["task"][:70])
PY
}
# run-next: take the first queued item through the muscle chain. If every muscle fails/exhausted,
# the item becomes state=needs-brain (never dropped); the brain (dispatcher agent, then main) does it by hand.
run_next() {
  local row id task part; row=$(qpy next); [[ -z "$row" ]] && { echo "queue empty"; return 0; }
  id=$(echo "$row" | python3 -c 'import json,sys;print(json.load(sys.stdin)["id"])')
  task=$(echo "$row" | python3 -c 'import json,sys;print(json.load(sys.stdin)["task"])')
  part=$(echo "$row" | python3 -c 'import json,sys;print(json.load(sys.stdin)["part"])')
  qpy set "$id" running muscles
  if dispatch "$task" "$part"; then qpy set "$id" delivered muscles "verify then merge"; else qpy set "$id" needs-brain brain "all muscles out or failed; do by hand"; fi
}

verify() { # test command
  echo "== verification =="
  git status --porcelain=v1 | sed 's/^/  /'
  echo "-- diffstat"; git diff --stat | sed 's/^/  /'
  if [[ $# -gt 0 ]]; then echo "-- tests: $*"; "$@"; fi
}

dashboard() {
  python3 - "$LOGS" "$ROOT/mission-control.html" <<'PY'
import json,glob,sys,html,datetime
logs,out=sys.argv[1],sys.argv[2]
rows=""
for f in sorted(glob.glob(f"{logs}/*.status.json")):
    d=json.load(open(f))
    colour={"ok":"#1a7f37","retryable":"#9a6700","failed":"#cf222e"}.get(d["state"],"#57606a")
    rows+=f"<tr><td>{html.escape(d['agent'])}</td><td>{html.escape(d['part'])}</td><td>{html.escape(d['task'][:90])}</td><td>{d['duration_s']}s</td><td style='color:{colour}'>{d['state']}</td><td>{d['exit']}</td></tr>\n"
disc=json.load(open(f"{logs}/discovery.json")) if glob.glob(f"{logs}/discovery.json") else {"agents":[],"missing":[]}
det=", ".join(a["name"] for a in disc["agents"]) or "none"
miss=", ".join(disc["missing"]) or "none"
open(out,"w").write(f"""<!doctype html><meta charset=utf-8><title>Mission Control</title>
<style>body{{font:14px system-ui;margin:24px}}table{{border-collapse:collapse}}td,th{{border:1px solid #d0d7de;padding:6px 10px;text-align:left}}</style>
<h2>Mission Control - agent chain</h2>
<p>generated {datetime.datetime.now().isoformat(timespec='seconds')}</p>
<p><b>detected:</b> {html.escape(det)}<br><b>missing:</b> {html.escape(miss)}</p>
<table><tr><th>agent</th><th>part</th><th>task</th><th>duration</th><th>state</th><th>exit</th></tr>
{rows}</table>""")
print(f"dashboard -> {out}")
PY
}

case "${1:-}" in
  discover) discover ;;
  dispatch) shift; dispatch "$@" ;;
  verify) shift; verify "$@" ;;
  dashboard) dashboard ;;
  enqueue) shift; qpy add "$@"; ~/omni-chain/state-sync.sh push >/dev/null 2>&1 || echo "warn: state push failed" ;;
  queue) qpy list ;;
  review-prep) shift; n="$1"; mkdir -p ~/omni-chain/reviews
    curl -s -H "Accept: application/vnd.github.v3.diff" "https://api.github.com/repos/obieda-hussien/OmniDev-Workspace/pulls/$n" > ~/omni-chain/reviews/pr$n.diff
    { echo "You are a code reviewer giving a second opinion on a pull request diff. List concrete bugs, unsafe behavior, idempotency problems and anything that fails on a fresh machine, ranked by severity, max 8 points, then a verdict: merge / fix first. Quote lines."; echo; echo '```diff'; cat ~/omni-chain/reviews/pr$n.diff; echo '```'; } > ~/omni-chain/reviews/pr$n.claude-prompt.txt
    echo "prompt ready: ~/omni-chain/reviews/pr$n.claude-prompt.txt (claude.ai review runs in the cloud browser; Claude is reviewer only, never a writer)" ;;
  run-next) ~/omni-chain/state-sync.sh pull >/dev/null 2>&1 || true; run_next; ~/omni-chain/state-sync.sh push >/dev/null 2>&1 || echo "warn: state push failed" ;;
  done) shift; qpy set "$1" done "${2:-brain}" "${3:-}"; ~/omni-chain/state-sync.sh push >/dev/null 2>&1 || echo "warn: state push failed" ;;
  *) echo "usage: $0 {enqueue <task> [part]|queue|run-next|done <id> [by] [note]|discover|dispatch <task> [part]|verify [cmd...]|dashboard}"; exit 2 ;;
esac
