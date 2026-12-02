# X689 harness acceptance

Use a full-feature debug build on the X689 (Android 11 / API 30) and record the
commit, flavor, app PID, Termux and Shizuku/rish versions. Track results in
[#387](https://github.com/obieda-hussien/OmniDev-Workspace/issues/387).

## Preflight

- Use a full-feature flavor and open Termux once to finish its bootstrap.
  Grant OmniDev the Termux Run Command permission. Set
  `allow-external-apps=true` in `~/.termux/termux.properties` and run
  `termux-reload-settings` in Termux.
- In Omni, select Termux explicitly and run
  `printf '%s\n' stdout; printf '%s\n' stderr >&2; exit 7`.
  Record the reported backend, stdout, stderr and exit code. Expect Termux,
  both streams and exit code 7. A fallback does not count as a Termux pass.
- Start Shizuku and grant Omni access. Test the Shizuku route and the
  Termux/rish route separately using `id`. Record the reported backend
  and identity. If rish is unavailable, record the configured route and
  diagnostic category without including personal paths.
- If a backend is unavailable, record the preflight as Blocked in #387
  before running the scheduled-write fixture.

## Scheduled write fixture

Run this command using the Termux backend in an isolated test workspace. Replace
`x689-run-001` with the scheduled occurrence ID before scheduling. Use a new
ID for each independent trial and preserve the original ID during recovery.

```sh
mkdir -p "$HOME/omni-acceptance" || exit
printf '%s\n' 'x689-run-001' >> "$HOME/omni-acceptance/effects.log" || exit
sleep 45
printf '%s\n' 'x689-run-001 done'
```

Watch the log from a separate Termux session. Kill only the Omni app process
after the new line appears and before the delayed reply. Confirm the original
PID disappeared. If Android keeps the process alive, mark that attempt
blocked. Run force-stop as a separate case and reopen Omni manually afterward.

Open Omni and inspect the scheduled occurrence and its evidence. Reopen again
and check that the interrupted occurrence remains paused. In Scheduled Tasks,
tap **Resume**, dismiss the confirmation, then repeat with **Now**. Check that
each action shows the review prompt and that dismissing it leaves the task
paused. Do not confirm a second run once the fixture line proves the first
write happened.

For a separate cancellation trial, wait for the effect, cancel the running
task, reopen Omni, and tap **Retry**. Dismiss the review prompt and check that
the task stays cancelled. Also verify that the task scheduler tool rejects
replay actions for the interrupted occurrence. Record the visible state and
whether a new dispatch was observed for each trial. Use a distinct marker for
each trial and count matching lines with
`grep -Fxc -- 'x689-run-001' "$HOME/omni-acceptance/effects.log"`.
Compare the count with the recorded dispatches. Expected result is one dispatch
and one effect, with the original outcome uncertain until reconciled.
A later recurrence with a different occurrence ID is expected to be independent.

Repeat the fixture with these boundaries:

| Boundary | Expected result |
| --- | --- |
| Process dies before dispatch | At most one execution, only after confirming no prior dispatch |
| Process dies after effect, before receipt | No automatic replay, even through a different backend |
| Process dies after receipt is saved | Resume from the checkpoint without repeating the action |
| Tool times out after effect | Preserve uncertainty and verify through a read-only action |

For the timeout trial, set a one-minute task timeout and replace the fixture's
`sleep 45` with `sleep 90`. Use a new marker and keep Omni running past the
timeout. Record whether the same occurrence stayed paused across the next
scheduler poll and app restart. Use the read-only line count to verify the
effect. Report the dispatch count independently from Agent Console. A missing
dispatch record is unverified, even when the file contains exactly one line.

## Backends and evidence

- For Termux, check a successful read and a nonzero exit with distinct stdout
  and stderr. Repeat after removing and restoring permission.
- For Shizuku and rish, run `id` and confirm the recorded backend. Repeat with
  Shizuku stopped, then restarted. Check that any fallback is authorized.
- Run each failure case three times, including a screen-off trial where the
  device permits it. Log occurrence ID, dispatch count, effect count, receipt
  status, timestamps and Pass/Fail/Blocked in the issue. Remove personal paths
  and sensitive data from shared logs.

Copy this table into #387 and add one row per trial. Keep emulator and host
results out of the physical-device rows.

| Case and trial | Occurrence ID | Backend | PID before and after | Start, effect, interrupt and restore times | Dispatches | Effects | Receipt and restored state | Pass/Fail/Blocked |
| --- | --- | --- | --- | --- | --- | --- | --- | --- |
| Timeout after effect | | | | | | | | |

## Physical Doze and Team lease

- Start a disposable Team run with a uniquely identified write to the isolated
  test workspace. Keep the original app process alive. Before forcing idle, record
  the run ID, PID, coordinator ID and last heartbeat if available.
- On the X689, enter Doze with `adb shell dumpsys deviceidle force-idle`. Capture
  `adb shell dumpsys deviceidle get deep` and wait longer than the 45-second lease.
  Restore normal idle handling with `adb shell dumpsys deviceidle unforce`, wake the
  device and attempt to resume the same Team run.
- Record whether a heartbeat was actually missed, whether the original coordinator
  remained alive and how many coordinators and writes were observed. If no
  heartbeat was missed, record the attempt as inconclusive for lease expiry.
  Keep physical Doze and cross-process evidence separate from the simulated test.

## Bilingual model measurements

Run the held-out instrumentation test with the physical X689 as the only connected
Android target:

```sh
./gradlew :app:connectedLiteDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.omnidev.workspace.domain.engine.BilingualRoutingEvaluationTest
```

Record the APK commit, device and Android API with the emitted Arabic and English
accuracy counts, first inference time, repeated-inference p50 and p95 and process
PSS before and after. Process PSS includes other application allocations. Record
the emulator and JVM baselines separately from the physical results in #387.
