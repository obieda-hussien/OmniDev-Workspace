#!/usr/bin/env bash
# Tells a broken emulator apart from a broken app.
#
# The wake proof arms a notification watch by running one instrumentation test on the
# emulator. When the emulator's automation connection dies, that test crashes before its
# body runs, and the job used to report the crash as a test failure - five times over, as
# if the app had failed to wake five times.
#
# This does not recognise the emulator's dying by its wording. Every run taught a phrase
# list a new sentence, and the list's default was "blame the app", which is the one default
# this gate must not have. It reads the structure of the result instead:
#
#   1. The JUnit runner prints OK (n tests) or FAILURES!!! only when it got far enough to
#      report results. Either one is the structural fact "the test ran".
#   2. No result at all means the process died before it could report, and the only question
#      left is whose crash it was - answered by whether the trace carries a frame in the
#      app's own package.
#   3. No result and no app frame: the harness or the device died before the app could be
#      judged, which is bring-up.
#
#   seed-ok       the app armed the watch and the proof can run
#   bring-up      no test result exists and the app's code is not in the trace, so no app
#                 behaviour was judged
#   test-failure  the test ran and failed, or it crashed inside the app's own code
#
# `--self-test` feeds every case in and fails if any classification is wrong, so the signal
# is known to be real rather than assumed.
set -Eeuo pipefail

# adb's own transport failures: a seed that never reached the device says nothing about the app.
TRANSPORT_SIGNATURE='error: device offline|error: closed|no devices/emulators found|device unauthorized'
# A stack frame in the app's own package - not any mention of it. The runner's status lines
# carry class=com.omnidev.workspace... on every run, including runs where the emulator died
# before the test started, so matching the package name anywhere would blame the app every
# time: the same false sentence in a new place.
APP_FRAME='[[:space:]]+at[[:space:]]+com\.omnidev\.workspace\.'
# The test class lives in the app's package, and its frame is on the stack the whole time the
# test runs, so it is harness code that wears the app's name. A trace whose app-package frames
# are all this class is not the app crashing.
TEST_FRAME='[[:space:]]+at[[:space:]]+com\.omnidev\.workspace\.data\.autopilot\.NotificationWakeAfterKillTest'

# Distinct from 1 on purpose: a bring-up failure is not a failing test.
BRING_UP_EXIT=78

# UiAutomation is the connection the runner needs before the seed test can start. A boot that
# reports sys.boot_completed=1 can still refuse it, and the old retry waited on those same boot
# properties, so it re-ran the seed against the same unready device and failed identically.
# `uiautomator dump` asks the device for that connection through the tool that exists for it, so
# its answer is the fact the seed depends on rather than a proxy for it.
probe_says_ready() {
  grep -q 'dumped to' <<< "${1-}"
}

probe_uiautomation() {
  local attempts="${1:-6}" seconds="${2:-20}" i out
  for ((i = 1; i <= attempts; i++)); do
    out=$(timeout "$seconds" adb shell uiautomator dump /sdcard/omni-uiautomation-probe.xml 2>&1 || true)
    if probe_says_ready "$out"; then
      echo "the device offered UiAutomation on probe attempt $i of $attempts"
      return 0
    fi
    printf '  UiAutomation probe attempt %s/%s: %s\n' "$i" "$attempts" \
      "$(head -1 <<< "${out:-no output}" | cut -c1-160)"
    sleep 3
  done
  return 1
}

# The seed instrumentation is bounded on its own. The generic 90-second adb bound used to cover it
# too, and the test's own waits add up to about 50 seconds before emulator slowness - so a working
# seed was killed mid-run, the app process died with it, and the teardown crash that followed was
# read as the cause. Every failing run arrived at exactly 90 seconds, which is the tell.
seed_timed_out() {
  local elapsed="${1:-0}" limit="${2:-0}" seed="${3-}"
  (( elapsed >= limit )) && ! grep -q '^OK (' <<< "$seed"
}

seed_timed_out_line() {
  local elapsed="${1:-0}" limit="${2:-0}" phase="${3:-unknown}" reached="${4:-none}"
  printf '::error title=Notification wake seed::the seed did not finish within its %s-second bound (elapsed %ss, phase %s, last instrumentation status %s); the proof is inconclusive, not a failed wake\n' \
    "$limit" "$elapsed" "$phase" "$reached"
}

uiautomation_unavailable_line() {
  printf '::error title=Notification wake device::the device never offered UiAutomation, so the notification wake was NOT tested; the emulator is the failure, not the app\n'
}

classify_seed() {
  local seed="${1-}" runtime="${2-}" all="${1-}"$'\n'"${2-}"
  # 1. A result proves the test ran. That is the only proof there is.
  if grep -q '^OK (' <<< "$seed"; then
    printf 'seed-ok\n'
    return 0
  fi
  if grep -q 'FAILURES!!!' <<< "$seed"; then
    printf 'test-failure\n'
    return 0
  fi
  # 2. No result: whose crash was it?
  if [[ -z "${seed//[[:space:]]/}" ]] || grep -Eq "$TRANSPORT_SIGNATURE" <<< "$seed"; then
    printf 'bring-up\n'
    return 0
  fi
  # -Eqv, not -qv: without -E the "+" in the pattern is literal and the exclusion never matches.
  if grep -E "$APP_FRAME" <<< "$all" | grep -Eqv "$TEST_FRAME"; then
    printf 'test-failure\n'
    return 0
  fi
  # 3. No result and no frame in the app: the harness or the device died before the app could
  #    be judged. Erring here means the app gets a free pass it did not earn - the right side
  #    to err on, because the alternative is telling someone their app failed when it never ran.
  printf 'bring-up\n'
}

# One line, with a title, so the run page and any reader can tell it apart from a red test.
bring_up_line() {
  printf '::error title=Notification wake bring-up::the instrumentation process died without producing a test result, so the notification wake was NOT tested; this is a harness failure, not an app failure\n'
}

self_test() {
  local failures=0 total=0 got expected label

  check() {
    expected="$1"
    label="$2"
    total=$((total + 1))
    got=$(classify_seed "$3" "${4-}")
    if [[ "$got" != "$expected" ]]; then
      echo "self-test: $label was classified as $got, expected $expected" >&2
      failures=$((failures + 1))
    fi
  }

  # A result, either way, is proof that the test ran.
  check seed-ok 'an armed watch' \
    $'INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)' ''
  check test-failure 'a reported JUnit failure' \
    $'INSTRUMENTATION_STATUS_CODE: -2\nFAILURES!!!\nTests run: 1,  Failures: 1' ''
  # The runner echoing OK inside a longer line is not a result.
  check bring-up 'an echoed OK that is not a result line' \
    'INSTRUMENTATION_RESULT: stream=OK (1 test) would be nice' ''

  # No result and no app frame: the harness died. Run 2547 is the case that made this structural.
  check bring-up 'a UiAutomation connection dying as a dead object' \
    $'INSTRUMENTATION_STATUS: test=notificationWakeAfterKill\nINSTRUMENTATION_STATUS_CODE: 1' \
    $'E AndroidRuntime: java.lang.RuntimeException: Error while disconnecting UiAutomation@d44d44[id=-1, flags=0]\nE AndroidRuntime: \tat androidx.test.runner.AndroidJUnitRunner.onStart(AndroidJUnitRunner.java:476)\nE AndroidRuntime: Caused by: android.os.DeadObjectException'
  check bring-up 'a crash with only framework frames' \
    'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' \
    $'E AndroidRuntime: java.lang.NullPointerException: Attempt to invoke virtual method on a null object reference\nE AndroidRuntime: \tat android.app.Instrumentation.finish(Instrumentation.java:249)'
  check bring-up 'an empty seed' '' ''
  check bring-up 'an offline device' 'error: device offline' ''
  check bring-up 'a closed transport' 'error: closed' ''

  # The probe answers the one question the seed depends on, so its own answers are pinned.
  probe_check() {
    expected="$1"
    label="$2"
    total=$((total + 1))
    if probe_says_ready "$3" && [[ "$expected" != ready ]]; then
      echo "self-test: $label was read as ready, expected not-ready" >&2
      failures=$((failures + 1))
    elif ! probe_says_ready "$3" && [[ "$expected" != not-ready ]]; then
      echo "self-test: $label was read as not-ready, expected ready" >&2
      failures=$((failures + 1))
    fi
  }
  probe_check ready 'a dumped window' \
    $'UI hierchary dumped to: /sdcard/omni-uiautomation-probe.xml'
  probe_check not-ready 'a device that will not go idle' \
    $'ERROR: could not get idle state.'
  probe_check not-ready 'an empty probe' ''
  probe_check not-ready 'a missing device' 'error: device offline'

  # The seed's own bound: a run that used its whole budget without a result is inconclusive, and a
  # result that arrived inside the budget is never overridden by the clock.
  bound_check() {
    expected="$1"
    label="$2"
    total=$((total + 1))
    if seed_timed_out "$3" "$4" "$5"; then got=timed-out; else got=in-budget; fi
    if [[ "$got" != "$expected" ]]; then
      echo "self-test: $label was classified as $got, expected $expected" >&2
      failures=$((failures + 1))
    fi
  }
  bound_check timed-out 'a seed that used its whole bound without a result' \
    300 300 $'INSTRUMENTATION_STATUS_CODE: 1'
  bound_check in-budget 'a seed that finished inside its bound' \
    299 300 $'INSTRUMENTATION_STATUS_CODE: 1'
  bound_check in-budget 'a seed that reported a result at the bound' \
    300 300 $'INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)'

  # The trap the structural rule has to survive: every seed carries the app's package name in
  # its status lines, so a crashed run that never reached the app still mentions it.
  check bring-up 'a crash whose seed only names the app in a status line' \
    $'INSTRUMENTATION_STATUS: class=com.omnidev.workspace.data.autopilot.NotificationWakeAfterKillTest\nINSTRUMENTATION_STATUS: test=notificationWakeAfterKill\nINSTRUMENTATION_STATUS_CODE: 1' \
    $'E AndroidRuntime: java.lang.RuntimeException: Error while disconnecting UiAutomation@d44d44[id=-1, flags=0]\nE AndroidRuntime: Caused by: android.os.DeadObjectException'

  # No result and a production frame: the app's own code is in the trace, so it is the app's crash.
  check test-failure 'a crash inside the app code' \
    'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' \
    $'E AndroidRuntime: java.lang.IllegalStateException: the watch was not armed\nE AndroidRuntime: \tat com.omnidev.workspace.data.tools.AgentNotificationService.onStart(AgentNotificationService.kt:88)'
  # The test class is harness code that wears the app's package name. Its frame alone is not the
  # app crashing, which is the one innocent path the frame rule left open.
  check bring-up 'a crash whose only app-package frame is the test class' \
    'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' \
    $'E AndroidRuntime: java.lang.RuntimeException: Error while disconnecting UiAutomation@d44d44[id=-1, flags=0]\nE AndroidRuntime: \tat com.omnidev.workspace.data.autopilot.NotificationWakeAfterKillTest.seed(NotificationWakeAfterKillTest.kt:42)'
  # Both frames: the app is in the trace, so it is the app's crash.
  check test-failure 'a crash with the test frame and a production frame' \
    'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' \
    $'E AndroidRuntime: java.lang.IllegalStateException: boom\nE AndroidRuntime: \tat com.omnidev.workspace.data.autopilot.NotificationWakeAfterKillTest.seed(NotificationWakeAfterKillTest.kt:42)\nE AndroidRuntime: \tat com.omnidev.workspace.data.tools.AgentNotificationService.onStart(AgentNotificationService.kt:88)'

  if (( failures > 0 )); then
    echo "the bring-up classifier failed $failures of $total self-tests" >&2
    return 1
  fi
  echo "the bring-up classifier separates an emulator that never connected from an app that never woke: $total of $total"
}

if [[ "${BASH_SOURCE[0]}" == "${0}" ]]; then
  case "${1-}" in
    --self-test) self_test ;;
    *)
      echo "usage: $0 --self-test" >&2
      exit 2
      ;;
  esac
fi
