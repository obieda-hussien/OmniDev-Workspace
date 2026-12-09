#!/usr/bin/env bash
# Self-test for scripts/omni-chain/agent-chain.sh, using stub muscles only.
#
# It proves the parts that do not need a real agent or a network: a quota or auth message is
# never reported as a ready agent, the failover loop walks the priority list and records one
# status file per attempt, the dashboard renders those rows, and a muscle that is excluded or
# that changes nothing is never counted as a delivery.
#
# Every case pins its muscle list with CHAIN_MUSCLES so the tests do not depend on the default
# order. Case 1 proves an excluded muscle is never probed, which is how codex is kept out of live
# dispatch while its usage cap holds.
#
# Usage: scripts/omni-chain/test-agent-chain.sh
set -uo pipefail
here="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
chain="$here/agent-chain.sh"
tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
fail() { printf 'FAIL: %s\n' "$1" >&2; exit 1; }

mkdir -p "$tmp/bin" "$tmp/root"
# codex: present, and it must never be probed or run. If the harness touches it, it says so.
cat > "$tmp/bin/codex" <<'EOF'
#!/bin/sh
echo "codex was executed"
exit 0
EOF
# agy: a clean version, but the sign-in is broken. Only a probe may tell.
cat > "$tmp/bin/agy" <<'EOF'
#!/bin/sh
case "$1" in
  --version) echo "agy 0.9.1"; exit 0 ;;
  *) echo "authentication failed: please sign in again" >&2; exit 1 ;;
esac
EOF
# opencode: works.
cat > "$tmp/bin/opencode" <<'EOF'
#!/bin/sh
case "$1" in
  --version) echo "1.2.3"; exit 0 ;;
  *) echo "OK"; exit 0 ;;
esac
EOF
chmod +x "$tmp/bin/"*

run() { CHAIN_MUSCLES="${TEST_MUSCLES:-opencode agy}" CHAIN_ROOT="$tmp/root" CHAIN_PATH="$tmp/bin:$PATH" bash "$chain" "$@"; }

# 1. Discovery covers the muscles it is given and the unsupported tools, and never touches a
# muscle that CHAIN_MUSCLES excluded.
out="$(run discover)"
printf '%s\n' "$out" | grep -q 'opencode: unverified' || fail "opencode was not reported as unverified: $out"
printf '%s\n' "$out" | grep -q 'agy: unverified' || fail "a clean version was not reported as unverified: $out"
printf '%s\n' "$out" | grep -q 'claude: missing' || fail "a missing agent was not reported as missing: $out"
printf '%s\n' "$out" | grep -q 'codex' && fail "codex was reported, so it was probed: $out"
[[ ! -f "$tmp/root/.agent-logs/codex.status.json" ]] || fail "codex was attempted during discovery"

# 2. A deep probe separates a working sign-in from a broken one.
out="$(run discover --probe)"
printf '%s\n' "$out" | grep -q 'opencode: ready' || fail "a working sign-in was not reported as ready: $out"
printf '%s\n' "$out" | grep -q 'agy: blocked' || fail "a broken sign-in was reported as ready: $out"
python3 - "$tmp/root/.agent-logs/discovery.json" <<'PY' || exit 1
import json, sys
d = json.load(open(sys.argv[1]))
by = {a["name"]: a["status"] for a in d["agents"]}
assert by["agy"] == "blocked", by
assert by["opencode"] == "ready", by
assert by["claude"] == "missing", by
assert "codex" not in by, by
PY

# 3. Failover walks the priority list and records every attempt.
out="$(run dispatch "prove the chain" selftest)"
printf '%s\n' "$out" | grep -q 'RESULT: agy delivered' && fail "the broken agy stub was counted as a delivery: $out"
printf '%s\n' "$out" | grep -q 'RESULT: opencode delivered' || fail "failover did not reach the working muscle: $out"
grep -q '"state": "ok"' "$tmp/root/.agent-logs/opencode.status.json" || fail "opencode was not recorded as ok"
[[ ! -f "$tmp/root/.agent-logs/codex.status.json" ]] || fail "codex was attempted"

# 4. The dashboard renders one row per attempt, and names the PR once annotated.
run annotate opencode 499 > /dev/null || fail "annotate failed"
run dashboard > /dev/null || fail "dashboard failed"
rows="$(grep -c '<tr><td>' "$tmp/root/mission-control.html")"
[[ "$rows" -eq 1 ]] || fail "dashboard shows $rows rows, expected 1"
grep -q 'opencode' "$tmp/root/mission-control.html" || fail "dashboard does not name the delivering agent"
grep -q '499' "$tmp/root/mission-control.html" || fail "dashboard does not name the pull request"

# 4b. A multi-line brief must still produce a parsable status file.
out="$(run dispatch "$(printf 'line one\nline two\nline three')" multiline)"
python3 - "$tmp/root/.agent-logs/opencode.status.json" <<'PYCHK' || exit 1
import json, sys
d = json.load(open(sys.argv[1]))
assert d["part"] == "multiline", d
assert "\n" not in d["task"], d["task"]
PYCHK

# 5. Every muscle blocked means the item goes to the brain instead of being dropped.
mkdir -p "$tmp/bin2"
printf '#!/bin/sh\necho "invalid api key" >&2\nexit 1\n' > "$tmp/bin2/opencode"
printf '#!/bin/sh\necho "authentication failed" >&2\nexit 1\n' > "$tmp/bin2/agy"
chmod +x "$tmp/bin2/"*
out="$(CHAIN_MUSCLES="opencode agy" CHAIN_ROOT="$tmp/root2" CHAIN_PATH="$tmp/bin2:$PATH" bash "$chain" dispatch "no muscle can do this" dead)"
printf '%s\n' "$out" | grep -q 'needs the brain' || fail "a fully blocked chain did not escalate: $out"

# 6. A muscle that prints a quota error but exits 0 is not a delivery: the chain must fail
# over, and the queued item must not be marked delivered.
mkdir -p "$tmp/bin3" "$tmp/root3"
printf '#!/bin/sh\necho "Error: 429 quota exceeded for this account"\nexit 0\n' > "$tmp/bin3/opencode"
printf '#!/bin/sh\ncase "$1" in --version) echo "0.9"; exit 0 ;; *) echo "OK"; exit 0 ;; esac\n' > "$tmp/bin3/agy"
chmod +x "$tmp/bin3/"*
run3() { CHAIN_MUSCLES="${TEST_MUSCLES:-opencode agy}" CHAIN_ROOT="$tmp/root3" CHAIN_PATH="$tmp/bin3:$PATH" bash "$chain" "$@"; }
id="$(run3 enqueue "quota-with-zero-exit" zeroexit)"
out="$(run3 run-next)"
printf '%s\n' "$out" | grep -q 'RESULT: agy delivered' || fail "a zero-exit quota error did not fail over: $out"
grep -q '"state": "retryable"' "$tmp/root3/.agent-logs/opencode.status.json" || fail "the zero-exit quota error was not recorded retryable"
run3 queue | grep -q "^$id delivered" || fail "the item was not delivered by the muscle that worked: $(run3 queue)"

# 7. A queue id must be unique per item, not per second: two immediate enqueues, one run.
a="$(run3 enqueue "first item" t)"; b="$(run3 enqueue "second item" t)"
[[ "$a" != "$b" ]] || fail "two enqueues in the same second shared the id $a"
run3 run-next > /dev/null || fail "run-next failed for the first of two queued items"
run3 queue | grep -q "^$b queued" || fail "the second item was consumed by the first run: $(run3 queue)"

# 8. Only the current attempt's output classifies the run: an old error in the log must not
# mark a later good attempt retryable.
printf '#!/bin/sh\ncase "$1" in --version) echo "1.2"; exit 0 ;; *) echo "Error: 429 quota exceeded"; exit 0 ;; esac\n' > "$tmp/bin3/opencode"
chmod +x "$tmp/bin3/opencode"
run3 dispatch "first attempt fails" twice > /dev/null
printf '#!/bin/sh\ncase "$1" in --version) echo "1.2"; exit 0 ;; *) echo "OK"; exit 0 ;; esac\n' > "$tmp/bin3/opencode"
chmod +x "$tmp/bin3/opencode"
out="$(run3 dispatch "second attempt works" twice)"
printf '%s\n' "$out" | grep -q 'RESULT: opencode delivered' || fail "a recovered muscle was not used again: $out"
grep -q '"state": "ok"' "$tmp/root3/.agent-logs/opencode.status.json" || fail "an earlier attempt's error leaked into the new attempt's state"

# 9. A muscle that reads code containing an error string is not failing: only the final
# lines of a zero-exit run decide, so a transcript that quotes "429 quota exceeded" and then
# ends with DONE must be recorded ok and deliver.
printf '#!/bin/sh\ncase "$1" in --version) echo "1.2"; exit 0 ;; esac\nprintf "%%s\\n" "test-agent-chain.sh:21: echo Error: 429 quota exceeded for this account" "reading the harness" "DONE"\nexit 0\n' > "$tmp/bin3/opencode"
chmod +x "$tmp/bin3/opencode"
out="$(run3 dispatch "quotes an error string but works" quotes)"
printf '%s\n' "$out" | grep -q 'RESULT: opencode delivered' || fail "a clean run that quoted an error string did not deliver: $out"
grep -q '"state": "ok"' "$tmp/root3/.agent-logs/opencode.status.json" || fail "a clean run was marked retryable for text it printed"

# 10. A clean exit that leaves the worktree untouched is not a delivery when the caller asks
# for changes: a rejected tool call exits 0 and changed nothing, and the chain must fail over.
mkdir -p "$tmp/bin4" "$tmp/root4" "$tmp/repo4"
printf '#!/bin/sh\ncase "$1" in --version) echo "1.2"; exit 0 ;; *) echo "nothing to do"; exit 0 ;; esac\n' > "$tmp/bin4/opencode"
printf '#!/bin/sh\ncase "$1" in --version) echo "0.9"; exit 0 ;; *) echo "wrote a file" > out.txt; exit 0 ;; esac\n' > "$tmp/bin4/agy"
chmod +x "$tmp/bin4/"*
(cd "$tmp/repo4" && git init -q . && git config user.email t@example.com && git config user.name t && : > seed.txt && git add seed.txt && git commit -qm seed)
out="$(cd "$tmp/repo4" && CHAIN_MUSCLES="opencode agy" CHAIN_REQUIRE_CHANGES=1 CHAIN_ROOT="$tmp/root4" CHAIN_PATH="$tmp/bin4:$PATH" bash "$chain" dispatch "change something" needschange)"
printf '%s\n' "$out" | grep -q 'RESULT: agy delivered' || fail "an empty run was not failed over: $out"
grep -q '"state": "retryable"' "$tmp/root4/.agent-logs/opencode.status.json" || fail "an empty run was recorded as ok"

# 11. CHAIN_MUSCLES narrows the chain: a muscle that is not named must never be attempted, so a
# provider account can be taken out of service without editing the script.
mkdir -p "$tmp/bin5" "$tmp/root5"
printf '#!/bin/sh\ncase "$1" in --version) echo "1.2"; exit 0 ;; *) echo "opencode ran" > ran-opencode.txt; exit 0 ;; esac\n' > "$tmp/bin5/opencode"
printf '#!/bin/sh\ncase "$1" in --version) echo "0.9"; exit 0 ;; *) echo "wrote a file" > out.txt; exit 0 ;; esac\n' > "$tmp/bin5/agy"
chmod +x "$tmp/bin5/"*
out="$(cd "$tmp/repo4" && CHAIN_MUSCLES="agy" CHAIN_ROOT="$tmp/root5" CHAIN_PATH="$tmp/bin5:$PATH" bash "$chain" dispatch "only agy may run" nomuscle)"
printf '%s\n' "$out" | grep -q 'RESULT: agy delivered' || fail "a narrowed chain did not reach the allowed muscle: $out"
[[ ! -f "$tmp/root5/.agent-logs/opencode.status.json" ]] || fail "a muscle excluded by CHAIN_MUSCLES was attempted"
[[ ! -f "$tmp/repo4/ran-opencode.txt" ]] || fail "the excluded muscle's binary was executed"

printf 'self-test: ok\n'
