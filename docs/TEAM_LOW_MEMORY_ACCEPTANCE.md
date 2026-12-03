# Team scheduling on Android 11 / 4 GB

On Team-enabled builds, **Settings → Execution Modes → One Team worker at a time** pins the cap to one. With the pin off, the app still uses one worker on Android low-RAM devices, devices with reported RAM of at most 4 GiB, or when Android reports memory pressure. Otherwise the existing maximum is three, subject to dependency and side-effect safety. The signal is sampled before each new batch, with no polling or background service. Existing workers finish; accepted work and resume state retain their normal rules.

## Infinix X689 acceptance (not yet measured)

1. Install the previous and candidate **same flavor** (e.g. Admin) in turn on the same Android 11 X689, matching provider, thermal state, network and settings. Use a test profile without external or personal data. Record `adb shell getprop ro.build.version.sdk` and `adb shell grep MemTotal /proc/meminfo`. API should be 30; compare API 30 with API 30.
2. Create three read-only files in a synthetic workspace with distinct values. From a new Team session, request three independent parallel-safe tool reads (one file per worker) and a final table quoting their values. Inspect the plan; discard a run if it doesn't have at least two independent, parallel-safe reads. Use identical file contents and request across builds, and three valid runs per build.
3. For each run, capture monotonic start/completion event times from Agent Console/test logs; count peak running workers and exact accepted results. Sample process memory at 500 ms intervals on a separate machine while each run progresses (replace package for your flavor):
   ```sh
   while true; do
     date -u +%s
     adb shell dumpsys meminfo com.omnidev.workspace.admin |
       grep -m1 -E 'TOTAL PSS:|^[[:space:]]*TOTAL[[:space:]]+[0-9]+'
     sleep 0.5
   done
   ```
4. On candidate X689 with the manual pin **off**, confirm no two workers start before one ends, all three exact values appear, and no accepted task runs twice. Turn the pin **on**, restart the app, and repeat to confirm persistence. Compare median of the peak total PSS values, elapsed time, and accepted-task count against the previous build. Record concurrent scheduling only when the plan and observed baseline actually exercised it. Do not infer RAM savings if the measurement does not show any.
5. On a Team-enabled control phone above 4 GiB and healthy memory, start a first safe batch of 2–3 deliberately slow workers, enable the pin during that batch (e.g. open settings in a second app window if tests support it), and verify the batch completes without cancellations before the next safe batch starts one worker at a time. Existing stop/steering behavior is unchanged; do not use it to trigger this check. If UI navigation cancels the run, use instrumentation on the same process to toggle the preference and drive the two batches instead. Repeat with pin off to check normal concurrency returns.
