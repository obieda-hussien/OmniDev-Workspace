# Measuring Omni

Item 4 of the December 20 research: improvements have to be proved, not felt. This is what Omni measures,
where the numbers come from, and what has to hold constant before two numbers can be compared.

## The unit

One **task run**: a goal, the finish protocol's verdict, and the invocations in between. Not a tool call (a
read that found nothing is not a failure) and not a chat turn (a turn has no goal).

## The numbers

All six come from records the phone already writes. None of them needs a new table.

| Number | What it answers |
| --- | --- |
| Verified completion rate | How often a run ends with a finish the gate accepted |
| False acceptance rate | Of the claims the gate accepted, how many came from a run that never verified |
| Refused claim rate | Of all finish claims, how many the gate refused (replay only, see below) |
| Work per run | Median tool calls, median cycles, retries per run |
| Goal hold rate | Of the calls that declared a goal, how many ended without a failed postcondition, and the median time to hold |
| Refusals by code | `DEVICE_LOCKED`, `SCREEN_OFF`, `ACTIONS_DISABLED`, `ACCESSIBILITY_OFF`, `POSTCONDITION_FAILED` |
| Cost and wall time | Recorded model cost per verified run, median run time |

A rate is `null`, never `0`, when its denominator is empty. A number that was never measured must not look
like a number that measured zero.

## Where they come from

- `tool_execution_log`: per call success, execution time, size, mode, error.
- Task state (`agent_tasks`, `agent_task_cycles`, `agent_task_invocations`): per enforced run the status and
  the finish record, and per invocation timing, attempts, retries, classification and verification.
- `chat_messages`: `costUSD` per message, summed per session.

Only runs bound by the finish protocol persist, and device workflows are always bound
(`DeviceWorkflow.tracked` forces enforcement), so device runs are the runs that are already recorded.

The panel is **read only**. It reads the stores, scores them, and writes nothing: not the journal, not the
task store, not a run record. It also never starts a run.

## Two layers, one implementation

**Replay (JVM, every pull request, no device and no money).** `ScorecardReplayTest` runs three device
scenarios through the real finish gate, the real postcondition evaluator and the real stagnation detector,
then scores them. Its screens are built by hand in the test: no capture from a phone, no app name, no real
screen content.

**Stored runs (the phone).** `ScorecardReader` reads terminal tasks and their invocations from the task
store and scores them with the same `Scorecard`. `RunSamples` is the single mapping from stored records to
the scorecard's unit, and the replay test asserts the two paths agree number for number.

The one difference is deliberate and documented: a finish claim the gate refused is never finalized, so the
store cannot see it. The refused-claim rate is therefore reported from a replay only, and the panel says so
instead of printing a zero.

## What has to hold constant on a real phone

A number from a phone is comparable to the next number only if all of this is pinned. Any change here moves
a number without any code changing.

- **Device and screen**: model, API level, density, font scale, display size, locale, light or dark, rotation.
- **Animations**: window, transition and animator scale. `PostconditionWaiter` waits at most 2000 ms with a
  250 ms poll, so the animation scale alone moves the goal hold rate.
- **The target app**: exact version, account and login state, and its content (feeds, banners, unread
  counts). This is why a third-party app cannot be a stable benchmark.
- **Starting state**: cold or warm start, the exact starting screen, keyboard open or closed, shade pulled,
  split screen, floating windows.
- **Accessibility**: which service is connected, and whether the app's node ids are stable at that version.
  Node ids are the currency of `device_act`.
- **Power**: battery saver, Doze, charging, brightness, and lock state, which is refused rather than
  attempted.
- **Model**: provider, model id, reasoning effort, temperature, and the number of runs per scenario. A rate
  needs at least ten runs.
- **Learning state**: mode affinities, learned routines and model pins persist and change behaviour between
  runs, so pin or reset them, or the app improves itself and the number drifts for reasons nobody wrote
  down.
- **Network**: latency and availability for the model call. A provider timeout lands in the ledger looking
  like a task failure.
- **Concurrency**: one run at a time, no workers, unless the scenario is about workers.

## What is reproducible without a phone

| Number | JVM replay | CI emulator (API 30) | Real phone only |
| --- | --- | --- | --- |
| Gate verdicts, false acceptance, refusals | Yes, deterministic | Yes | No need |
| Goal evaluation against a screen | From a hand-built fixture | Live, on AOSP Settings and Omni's own screens | Third-party apps only |
| Goal hold rate and time to hold | Against fixtures | Correctness yes, timing is emulator timing | Real latency only |
| Stagnation classification | Yes | Yes | No need |
| Cost per run | Arithmetic from recorded token counts | Same | The real bill |
| Model quality (was the right plan chosen) | No, a script is not a model | No | Yes, and only with n runs per scenario |

Everything about the protocol and the verdicts is reproducible today without his device. The only numbers
that need it are third-party app behaviour, real latency, and whether the model actually thinks, and those
are the numbers that cost money. A live run happens only when the user approves one, and it states its cost
before it starts.

## Reading it

Settings > Scheduled tasks > Measurement. Each line carries its sample size. "No goal-bearing call yet"
means the sample is empty, not that goals always fail.
