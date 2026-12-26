#!/usr/bin/env bash
# Tells a broken emulator apart from a broken app.
#
# The wake proof arms a notification watch by running one instrumentation test on the
# emulator. When the emulator's UiAutomation never connects, that test crashes before its
# body runs, and the job used to report the crash as a test failure - five times over, as
# if the app had failed to wake five times. Those are different facts about different
# things, and a gate that cannot separate them stops being a gate, so every seed attempt is
# classified before anything is reported:
#
#   seed-ok       the app armed the watch and the proof can run
#   bring-up      the emulator never gave the instrumentation a UiAutomation, so no app
#                 behaviour was tested at all
#   test-failure  instrumentation ran and the app did not arm the watch
#
# `--self-test` feeds all three in and fails if any classification is wrong, so the signal
# is known to be real rather than assumed.
set -Eeuo pipefail

# The emulator's automation connection dying, in the forms it actually takes. Run 2547 was the
# second form: "Error while disconnecting UiAutomation" caused by DeadObjectException, which the
# first form did not match, so the job told him the app had failed to arm the watch.
BRING_UP_SIGNATURE='UiAutomation not connected|Error while disconnecting UiAutomation|Error shutting down UiAutomationConnection|DeadObjectException'
# adb's own transport failures. A seed that never reached the device says nothing about the
# app, and an empty seed is what a hung adb leaves behind, so both are bring-up failures.
TRANSPORT_SIGNATURE='error: device offline|error: closed|no devices/emulators found|device unauthorized'
# Distinct from 1 on purpose: a bring-up failure is not a failing test.
BRING_UP_EXIT=78

classify_seed() {
  local seed="${1-}" runtime="${2-}"
  if grep -q 'OK (1 test)' <<< "$seed"; then
    printf 'seed-ok\n'
    return 0
  fi
  if grep -Eq "$BRING_UP_SIGNATURE" <<< "$seed" || grep -Eq "$BRING_UP_SIGNATURE" <<< "$runtime"; then
    printf 'bring-up\n'
    return 0
  fi
  if [[ -z "${seed//[[:space:]]/}" ]] || grep -Eq "$TRANSPORT_SIGNATURE" <<< "$seed"; then
    printf 'bring-up\n'
    return 0
  fi
  printf 'test-failure\n'
}

# One line, with a title, so the run page and any reader can tell it apart from a red test.
bring_up_line() {
  printf '::error title=Notification wake bring-up::the emulator never gave the instrumentation a UiAutomation, so the notification wake was NOT tested; this is a harness failure, not an app failure\n'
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

  check seed-ok 'an armed watch' \
    $'INSTRUMENTATION_STATUS_CODE: 0\nOK (1 test)' ''
  check bring-up 'a UiAutomation crash in the runtime log' \
    'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' \
    $'java.lang.IllegalStateException: UiAutomation not connected, UiAutomation@937b981[id=-1, flags=0]\n\tat android.app.UiAutomation.disconnect(UiAutomation.java:296)'
  check test-failure 'a real app assertion failure' \
    $'INSTRUMENTATION_STATUS: test=notificationWakeAfterKill\nINSTRUMENTATION_STATUS_CODE: -2\nINSTRUMENTATION_RESULT: stream=\njava.lang.AssertionError: the watch was not armed' \
    $'E AndroidRuntime: java.lang.AssertionError: the watch was not armed\n\tat com.omnidev.workspace.data.autopilot.NotificationWakeAfterKillTest.seed'
  check test-failure 'an app crash that says nothing about UiAutomation' \
    'INSTRUMENTATION_RESULT: shortMsg=Process crashed.' \
    'E AndroidRuntime: java.lang.NullPointerException: Attempt to invoke virtual method on a null object reference'
  # The exact text from run 2547, which the first signature missed and which the job therefore
  # reported as the app failing to arm the watch.
  check bring-up 'a UiAutomation connection dying as a dead object' \
    $'INSTRUMENTATION_STATUS: test=notificationWakeAfterKill\nINSTRUMENTATION_STATUS_CODE: 1' \
    $'E AndroidRuntime: java.lang.RuntimeException: Error while disconnecting UiAutomation@d44d44[id=-1, flags=0]\nE AndroidRuntime: Caused by: android.os.DeadObjectException'
  # A hung or disconnected adb leaves an empty seed. That is not the app failing to wake, and
  # saying so was the same false sentence this file exists to remove.
  check bring-up 'an empty seed' '' ''
  check bring-up 'an offline device' 'error: device offline' ''
  check bring-up 'a closed transport' 'error: closed' ''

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
