#!/usr/bin/env bash
# Proves what actually happens at the notification-wake boundary, and reports the part
# that does not work instead of hiding it.
#
# Two experiments, same armed watch:
#   1. am force-stop, then a conversation notification from the stand-in com.whatsapp app.
#      force-stop leaves the package in Android's stopped state. This experiment is
#      reported, never asserted: if the listener does not wake, that is the finding.
#   2. background the app, am kill (process death without the stopped state), then post.
#      This one is asserted, because it is the state a user is actually in when Omni is
#      killed by the system and a message arrives.
set -Eeuo pipefail

app=com.omnidev.workspace.norm
runner="$app.test/androidx.test.runner.AndroidJUnitRunner"
listener="$app/com.omnidev.workspace.data.tools.AgentNotificationService"
test_class=com.omnidev.workspace.data.autopilot.NotificationWakeAfterKillTest
record=no_backup/omni-notification-autopilot-v1.json
conversation=wake-after-kill

pending_count() {
  # Counts stored wake events without decoding the whole record. An empty backlog is a
  # successful zero, not a failed grep: the force-stop experiment is allowed to find none.
  adb shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r' | grep -o '"digest"' | wc -l | tr -d ' ' || true
}

newest_wake_ms() {
  adb shell run-as "$app" cat "$record" 2>/dev/null | tr -d '\r' \
    | grep -o '"timestamp":[0-9]*' | cut -d: -f2 | sort -n | tail -1 || true
}

app_pid() { adb shell pidof "$app" 2>/dev/null | tr -d '\r' | awk '{print $1}'; }

print_evidence() {
  echo '--- notification listener binding'
  adb shell dumpsys notification --noredact | grep -i -A3 omni || true
  echo '--- listener, fixture and process logs'
  adb logcat -d -t 400 -s AgentNotifService StandInPost ActivityManager AndroidRuntime || true
}
trap print_evidence EXIT

# Assembled before the emulator boots. Norm is the flavor that carries the listener.
adb install -r -t app/build/outputs/apk/norm/debug/app-norm-debug.apk
adb install -r -t app/build/outputs/apk/androidTest/norm/debug/app-norm-debug-androidTest.apk
adb install -r -t -g whatsapp-stand-in/build/outputs/apk/debug/whatsapp-stand-in-debug.apk
adb shell cmd notification allow_listener "$listener"

echo '--- arming the watch from the app itself'
seed=$(adb shell am instrument -w -r -e class "$test_class" -e phase seed \
  -e conversation "$conversation" "$runner")
printf '%s\n' "$seed"
grep -q 'OK (1 test)' <<< "$seed" || { echo '::error::Seeding the watch failed'; exit 1; }

echo '--- experiment 1: force-stop, then post'
adb shell am force-stop "$app"
sleep 1
# The system rebinds a notification listener service after a force-stop, so a live process
# here is the platform's doing, not the app refusing to die. It is reported, not asserted.
force_stop_rebound="$(app_pid)"
adb shell am start -W -n com.whatsapp/.PostConversation --es conversation "$conversation" --es text after-force-stop > /dev/null
sleep 5
force_stop_pid="$(app_pid)"
force_stop_pending="$(pending_count)"
echo "FINDING force-stop: process right after force-stop = ${force_stop_rebound:-absent}; after post = ${force_stop_pid:-absent}; stored wakes = ${force_stop_pending:-unknown}"

echo '--- experiment 2: process death without the stopped state, then post'
# Launching once clears Android's stopped state; HOME then makes the process killable.
adb shell am start -W -n "$app/com.omnidev.workspace.MainActivity" > /dev/null
sleep 8
adb shell input keyevent KEYCODE_HOME
sleep 2
pid_before_kill="$(app_pid)"
adb shell am kill "$app"
sleep 2
pid_after_kill="$(app_pid)"
# Any wake already stored is experiment 1's evidence, so the verify phase is told to
# ignore everything up to this point: otherwise it could pass on the first post.
since="$(newest_wake_ms)"
adb shell am start -W -n com.whatsapp/.PostConversation --es conversation "$conversation" --es text after-kill > /dev/null
sleep 6
kill_pid="$(app_pid)"
echo "FINDING am kill: pid before=${pid_before_kill:-absent}; after am kill=${pid_after_kill:-absent}; after post=${kill_pid:-absent}"

# The autopilot control record says whether a wake started a run, and when.
echo '--- autopilot control record'
adb shell run-as "$app" cat no_backup/omni-autopilot-control-v1.json 2>/dev/null | tr -d '\r' || true
# Instrumentation starts its own target process, so freeze the record first.
adb shell run-as "$app" cp "$record" files/wake-kill-observed
print_evidence
trap - EXIT

verify=$(adb shell am instrument -w -r -e class "$test_class" -e phase verify -e since "${since:-0}" "$runner") || true
printf '%s\n' "$verify"
if [[ -z "$kill_pid" ]]; then
  echo '::error::No Omni process was alive after the post, so the listener did not wake the app'
  exit 1
fi
grep -q 'OK (1 test)' <<< "$verify" || { echo '::error::The wake was not recorded'; exit 1; }
