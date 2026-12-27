#!/usr/bin/env bash
# Proves what actually happens at the notification-wake boundary, and reports the part
# that does not work instead of hiding it.
#
# Two experiments, same armed watch:
#   1. background the app, am kill (process death without the stopped state), then post.
#      This one is asserted: the killed-state wake must start a run, because it is the
#      state a user is actually in when Omni is killed by the system and a message arrives.
#   2. am force-stop, then a conversation notification from the stand-in com.whatsapp app.
#      force-stop leaves the package in Android's stopped state. This experiment runs on
#      whatever state is left and is reported, never asserted: if the listener does not
#      wake, that is the finding.
set -Eeuo pipefail

# Every adb call is bounded. The first run of this proof hung inside experiment 1 and
# consumed the job's 40 minute ceiling with no evidence, because a single adb call waited
# forever. A timeout turns that into a failure with a line number in the log.
adbq() { timeout 90 adb "$@"; }

# The seed instrumentation is the one adb call that legitimately runs for minutes: it starts the
# app, waits for the notification listener to bind, launches the stand-in and waits for its
# candidate. 90 seconds killed it mid-run on slower boots, so it gets its own bound.
SEED_TIMEOUT_SECONDS="${OMNI_SEED_TIMEOUT_SECONDS:-300}"

# Classifies each seed attempt so an emulator that never came up is never reported as an
# app that did not wake. Its own --self-test runs in Run Quality and at the top of this job.
source "$(dirname "${BASH_SOURCE[0]}")/wake-proof-bringup.sh"
bringup_file="${RUNNER_TEMP:-/tmp}/omni-wake-bringup.txt"

app=com.omnidev.workspace.norm
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
listener="$app/com.omnidev.workspace.data.tools.AgentNotificationService"
test_class=com.omnidev.workspace.data.autopilot.NotificationWakeAfterKillTest
record=no_backup/omni-notification-autopilot-v1.json
control=no_backup/omni-autopilot-control-v1.json
conversation=wake-after-kill

wait_for_property() {
  local property="$1" expected="$2" seconds="$3" value
  local deadline=$((SECONDS + seconds))
  while (( SECONDS < deadline )); do
    if value=$(timeout 5 adb shell getprop "$property" 2>/dev/null) &&
      [[ "${value//$'\r'/}" == "$expected" ]]; then
      return 0
    fi
    sleep 1
  done
  echo "::error::Timed out waiting for emulator property $property to become $expected" >&2
  exit 1
}

wait_for_emulator() {
  echo '--- waiting for the emulator to finish booting'
  timeout 90 adb wait-for-device || { echo '::error::adb wait-for-device failed or timed out' >&2; exit 1; }
  wait_for_property sys.boot_completed 1 180
  wait_for_property init.svc.bootanim stopped 90
  timeout 30 adb shell input keyevent 82 || { echo '::error::Failed to dismiss the emulator lock screen' >&2; exit 1; }
}

check_instrumentation() {
  local installed
  if ! installed=$(adbq shell pm list instrumentation); then
    echo '::error::Failed to list installed instrumentation' >&2
    exit 1
  fi
  if ! grep -Fxq "instrumentation:$runner (target=$app)" <<< "${installed//$'\r'/}"; then
    echo "::error::Required test instrumentation $runner is not installed for $app" >&2
    exit 1
  fi
}

pending_count() {
  # Counts stored wake events without decoding the whole record. An empty backlog is a
  # successful zero, not a failed grep: the force-stop experiment is allowed to find none.
  local raw
  raw=$(adbq shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r') || return 0
  printf '%s\n' "$raw" | grep -o '"digest"' | wc -l | tr -d ' ' || true
}

newest_wake_ms() {
  local raw
  raw=$(adbq shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r') || return 0
  printf '%s\n' "$raw" | grep -o '"timestamp":[0-9]*' | cut -d: -f2 | sort -n | tail -1 || true
}

app_pid() {
  adbq shell pidof "$app" 2>/dev/null | tr -d '\r' | awk '{print $1}' || true
}

logcat_file="${RUNNER_TEMP:-/tmp}/omni-wake-logcat.log"
print_evidence() {
  echo '--- notification listener binding'
  timeout 60 adb shell dumpsys notification --noredact | grep -i -A3 omni || true
  echo '--- listener, fixture and process logs'
  timeout 60 adb logcat -d -t 400 -s AgentNotifService StandInPost ActivityManager AndroidRuntime OmniWakeRun || true
  echo '--- full logcat captured during the run'
  timeout 30 adb logcat -d > "$logcat_file" 2>/dev/null || true
}
trap print_evidence EXIT

# Its own entry point, so the workflow can run it as a step of its own: a device that never
# offers UiAutomation then reads as "the device never offered UiAutomation" in the check list,
# not as a wake proof that failed.
if [[ "${1-}" == '--probe-uiautomation' ]]; then
  wait_for_emulator
  if ! probe_uiautomation; then
    uiautomation_unavailable_line
    printf 'the device never offered UiAutomation\n' > "$bringup_file"
    exit "$BRING_UP_EXIT"
  fi
  exit 0
fi

wait_for_emulator

# Assembled before the emulator boots. Norm is the flavor that carries the listener.
timeout 300 adb install -r -t app/build/outputs/apk/norm/debug/app-norm-debug.apk
timeout 300 adb install -r -t app/build/outputs/apk/androidTest/norm/debug/app-norm-debug-androidTest.apk
timeout 300 adb install -r -t -g whatsapp-stand-in/build/outputs/apk/debug/whatsapp-stand-in-debug.apk
check_instrumentation
adbq shell cmd notification allow_listener "$listener"

# Capture everything the app does, so a wedged run still leaves evidence in the artifact.
adbq logcat -c || true
: > "$logcat_file"
( timeout 3000 adb logcat >> "$logcat_file" 2>&1 & ) || true

echo '--- arming the watch from the app itself'
# One probe before the first seed: on a device that offers UiAutomation it costs a few seconds,
# and on one that does not it replaces a ninety-second crash with a named failure.
if ! probe_uiautomation; then
  uiautomation_unavailable_line
  printf 'the device never offered UiAutomation before the seed\n' > "$bringup_file"
  exit "$BRING_UP_EXIT"
fi
seed_ok=
for attempt in 1 2; do
  adbq shell am force-stop "$app" || true
  if [[ "${OMNI_WAKE_PROOF_FORCE_BRING_UP:-0}" == '1' ]]; then
    # Proves the bring-up signal is real rather than assumed: the exact text the emulator
    # produces when its UiAutomation never connects, pushed through the same classification
    # and the same exit path. Set only in a scratch run, never on a branch that merges.
    echo '  OMNI_WAKE_PROOF_FORCE_BRING_UP=1: reporting the bring-up failure on purpose'
    seed='INSTRUMENTATION_RESULT: shortMsg=Process crashed.'
    runtime='java.lang.IllegalStateException: UiAutomation not connected, UiAutomation@0[id=-1, flags=0]'
  else
    # The instrumentation gets its own bound, well above the test's own worst case (~50s of
    # internal waits before emulator slowness). The generic 90-second adb bound used to cover this
    # call too, and killing it mid-run produced a teardown crash that read as the cause.
    seed_started=$SECONDS
    seed=$(timeout "$SEED_TIMEOUT_SECONDS" adb shell am instrument -w -r -e class "$test_class" \
      -e phase seed -e conversation "$conversation" "$runner" 2>&1 || true)
    seed_elapsed=$((SECONDS - seed_started))
    printf '%s\n' "$seed"
    printf '  seed attempt %s: phase seed, elapsed %ss of a %ss bound\n' \
      "$attempt" "$seed_elapsed" "$SEED_TIMEOUT_SECONDS"
    runtime=$(timeout 30 adb logcat -d -s AndroidRuntime || true)
    if seed_timed_out "$seed_elapsed" "$SEED_TIMEOUT_SECONDS" "$seed"; then
      # Not the app and not the device: our own bound fired before the test could report. Say so
      # with the numbers, because the number is the diagnosis.
      seed_timed_out_line "$seed_elapsed" "$SEED_TIMEOUT_SECONDS" seed \
        "$(grep -m1 '^INSTRUMENTATION_STATUS_CODE' <<< "$seed" || echo 'none')"
      printf 'the seed used its whole %ss bound without a result\n' "$SEED_TIMEOUT_SECONDS" > "$bringup_file"
      exit 1
    fi
  fi
  case "$(classify_seed "$seed" "$runtime")" in
    seed-ok)
      seed_ok=1
      break
      ;;
    bring-up)
      printf '%s\n' "$runtime" | tail -5
      if [[ "$attempt" -eq 1 ]]; then
        echo '  the emulator did not connect UiAutomation; restarting adb once before calling it a bring-up failure'
        if ! timeout 30 adb kill-server || ! timeout 30 adb start-server ||
          ! wait_for_emulator || ! check_instrumentation; then
          bring_up_line
          printf 'the emulator never connected UiAutomation and could not be restarted\n' > "$bringup_file"
          exit "$BRING_UP_EXIT"
        fi
        # Waiting on boot properties again would re-run against the same unready device: the
        # seed needs UiAutomation, so ask the device for it before spending another attempt.
        if ! probe_uiautomation; then
          uiautomation_unavailable_line
          printf 'the device never offered UiAutomation across the adb restart\n' > "$bringup_file"
          exit "$BRING_UP_EXIT"
        fi
        ( timeout 3000 adb logcat >> "$logcat_file" 2>&1 & ) || true
        continue
      fi
      # Twice, with a restart between them: this is the emulator, not the app. Say it once,
      # in one line, and fail distinctly so a red here is never read as a failed wake.
      bring_up_line
      printf 'the emulator never connected UiAutomation across 2 seed attempts\n' > "$bringup_file"
      exit "$BRING_UP_EXIT"
      ;;
    *)
      printf '%s\n' "$runtime" | tail -5
      echo "::error title=Notification wake proof::the instrumentation ran and the app did not arm the watch (seed attempt $attempt)"
      exit 1
      ;;
  esac
done
if [[ -z "$seed_ok" ]]; then
  bring_up_line
  printf 'the watch was never armed and no attempt was classified as a test failure\n' > "$bringup_file"
  exit "$BRING_UP_EXIT"
fi

echo '--- wake record after seeding'
seeded_record=$(adbq shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r' || true)
printf '%s\n' "$seeded_record"
grep -q '"active":true' <<< "$seeded_record" || { echo '::error::The watch was not armed before the experiments'; exit 1; }

echo '--- experiment 1: process death without the stopped state, then post'
# Launching once clears Android's stopped state; HOME then makes the process killable.
timeout 60 adb shell am start -W -n "$app/com.omnidev.workspace.MainActivity" > /dev/null
sleep 8
adbq shell input keyevent KEYCODE_HOME
sleep 2
pid_before_kill="$(app_pid)"
echo '  killing the process as root'
timeout 60 adb root || true
root_ready=
for _ in $(seq 1 30); do
  if timeout 10 adb shell id 2>/dev/null | tr -d '\r' | grep -q 'uid=0'; then
    root_ready=1
    break
  fi
  sleep 1
done
if [[ -z "$root_ready" ]]; then
  echo '::error::adbd did not come back as root'
  exit 1
fi
kill_out=$(adbq shell kill -9 "$pid_before_kill" 2>&1) || true
printf '%s\n' "$kill_out"
pid_after_kill="$(app_pid)"
if [[ -n "$pid_before_kill" && "$pid_after_kill" == "$pid_before_kill" ]]; then
  echo "::error::The process survived the kill, so this experiment proves nothing"
  exit 1
fi
for _ in $(seq 1 20); do
  [[ "$(app_pid)" == "$pid_before_kill" ]] || break
  sleep 1
done
timeout 30 adb unroot || true
unroot_ready=
for _ in $(seq 1 30); do
  if timeout 10 adb shell id 2>/dev/null | tr -d '\r' | grep -q 'uid='; then
    unroot_ready=1
    break
  fi
  sleep 1
done
if [[ -z "$unroot_ready" ]]; then
  echo '::error::adbd did not come back after unroot'
  exit 1
fi
# Any wake already stored predates this experiment, so the verify phase is told to
# ignore everything up to this point rather than pass on it.
since="$(newest_wake_ms)"
echo '  posting the fixture after kill'; adbq shell am start -n com.whatsapp/.PostConversation --es conversation "$conversation" --es text after-kill > /dev/null || echo '  the post command returned non-zero, continuing'
sleep 6
kill_pid="$(app_pid)"
echo "FINDING kill: pid before=${pid_before_kill:-absent}; after kill=${pid_after_kill:-absent}; after post=${kill_pid:-absent}"
echo '--- wake record after the am kill post'
adbq shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r' || true

# The killed-state wake must start a run, not merely be stored. Read the newest wake and
# poll the control record until its lastRunAtMs is newer, parsing the JSON with grep only.
wake_ms="$(newest_wake_ms)"
echo "--- waiting for a run started by the killed-state wake (wake=${wake_ms:-unknown})"
last_run_at=
last_run_token=
last_run_state=
run_after_kill=
for _ in $(seq 1 45); do
  control_raw=$(adbq shell run-as "$app" cat "$control" 2>/dev/null | tr -d '\r' || true)
  last_run_at=$(printf '%s\n' "$control_raw" | grep -o '"lastRunAtMs":[0-9]*' | cut -d: -f2 | tail -1 || true)
  last_run_token=$(printf '%s\n' "$control_raw" | grep -o '"lastRunToken":"[^"]*"' | cut -d: -f2- | tr -d '"' | tail -1 || true)
  last_run_state=$(printf '%s\n' "$control_raw" | grep -o '"lastRunState":"[^"]*"' | cut -d: -f2- | tr -d '"' | tail -1 || true)
  if [[ -n "$wake_ms" && -n "$last_run_at" && "$last_run_at" -ge "$wake_ms" ]]; then
    run_after_kill=1
    break
  fi
  sleep 1
done
if [[ -z "$run_after_kill" ]]; then
  echo '::error::The killed-state wake stored no run attempt'
  exit 1
fi
if [[ -n "$last_run_token" ]]; then token=present; else token=absent; fi
echo "FINDING run after kill: wake=${wake_ms} lastRunAt=${last_run_at} token=${token} state=${last_run_state:-unknown}"
if [[ -z "$last_run_token" ]]; then
  echo '::error::The killed-state wake recorded a run attempt without a token'
  exit 1
fi
run_token="$last_run_token"

task_run_state() {
  local raw
  raw=$(adbq shell run-as "$app" cat shared_prefs/background_chat_runs_v1.xml 2>/dev/null | tr -d '\r' \
    | sed 's/&quot;/"/g' \
    | sed 's/{"token":/\n{"token":/g' \
    | grep -F "\"token\":\"$run_token\"" \
    | grep -o '"state":"[A-Z_]*"' \
    | cut -d'"' -f4) || return 0
  if [[ -n "$raw" ]]; then
    printf '%s\n' "$raw"
  fi
  return 0
}

echo '--- waiting for the run to end (the run record decides when)'
run_end_state=
run_ended=
for _ in $(seq 1 180); do
  run_end_state=$(task_run_state)
  if [[ "$run_end_state" == "COMPLETED" || "$run_end_state" == "FAILED" || "$run_end_state" == "CANCELLED" ]]; then
    run_ended=1
    break
  fi
  sleep 5
done
if [[ -z "$run_ended" ]]; then
  echo '::error::The run never reached a terminal state'
  exit 1
fi

control_state=
control_raw=
for _ in $(seq 1 30); do
  control_raw=$(adbq shell run-as "$app" cat "$control" 2>/dev/null | tr -d '\r' || true)
  control_state=$(printf '%s\n' "$control_raw" | grep -o '"lastRunState":"[^"]*"' | cut -d: -f2- | tr -d '"' | tail -1 || true)
  if [[ "$control_state" == "$run_end_state" ]]; then
    break
  fi
  sleep 2
done

control_token=$(printf '%s\n' "$control_raw" | grep -o '"lastRunToken":"[^"]*"' | cut -d: -f2- | tr -d '"' | tail -1 || true)
if [[ -n "$control_token" ]]; then end_token=present; else end_token=absent; fi
echo "FINDING run end after kill: task=${run_end_state} control=${control_state} token=${end_token}"

if [[ "$control_state" != "$run_end_state" ]]; then
  echo '::error::The control record disagrees with the run record'
  exit 1
fi

echo '--- experiment 2: force-stop, then post'
echo '  force-stopping the app'; adbq shell am force-stop "$app"
sleep 1
# The system rebinds a notification listener service after a force-stop, so a live process
# here is the platform's doing, not the app refusing to die. It is reported, not asserted.
force_stop_rebound="$(app_pid)"
echo '  posting the fixture after the force-stop'; adbq shell am start -n com.whatsapp/.PostConversation --es conversation "$conversation" --es text after-force-stop > /dev/null || echo '  the post command returned non-zero, continuing'
sleep 5
force_stop_pid="$(app_pid)"
force_stop_pending="$(pending_count)"
echo "FINDING force-stop: process right after force-stop = ${force_stop_rebound:-absent}; after post = ${force_stop_pid:-absent}; stored wakes = ${force_stop_pending:-unknown}"
echo '--- wake record after the force-stop post'
adbq shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r' || true

# The autopilot control record says whether a wake started a run, and when.
echo '--- autopilot control record'
adbq shell run-as "$app" cat no_backup/omni-autopilot-control-v1.json 2>/dev/null | tr -d '\r' || true
# Instrumentation starts its own target process, so freeze the record first.
adbq shell run-as "$app" cp "$record" files/wake-kill-observed
print_evidence
trap - EXIT

verify=$(adbq shell am instrument -w -r -e class "$test_class" -e phase verify -e since "${since:-0}" "$runner") || true
printf '%s\n' "$verify"
if [[ -z "$kill_pid" ]]; then
  echo '::error::No Omni process was alive after the post, so the listener did not wake the app'
  exit 1
fi
grep -q 'OK (1 test)' <<< "$verify" || { echo '::error::The wake was not recorded'; exit 1; }

echo '--- reply phase: the send path'
reply=$(adbq shell am instrument -w -r -e class "$test_class" -e phase reply -e conversation "$conversation" "$runner" || true)
printf '%s\n' "$reply"
if ! grep -q 'OK (1 test)' <<< "$reply"; then
  echo '::error::The reply did not reach the stand-in'
  exit 1
fi
echo '--- stand-in reply log'
timeout 60 adb logcat -d -s StandInReply | tail -5 || true

echo '--- experiment 3: kill the app while a run is in flight, then restart'
before_token=$(adbq shell run-as "$app" cat "$control" 2>/dev/null | tr -d '\r' | grep -o '"lastRunToken":"[^"]*"' | cut -d: -f2- | tr -d '"' | tail -1 || true)
echo "  before_token=${before_token:-absent}"
echo '  waiting out the 120s wake coalescing window so the next wake can start its own run'
sleep 125
adbq shell am start -n com.whatsapp/.PostConversation --es conversation "$conversation" --es text mid-run-kill > /dev/null || echo '  the post command returned non-zero, continuing'

run_token=
for _ in $(seq 1 30); do
  control_raw=$(adbq shell run-as "$app" cat "$control" 2>/dev/null | tr -d '\r' || true)
  current_token=$(printf '%s\n' "$control_raw" | grep -o '"lastRunToken":"[^"]*"' | cut -d: -f2- | tr -d '"' | tail -1 || true)
  if [[ -n "$current_token" && "$current_token" != "$before_token" ]]; then
    run_token="$current_token"
    break
  fi
  sleep 2
done
if [[ -z "$run_token" ]]; then
  echo '--- control record after the second post'
  adbq shell run-as "$app" cat "$control" 2>/dev/null | tr -d '\r' || true
  echo '--- wake record after the second post'
  adbq shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r' || true
  echo '--- run store after the second post'
  adbq shell run-as "$app" cat shared_prefs/background_chat_runs_v1.xml 2>/dev/null | tr -d '\r' || true
  echo '::error::The second wake did not start a run'
  exit 1
fi
echo "  run_token=${run_token}"

task_run_field() {
  local field="$1"
  local raw
  raw=$(adbq shell run-as "$app" cat shared_prefs/background_chat_runs_v1.xml 2>/dev/null | tr -d '\r' \
    | sed 's/&quot;/"/g' \
    | sed 's/{"token":/\n{"token":/g' \
    | grep -F "\"token\":\"$run_token\"" || true)
  if [[ -z "$raw" ]]; then
    return 0
  fi
  case "$field" in
    state)
      printf '%s\n' "$raw" | grep -o '"state":"[A-Z_]*"' | cut -d'"' -f4 | tail -1 || true
      ;;
    attempts)
      printf '%s\n' "$raw" | grep -o '"attempts":[0-9]*' | cut -d: -f2 | tail -1 || true
      ;;
  esac
}

state_before=$(task_run_field state)
attempts_before=$(task_run_field attempts)
echo "  attempts_before=${attempts_before:-unknown} state_before=${state_before:-unknown}"

echo '  killing the process as root (mid-run)'
timeout 60 adb root || true
root_ready=
for _ in $(seq 1 30); do
  if timeout 10 adb shell id 2>/dev/null | tr -d '\r' | grep -q 'uid=0'; then
    root_ready=1
    break
  fi
  sleep 1
done
if [[ -z "$root_ready" ]]; then
  echo '::error::adbd did not come back as root'
  exit 1
fi
pid_before_mid_kill="$(app_pid)"
kill_out=$(adbq shell kill -9 "$pid_before_mid_kill" 2>&1) || true
printf '%s\n' "$kill_out"
pid_after_mid_kill="$(app_pid)"
for _ in $(seq 1 20); do
  [[ "$(app_pid)" == "$pid_before_mid_kill" ]] || break
  sleep 1
done
timeout 30 adb unroot || true
unroot_ready=
for _ in $(seq 1 30); do
  if timeout 10 adb shell id 2>/dev/null | tr -d '\r' | grep -q 'uid='; then
    unroot_ready=1
    break
  fi
  sleep 1
done
if [[ -z "$unroot_ready" ]]; then
  echo '::error::adbd did not come back after unroot'
  exit 1
fi
echo "FINDING mid-run kill: pid before=${pid_before_mid_kill:-absent}; after kill=${pid_after_mid_kill:-absent}"

echo '  restarting the app'
timeout 60 adb shell am start -W -n "$app/com.omnidev.workspace.MainActivity" > /dev/null
sleep 10

state_after=
attempts_after=
recovered=
for _ in $(seq 1 24); do
  state_after=$(task_run_field state)
  attempts_after=$(task_run_field attempts)
  if [[ -n "$attempts_after" && -n "$attempts_before" && "$attempts_after" -gt "$attempts_before" ]]; then
    recovered=1
    break
  fi
  if [[ "$state_after" == "RECOVERING" || "$state_after" == "COMPLETED" || "$state_after" == "FAILED" || "$state_after" == "CANCELLED" ]]; then
    recovered=1
    break
  fi
  sleep 5
done
echo "FINDING restart recovery: task=${state_after:-unknown} attempts=${attempts_before:-unknown}->${attempts_after:-unknown}"
if [[ -z "$recovered" && "$state_after" == "$state_before" && "$attempts_after" == "$attempts_before" ]]; then
  echo '::error::The interrupted run was never picked up after restart'
  exit 1
fi
