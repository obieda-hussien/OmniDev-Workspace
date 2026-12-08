#!/usr/bin/env bash
set -Eeuo pipefail
app="${1:?Pass installed debuggable app package}"
runner="${2:?Pass installed test package/runner}"
test_class="com.omnidev.workspace.taskstate.persistence.ResumeAfterKillTest"
adb shell run-as "$app" rm -f files/resume-kill-ready
adb shell am instrument -w -r -e class "$test_class" -e phase seed "$runner" > /tmp/omni-resume-seed.log 2>&1 &
seed_pid=$!
trap 'kill "$seed_pid" 2>/dev/null || true' EXIT
ready=false
for attempt in $(seq 1 60); do
  if adb shell run-as "$app" cat files/resume-kill-ready 2>/dev/null | tr -d '\r' | grep -Eq '^[0-9]+$'; then
    ready=true
    break
  fi
  sleep 1
done
if [[ "$ready" != true ]]; then cat /tmp/omni-resume-seed.log; exit 1; fi
adb shell am force-stop "$app"
wait "$seed_pid" || true
result=$(adb shell am instrument -w -r -e class "$test_class" -e phase verify "$runner")
printf '%s\n' "$result"
grep -q 'OK (1 test)' <<< "$result"
