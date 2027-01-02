# Runtime and state

How a run keeps its state and stays honest while it works: persistent task state, runtime stability and assistant permissions, UI performance, live steering of a run in progress, learned tasks, device lock access, and the record of the accessibility ANR regression. These seven documents were written at different times; together they cover what the runtime persists, how it recovers, and what was actually measured.

## Persistent task state

Agent runs bound by the [finish protocol](FINISH_PROTOCOL.md) are stored in the existing Room database
(`OmniDevDatabase`, version 20; P1 tables introduced in version 18) so that a run can be inspected and resumed from what really happened, not
from reconstructed chat history. Plain chat never touches these tables.

### Four layers that are never interchangeable

| Layer | Stored as | Meaning |
| --- | --- | --- |
| Plan | `agent_task_plans`, `agent_task_steps` | What the runtime intends to do. Revisions are kept; nothing is rewritten silently. |
| Execution | `agent_task_cycles`, `agent_task_invocations` | What was attempted: one cycle per model turn, one invocation per requested tool call. |
| Result | result columns of an invocation | What the tool returned: bounded, redacted, hashed. Not proof that the real-world goal was reached. |
| Verification | task finish record, step completion proof | What the P0 finish gate accepted. Only this can complete a task or a step. |

Hidden model reasoning is never stored. Cycles keep a concise operational summary only.

### Tables (migration 17 to 18, additive)

`agent_tasks` (original request written once and never updated, separate normalized objective, status, current cycle and
plan revision, heartbeat, finish record), `agent_task_plans`, `agent_task_steps`, `agent_task_cycles`,
`agent_task_invocations`, `agent_task_events` (every transition, unique per `(taskId, eventKey)` so a replayed event is a
no-op). Existing tables are untouched; `ToolExecutionJournal` stays an analytics log and is not used for recovery
(it is written after execution, keeps 10,000 rows and truncates results to 500 characters).

All rules live once in `TaskStateEngine`; Room and an in-memory backend only provide CRUD and `atomic { }`.
Each store operation is one short transaction; none is held across a model or network call.

### Lifecycle

- Task: `CREATED, RUNNING, INTERRUPTED, AWAITING_APPROVAL, BLOCKED, INCOMPLETE, COMPLETED, FAILED, CANCELLED`.
- Step: `PENDING, READY, RUNNING, COMPLETED, FAILED, BLOCKED, SKIPPED, INTERRUPTED`. `COMPLETED` is rejected unless it cites
  invocations of the same task that `SUCCEEDED`, or carries a written non-tool justification.
- Invocation: `PENDING, RUNNING, SUCCEEDED, FAILED, CANCELLED, INTERRUPTED, UNKNOWN`. Requested, then marked `RUNNING`
  before it executes (write-ahead), then settled by its result. Calls blocked before dispatch end `CANCELLED`, never executed.

### Recovery

`TaskRecoveryPlanner` is a pure policy; `TaskRecovery` applies it with guarded, idempotent transitions, so recovery can
itself be interrupted and re-run. A fresh process settles tasks left running by the previous one (`TaskRecoveryBootstrap`). The sweep uses repeatable pages and rechecks each candidate's status and heartbeat in the same transaction that applies recovery, so an active task cannot be interrupted by an older candidate captured earlier.

| Found | Decision | Action |
| --- | --- | --- |
| Completed task | `ALREADY_COMPLETED` | none |
| Failed or cancelled task | `PERMANENTLY_FAILED` | none |
| Awaiting approval, blocked | `REQUIRES_USER_INTERVENTION` | none |
| Requested, never started | `SAFE_TO_RESUME` | invocation cancelled |
| Read-only call interrupted | `SAFE_TO_RETRY` | invocation interrupted |
| Side-effecting call interrupted | `REQUIRES_RECONCILIATION` | invocation `UNKNOWN` (never failed, never succeeded) |

A resumed run repeats nothing blindly: an identical side effect is refused while an earlier one is unresolved. A later read is diagnostic context, not reconciliation evidence by itself. `TaskRecovery.reconcile(taskId, invocationId, outcome, verification)` checks that the exact invocation belongs to the selected task, is a side effect in UNKNOWN or INTERRUPTED state, and has a nonblank verification statement. `CANCELLED` means the original effect is confirmed not to have executed; it restores to skipped evidence, not failed evidence. If the start of a side-effecting call cannot be stored, the call is not executed.

### Connection to the finish protocol

The recorder is reached only through `FinishRuntime` and two existing seams of `executeToolBatch`; there is no second
gate. A verdict is stored from the gate's own decision. A resumed run reuses the task id as `runId` and restores its
ledger from storage: `SUCCEEDED` invocations return as `OK`; failed, unknown and interrupted side effects return as `ERROR`
so they block completion, and skipped ones return as `SKIPPED`. The gate re-verifies; a verdict lost in a crash is never trusted.

### User-controlled continuation (P2)

The chat session queries only its own persistent task rows. The recovery card shows the original request, current objective,
latest plan revision, persisted step counts, latest cycle and bounded invocation counts. It does not load full successful
tool results into the conversation list. Dismissing a card hides the notice only; the task and audit history remain.

Resume is an explicit user action. The store normalizes pending and interrupted invocation/step records, applies the recovery
policy, and changes the task to RUNNING in one short transaction. A second caller sees a conflict. The resumed run keeps the
original task and session ids and enters the normal AgentPipeline/FinishRuntime path with the existing invocation evidence
restored into the P0 ledger. A new cycle is created; historical tool calls are never replayed. If resume setup fails before
the new cycle is stored, the unused claim is released.

A `RUNNING` task is only a live claim while a run holds it. Runs hold a lease (`TaskRunLease`): a run registers while it is
alive, refreshes the task heartbeat every 15 s, and releases the lease when its flow ends however it ends. A task left
`RUNNING` by a run that died is therefore reclaimed instead of refused: recovery reconciles such tasks at process start and
again whenever the chat screen comes back, and a resume of one recovers it in the same transaction and reports that it is
recovering. A run that is live in this process is never touched. A task that cannot continue can be ended from the card
(`cancelTask`): the open cycle is closed, open steps are marked interrupted, and a side effect that may have run stays
`UNKNOWN`.

The effective finish-gate enforcement flag, execution requirement and task kind are written to the existing
`constraintsJson` field for P2-created tasks. No Room migration is required. Older P1 rows have no such policy payload:
finish-protocol enforcement is preserved, but exact original `requireExecution` and `TaskKind` cannot be reconstructed for
every pre-P2 task and may be inferred from the original request on resume.

The chat card disables Resume while a side-effect result is unknown. A user can record SUCCEEDED, FAILED, or CANCELLED only
with a written verification statement tied to that exact invocation. P2 adds no arbitrary probes or automatic mutation
attempts. BLOCKED and AWAITING_APPROVAL tasks remain in a user-intervention state; P2 does not invent a parallel approval
protocol.

### Known limits

- Nothing resumes by itself. The user must press Resume in the original chat session; there is no background restart.
  A task whose run died is reconciled automatically, but it still waits for the user's Resume or Cancel.
- The plan is the coordinator's acceptance list or one objective step per revision (new revision on a user redirect).
  The model does not author plans, and steps are attributed to the first open step rather than mapped per call.
- The verdict is stored right after the gate decides, concurrently with sending the answer. A crash in that window leaves
  the task `INTERRUPTED` with all execution records.
- Results are bounded (8,000 characters, head and tail kept, hash of the full redacted text); the full text is not kept.
- Automatic reconciliation probes per tool do not exist; `UNKNOWN` requires justified manual reconciliation. A generic later read does not unblock it.
- Worker and parent ids are stored but no team-level completion protocol is implemented here.


### Side-effect reconciliation safety

A later read is diagnostic context, not reconciliation evidence by itself. An unresolved side effect remains blocked
until its exact invocation ID is explicitly reconciled with a verification statement stored on that invocation.
Reconciliation verification is restored into the P0 ledger; a confirmed non-execution is recorded as CANCELLED
(not FAILED), so a later permitted retry is not permanently poisoned by a false failure. An identical side effect
already recorded as successful is also blocked from accidental duplicate execution.
Startup recovery is a readiness barrier: new agent task persistence waits for the previous-process sweep to finish,
and a failed sweep remains visible and prevents mutation execution.

### Structured planning (P3)

See [structured planning](STRUCTURED_PLANNING.md) for validated JSON plans, dependency scheduling, cycle-owned
step attribution, typed output checks, adaptive revisions and recovery. Version 19 adds only plan metadata;
the six P1 tables and shared Room/memory engine remain authoritative. P0 remains the final task completion gate.

Team-level coordinator recovery is documented separately in [P6 durable runtime](DURABLE_TEAM_RUNTIME.md). Single-agent P2 identities and tables retain their existing contracts.

## Runtime stability and assistant permissions

### What remains in Lite

Lite retains BYOK Chat and bounded research, scoped files, memory, generated media, trusted OmniLink/MCP, a floating/default assistant, local voice and local inference. Agent/Team, JGit, Accessibility implementation, Shizuku/native command transports and Linked Accounts are excluded. Vosk/JNA serve offline speech; llama.cpp serves local inference. Room/DataStore, Compose, WorkManager, OkHttp, Jsoup and WebKit support active features. These are required runtime libraries, not optional agent SDKs.

Unused CameraX core/camera2/lifecycle/view, ML Kit text recognition, Retrofit/converter and AndroidX Window are removed from all builds. `:app:verifyLiteRuntimeDependencies` rejects prohibited direct or transitive SDKs and saves `app/build/reports/lite-runtime-dependencies.txt`. Removing declarations alone does not establish a measured APK-size saving; consult the release artifact.

### Assistant permissions

| Feature | Lite | OEM | Prerequisite |
|---|---|---|---|
| Default assistant panel | Available | Available | Select Omni as Android's digital assistant; gesture availability depends on the launcher/device |
| Optional minimized bubble | Available | Available | Draw-over-other-apps approval; foreground notification |
| Microphone/local wake | Available | Available | Microphone permission, explicit activation, selected assistant and installed/trained models |
| Accessibility UI automation | Excluded | Excluded | Neither flavor includes an Accessibility service |
| Lock-screen visibility | Conditional | Conditional | User lock-overlay/wake consent and Android window policy; protected windows can hide overlays |
| ROM system actions | Excluded | Conditional | Provisioned Omni System broker and matching OEM identity/signer |

Displaying a panel or bubble does not require Accessibility. It also does not authorize tapping arbitrary other applications. OEM hardware wake requires actual manufacturer SoundTrigger/DSP support and a manufacturer model; sideloading an APK cannot supply it.

The Shizuku provider declaration lives only in Pro/Admin manifests. The Accessibility service declaration lives only in Norm/Pro/Admin manifests, so Lite/OEM do not rely on removing a shared service declaration. The flavor guard verifies this boundary. Release builds use the [R8 9.1.29 compiler required for Kotlin 2.4 metadata](https://developer.android.com/build/kotlin-support), via the [documented compiler override](https://r8.googlesource.com/r8/+/refs/tags/9.1.29). Four optional Error Prone analysis annotations referenced by Tink are individually allowlisted; missing runtime crypto implementations still fail shrinking.

### What Omni System means

`oem-system` is a separate service application, paired with `oem-system-contract`. The manufacturer installs and grants it through the ROM configuration in [the OEM guide](../oem/README.md). The OEM assistant calls typed AIDL operations, while the broker checks its exact caller package, signing identity, signature permission, action allowlist, arguments, lock state and ROM provisioning before acting.

Implemented operations currently cover status, approved settings read/write, audio volume and Wi-Fi state. The assistant does not share `android.uid.system`, and the broker exposes no arbitrary shell. Hardware wake integration is separate. Omni System is not an Android replacement or a promise of universal privileged control; actual ROM signing, grants and device testing remain necessary.

Android 12+ consent screens declare the normal `HIDE_OVERLAY_WINDOWS` permission and check it before blocking overlays. Android 7 assistant activity handoff uses a compatible activity launch; public Downloads export explicitly rejects Android versions below 10 and offers Save as. These API guards do not add Accessibility or privileged automation to Lite.

### Startup, shutdown and diagnostics

Application startup now creates database/learning/repository/browser engines lazily. Lite does not initialize advanced ML/orchestration engines or scheduled-task infrastructure. Selecting Omni as the default assistant no longer eagerly assembles the whole brain. Launcher/extension discovery runs off Main. Remote event subscribe/unsubscribe also runs on IO, rejects stale callbacks and atomically reserves each service binding to avoid duplicate connections. Lite ignores old always-on sync preferences and cancels watchdog recovery for removed services; actual durable Chat work remains recoverable when the user reopens the app.

Microphone interruption uses a generation signal. The capture coroutine performs nonblocking frame reads with cancellation checks and a bounded no-audio deadline, then owns native stop/release on IO. TTS calls and connection cleanup run off Main rather than blocking service destruction on an audio/TTS Binder connection. This addresses identified blocking paths, but is not proof that a particular device's recurring ANR is fully resolved.

Crash reporting installs before providers and credential initialization. Logs are available in private device-protected storage, including direct boot; existing credential-storage logs remain readable. Android 11+ exit history records supplied ANR/native-crash/low-memory/other exit reasons, with bounded ANR traces when available. An uptime-based Main heartbeat reports one observed stall per blocked interval, ignores debugger pauses and never kills or restarts the process. Deep sleep does not count as a stall. An observed stall is labeled as a potential ANR, not a confirmed Android ANR.

The debug console refreshes when records arrive. Writes use a bounded queue, log count and record length, so diagnostics do not grow unbounded. Crash files are synchronous; caught failures and exit-history imports are best effort. Android/OEMs can omit exit records/traces; sudden native termination cannot execute a Java crash handler. Caught local voice failures now enter the console as well; private voice failures retain stage/type/frames without exception text or causes. All diagnostics remain local until the user exports them.

### Long Chat turns

Chat has no application-imposed token, tool-call or round ceiling in any flavor. Full loaded conversation history enters local rolling compaction off Main rather than a hard last-20-message cutoff; saved conversations remain intact. Per-response output uses the selected model's advertised output allowance, without the old 4,096-token application clamp. Known provider truncation (`length`/`max_tokens`) continues automatically in the same assistant response with a visible preserved prefix until completion or user Stop. Streaming UI updates are coalesced to avoid per-token layout pressure, with a final flush and durable checkpoint.

Usage/cost accounting remains active, with no run-budget denominator. Exact duplicate tools never execute again in the same run. A batch consisting entirely of rejected/duplicate requests enters final synthesis; repeated identical continuation text stops a stuck provider. Completed actions are not replayed during completion retries. Flavor authorization, confirmations, transport timeouts, provider context windows, quotas/rate limits and physical device memory still apply; removing an application cap cannot remove those constraints.

#### H3 Agent compaction budget

In budgeted Agent runs, history summarization uses a provider request only when its estimated input and reserved output fit the remaining run allowance. The input estimate includes the current history excerpt, earlier summary and complete system prompt. The local digest handles the remaining cases and retains the original and latest user messages. The runtime records provider usage when reported and uses the same complete-request estimator when native usage is missing.

The focused replay rejected a summary request with 2,400 tokens remaining that the old runtime sent to the provider. On a separate request without native usage, the old fallback charged 229 tokens against the complete-request local estimate of 1,817. These are deterministic fixture counts, with provider-billed usage and device performance still to be measured.

### Verification

Regression coverage includes stall deduplication/recovery/debugger behavior, long-history compaction without stored-history mutation, useful work beyond old run ceilings, same-response provider continuation/repetition/cancellation, non-serialized UI prefixes, private diagnostic file/console visibility, and ignoring obsolete Lite sync preferences. Android CI owns resolved dependency checks, flavor compilation/unit tests, API 30 UI tests, lint and release assembly. A physical Infinix/OEM device soak test is still required to validate the reported hours-apart behavior.


### Android 11 browser-dialog and R8 service-loader crash guards

Browser-owned native dialogs must pass through `BrowserDialogSafety`. The gate checks that the hosting Activity is
resumed, its decor still has an attached window token, and the originating WebView (when supplied) remains attached.
A late JS/permission/renderer callback cancels its pending WebView request instead of attempting to add a stale window.
`BadTokenException` and invalid-window-state races are contained at this boundary.

The release pipeline also builds the private Admin release locally (it is not uploaded as a public artifact) and
checks its R8 mapping for the exact class names and public zero-argument constructors used by Kotlin Coroutines'
Android `FastServiceLoader`. This verifies the reflection-only entrypoints that ordinary debug compilation cannot
validate.

## Fluid UI and performance

Motion policy, rendering behavior and performance verification for the application interface.

### Interface behavior

- All navigation destinations inherit short, reversible horizontal transitions with a restrained outgoing offset. Direction mirrors in RTL. Repeated taps use `launchSingleTop`.
- Shared motion policy: 260 ms navigation / 180 ms response; compact mode uses 180 / 120 ms. Devices with up to 4 GiB physical RAM, Android low-RAM devices, and battery saver use compact mode. Disabling system animator duration scale removes custom movement. Power/animation-setting changes update while running. Nonzero system duration scaling remains Compose-managed.
- Icon actions keep Material ripple, semantics and immediate clicks, adding a 0.94 press scale on the visual content through `graphicsLayer`; ripple, touch target and semantics bounds stay fixed. Disclosure panels use one animation policy. Shapes share an application-wide radius scale; individually specified component shapes remain intentional overrides.
- Chat and console follow the measured remaining tail distance in coalesced 64 ms bursts instead of restarting an animated scroll on every chunk. Dragging pauses following. Reaching the bottom, sending a new user message, or tapping the chat's jump-to-latest button resumes it. Session changes reset following. Viewport changes, measured item count/last-item size and scroll completion also trigger alignment after the IME or content changes size.
- Chat consumes Scaffold insets before applying IME padding, keeping the composer above the keyboard.
- Message formatting, Markdown segments, code highlighting, code line splitting and console redaction are remembered by their input. Reply lookup uses an ID map. Message rows expose content types and the streaming row has a stable key.
- The console cursor animates only while running, in a small drawing-only node. Compact/reduced motion uses a static cursor. Removed per-row visibility wrappers, nested size/disclosure animations, and repeated thinking-trace computation for unchanged inputs.
- UI flows use `collectAsStateWithLifecycle`, pausing below STARTED without cancelling the agent. Main ViewModels now belong to the Activity's ViewModelStore; analytics belongs to its navigation entry instead of being reconstructed during composition.

- History filtering, sorting, pinned partitioning and date grouping are cached by their inputs, including locale and date/timezone for group labels. Rows declare a shared content type.
- Analytics uses keyed lazy sections, so offscreen charts are not all composed together. Provider expansion and the Top Models tab use saveable state when sections leave/re-enter the viewport. Provider breakdown is computed once per stats snapshot.
- Browser display preparation is triggered by Activity context and session structure changes, rather than every title, URL or loading update. This avoids repeated tab persistence/reattachment on page-progress events.
- Agent Brain's status pulse reads its alpha only in drawing and becomes static in compact/reduced mode. Knowledge-type counts are computed in one pass for all filters.

### Validation and limits

No FPS, startup-time, memory, or battery improvement has been measured yet. This change is shared motion and identified hot-path work, not a claim that every runtime bottleneck is eliminated. Streaming Markdown still parses when its text changes; very large messages need on-device profiling before adding a background/incremental renderer.

`TailFollowTest` covers history reading during incoming rows and explicit resume on an emulator or device. CI includes an API 30 emulator job covering history reading, growing replies, reopening the console, reduced-motion disclosure, button click semantics and fixed touch bounds while pressed, plus Arabic/English Markdown rendering, copy and update without stale cached content. Check the completed job results for the tested revision.

Validation commands:

```sh
./gradlew :app:compileLiteDebugKotlin :app:testLiteDebugUnitTest :app:lintLiteDebug
./gradlew :app:connectedLiteDebugAndroidTest
```

On the Infinix Hot 10S and one newer Android device, verify:

1. Stream a long Arabic/English response with code. Drag into older messages; new tokens must not pull the viewport down. Tap the jump button and confirm the actual bottom of a growing message remains visible.
2. Open/close the keyboard, rotate, switch sessions, and return from the background during a run. Check composer positioning, active-run retention and absence of duplicate collectors.
3. Navigate across settings/providers/memory/analytics/brain/browser; test quick repeated taps and back gestures in LTR and RTL.
4. Toggle battery saver and system animations off while running; no cursor loop or custom movement should remain in reduced mode.
5. Profile a release build with Perfetto/Android Studio frame timing: compare navigation, long-history scrolling, streaming and console expansion against a recorded baseline. Targets: 16.7 ms at 60 Hz / 8.3 ms at 120 Hz; these are budgets, not measured achievements.

Official guidance: [Compose performance](https://developer.android.com/develop/ui/compose/performance/bestpractices), [navigation animation](https://developer.android.com/develop/ui/compose/animation/quick-guide), [lifecycle-aware collection](https://developer.android.com/topic/libraries/architecture/compose).

## Live agent follow-ups

In Agent or Team mode, and in the floating assistant, write a correction while a task is running and press **Send follow-up**. Examples: “Use Kotlin instead”, “Keep the existing database schema”, or “Also check the Arabic layout”. This continues the same task. It does not replace the original user message or create a separate session.

The composer shows when the latest follow-up was received and when it was applied. A separate Stop button cancels the run. Multiple follow-ups stay ordered; later corrections override conflicting earlier instructions. Normal Chat continues to use its existing send/stop behavior.

### Execution contract

- Each run owns its `RunSteering` queue. It is not a singleton and is not reused between sessions.
- A correction interrupts model generation and its retry waits. Single-agent execution keeps its conversation, closed tool-result groups, total token usage, iteration ceiling, and elapsed-time limit.
- Every tool dispatch and retry checks the plan revision. An obsolete action that has not started returns a skipped result without invoking the tool. A tool already in flight is allowed to settle under its existing timeout; there is no promise to undo side effects or stop external jobs that were already accepted.
- Team workers share a broadcast revision. A redirected worker stops at a safe boundary. The coordinator waits for the whole old wave, preserves public tool observations and completed-task evidence, and replans remaining work. One worker's redirected model call does not cancel another worker's in-flight tool.
- Team replanning retains the logical run's token ceiling. Interrupted model calls without usage metadata retain input/observed-output estimates; interrupted planner calls reserve a bounded estimate. Provider-side billing after cancellation can differ from these estimates. Previous execution evidence is bounded and redacted; shortened evidence is marked so the new plan must verify current state. Provider reasoning and partial drafts are excluded from the team handoff.
- Final completion is sealed against the current revision. A follow-up accepted before sealing must be considered before a final answer can be published. A submission after sealing leaves the draft available for the next message.
- Follow-ups are saved as user messages in order, after the original message. Final-response saving waits for accepted follow-up writes. Failed persistence is surfaced in the UI. File imports block follow-up submission. Session changes, Stop, and run cleanup disable steering in the affected composer.
- Pending approval proposals from the old route are resolved as denied. The assistant's action guard is refreshed from the latest typed request. Tool availability, target scope, flavor restrictions, and approval gates remain enforced.

### Limits

Live follow-ups accept text. Remove selected attachments before submitting a correction, or send them when the task finishes. Each follow-up allows up to 16,000 characters; a run allows 64 follow-ups and 64,000 total follow-up characters. Oversized requests are rejected without silent truncation.

Automatically matched learned tasks keep their existing zero-model-token fast path and separate pause/resume controls. If an agent is already executing a learned routine tool, a follow-up requests a pause at the routine's next step boundary before model continuation.

Replanning reuses evidence but still depends on the model's judgment. It must verify existing state before repeating a mutation, disclose uncertain outcomes, and perform newly requested work under the application's ordinary permissions. Voice input that sends through the assistant's chat controller uses the same follow-up path.

### Regression coverage

`RunSteeringTest`, `AgentSteeringTest`, and `SwarmSteeringTest` cover ordered updates, run isolation, model cancellation, stale revision rejection, mutation-batch skipping, preserved tool evidence, parallel worker barriers, and completion sealing. `ChatSurfaceTest.liveFollowUpSendsWithoutStoppingAndKeepsIndependentStopControl` covers the two composer controls on Android.

## Learned tasks: demonstrate, review, run locally

Omni's `task_manager` is a Taskly-style todo list. Its old `semantic_ui` macros are process-local coordinate/action recordings. Neither is a durable executable skill. Learned tasks add a separate, versioned execution layer alongside prompt-only `SKILL.md` skills.

### User flow

Open **Settings → Agent Skills → Learned tasks**.

1. **Learn drafts from agent actions** saves disabled drafts after a normal agent task produces a final answer. The switch can turn capture off. A final answer does not prove the recorded task succeeded; failed, unsupported and uncertain operations become decision checkpoints.
2. **Teach live** starts an explicitly requested semantic demonstration. Open the target app and demonstrate. Notification controls and the floating assistant let you insert a decision, stop/save, or discard. Accessibility and visible notification controls must be available. Captured editable text is replaced with a runtime parameter, never copied into the recipe. Password/OTP/payment-like fields require user handoff. Scroll events with no reliable target/direction become decisions.
3. **From video** uses the Android file picker and samples eight frames locally from a clip up to five minutes. The review surface also supports adding, removing and reordering steps. Review samples yourself or choose **Interpret samples with Omni**, which sends selected samples through the configured vision model. Interpretation can cost tokens; importing, editing and local replay do not call a model. Video pixels do not reveal reliable view IDs, hidden app state, every tap, or all actions between frames. Imported steps begin as decisions, not executable inferred taps.
4. **Review** lets you edit trigger phrases, action/decision kinds, app identity, target text/accessibility label/view ID, runtime input and expected-result identity. Approve and enable after reviewing. New drafts and agent edits never enable themselves.
5. **Run** executes the reviewed recipe through the existing tool stack. Captured UI demonstrations receive an explicit, reviewable app-launch entry point; launching is skipped when that app is already foreground. Alternatively, use an approved exact phrase in Agent/Auto mode or the floating assistant. `Search for {{query}}` can bind a changing query; the TYPE step must use the same `{{query}}` parameter name. Unrecognized or ambiguous wording uses ordinary agent routing rather than guessing a task.
6. **Pause / take over** is available in Learned tasks and in the floating assistant while a task runs. It takes effect between actions. Failed, missing or ambiguous targets and missing/unobserved outcomes preserve a checkpoint. **Help with step / Ask Omni** supplies the pending cursor and instructions to inspect current state, not restart the entire task. After completing/verifying a paused action, the user can explicitly continue. Agent resume advances only when the taught expected result can be observed. A pause before an action resumes that same action.

### Execution and token boundary

The `AgentPipeline` fast path precedes provider resolution, API-key reads, memory retrieval and prompt compilation. A local task uses zero model requests/tokens. Auto mode checks for a matching task before complexity classification. The explicit Run button also bypasses completion providers. Existing flavor/tool/assistant/OmniLink permissions and confirmation gates still apply, and confirmation UI itself needs no model tokens.

UI selectors are package-scoped and freshly resolved on every action. Text, view ID, accessibility description and class criteria are conjunctive; more than one matching node is ambiguous. Screen coordinates and transient `N1` IDs are never persisted as targets. Reads wait briefly for UI transitions without repeating mutations. TYPE requires a successful read-back. CLICK/LONG_CLICK/SCROLL without a taught outcome pause for verification instead of reporting completed business outcomes.

Replayable native operations currently include semantic UI, a conservative observation allowlist, app launch, and explicitly pinned OmniLink capabilities. OmniLink payloads are runtime parameters; JSON is checked before dispatch and the existing capability consent/trust policy is re-evaluated. Shell scripts, arbitrary browser mutations, destructive app-manager actions and unsupported tools remain agent decision checkpoints.

### Durability, interruption and privacy

- Atomic per-record files live in app-private storage. No Room migration or server is required. Recipes are revisioned. Editing/disabling/deleting a recipe prevents further steps and invalidates old revision cursors.
- Checkpoints are committed before a mutation. A killed process restores unfinished runs as paused, with no automatic retry. Resume never blindly repeats an uncertain side effect.
- A process-wide mutex prevents two local runners from manipulating the screen at the same time. Completed checkpoint retention is bounded; parameter maps are transient and capped, and are omitted from saved runs and returned checkpoint text. Re-enter parameters after a process restart.
- Captured UI inputs/tool outputs are not persisted into executable recipes. Explicit task names, trigger phrases, selectors and user-written lesson instructions are saved. Video samples remain private until the user asks the selected model to interpret them. Deleting the recipe deletes its checkpoints and video evidence.
- Learning is recipe compilation and selective handoff, not model-weight training. Variable steps remain decisions unless a user reviews a reliable replacement. Semantic identity tolerates moved controls, but cannot guarantee replay after arbitrary app redesigns or inaccessible canvas UI.
- A live demonstration buffer is process-local until Stop & save; an interrupted recording must be demonstrated again. Agent-run capture is per run, never shared across concurrent workers.

### Implementation

`data/routines/` contains models, validation/matching, storage, the runner, UI resolver, learning hub, video sampling/observation bridge, teaching controls and `learned_routine`. `LearnedTasksPanel` owns review and local run controls. `SemanticUITool` dispatches the replay actions using fresh roots. `CompositeToolManager` keeps every replayed tool behind its normal gates.

The `learned_routine` tool exposes list/inspect/save_draft/run/status/resume/pause/teach_start/teach_decision/teach_stop/video_frame. A tool-requested teaching session uses the existing confirmation gate. A model cannot pass the user-only “I completed this step” override or enable a draft.

### Validation

The 29-test focused JVM suite covers exact/ambiguous matching, Arabic and variable binding, invalid identities/tool replay, input parameterization, durable checkpoints, zero-provider replay, no mutation retries, decision and interruption cursors, recipe revision changes, native replay restrictions, malformed OmniLink JSON and image payload separation/non-vision limits. The new Android adapters and Compose panel were also compiled against Android/Compose APIs with narrow stubs for existing app collaborators. This is not a complete Android/NDK build or on-device end-to-end validation; CI and a real device still need to exercise notification controls, accessibility event capture, overlay confirmation, video decoding and target-app transitions.

Android APIs: [AccessibilityEvent](https://developer.android.com/reference/android/view/accessibility/AccessibilityEvent) and [MediaMetadataRetriever](https://developer.android.com/reference/android/media/MediaMetadataRetriever).

## Consented device and lock-screen access

Open **AI Settings → Omni on your screen → Device access → Lock screen and sensitive access**. Every new scope is disabled by default. Enabling a scope requires a local explanation and Android identity confirmation. Admin/OEM automatic confirmation does not grant these scopes. Disabling is immediate; revoking all also deletes the local PIN.

| Scope | Behavior | Limits |
|---|---|---|
| Wake the screen | A private Activity asks Android to turn the display on; the result checks `PowerManager.isInteractive` | Android can block background Activity starts; no unlock is implied |
| Request Android unlock | `KeyguardManager.requestDismissKeyguard`, with callback and locked-state verification | Secure devices require Android authentication; Device Admin is not unlock authority |
| Assistant on the lock screen | Native voice assistant/keyguard host or translucent Activity with a private locked panel | No existing messages, console, attachments or grant controls; local voice conversation is a separate opt-in; OEMs may hide application bubbles |
| Inspect the lock screen | Semantic controls exposed by Android's Accessibility service | General gestures, raw XML dumps, screenshots and credential field readers are blocked while locked |
| Inspect and operate Settings | Semantic/visual access and ordinary interaction with the device's Settings package | Android protected-window and password restrictions remain; existing action approval gates still apply |
| Use a local unlock PIN | Admin-only AES-GCM/AndroidKeyStore vault; choose a 15-minute one-shot permit or remembered authorization until revoked | Standard `com.android.systemui` PIN keypad only; no patterns/passwords, coordinates, shell input or guessing |
| Enter a spoken unlock code locally | Separate Android-authenticated opt-in; offline recognition of a PIN, explicitly spelled password, or numbered pattern; explicit confirmation and one submission per voice session | Supported native SystemUI controls only; no credential storage, chat transcript, cloud recognition or automatic retry; audible codes and recordings can be replayed |

### Private spoken unlock

Configure [Hi Omni local voice](HI_OMNI_LOCAL_WAKE.md), install an offline speech model and offline Android spoken voice, and enable **Local voice conversation after wake**. Grant **Request Android unlock**, **Assistant on the lock screen** and **Enter a spoken unlock code locally** through Android identity confirmation. Screen-off activation additionally needs the wake-screen permission and lock-screen listening enabled. Start listening while the phone is unlocked.

After the chosen phrase (default “Hi Omni”), request unlock or a task requiring the screen. The local session presents Android's own keyguard, asks for the credential privately, and waits for “confirm”. Say PIN digits individually; spell passwords with explicit letter case and symbol names; describe patterns with numbered points: top row 1–3, middle row 4–6, bottom row 7–9. Android's intermediate-point rule is applied. The code is never repeated or sent to the chat provider. Android validates the single submission. A pending task resumes only after keyguard reports unlocked. Unsupported controls, low recognition confidence, refusal, timeout or revocation require manual unlock.

`device_admin(action="request_unlock")` and screen-dependent tool preflight prefer an authorized saved PIN. Without that authorization, they use the private voice session when configured, otherwise open Android authentication and wait up to 60 seconds for a fingerprint or device code. A failed selected credential route never falls through into another one. `device_admin(action="status")` reports the first missing voice prerequisite: the separate device grants, selected assistant, local conversation, speech model, microphone, or connected Accessibility. Android Device Admin, Device Owner and Shizuku are not substitutes for keyguard authentication. The status also reports saved PIN authorization and any paused remembered attempts.

The assistant hides its window without cancelling the running conversation before handing the screen to Android. The native keyguard request starts only after the host is resumed and its window has focus. Concurrent hosts are refused. Android callbacks are reconciled with the actual locked state for up to 1.5 seconds: a cancellation racing with a biometric unlock can succeed, while a success callback with a still-locked device cannot. Consent revocation stops the pending host; recreation keeps the original deadline. A closed/unsupported native prompt stops private speech collection and never causes a second credential attempt. If authentication still fails, the checkpoint explicitly waits for manual user action before continuation.

With **Wake the screen** plus **Assistant on the lock screen** or **Request Android unlock** enabled, lock-screen activation holds the display for up to **120 seconds**. One monotonic deadline follows the session from the assistant to Android authentication; UI handoffs and recreation do not restart the timer. A timed display wake lock bridges the period when SystemUI covers the app, while attached app windows use `FLAG_KEEP_SCREEN_ON` as a fallback. It does not use wake-on-acquire flags. Unlocking, explicit screen-off, closing the conversation or revoking the grants releases the hold. Android screen-off/window dismissal while a locked task or voice session is active preserves the conversation instead of interpreting it as a user cancellation. Explicit Close still cancels it.

A standalone `wake_screen` or `request_unlock` starts a fresh two-minute lease when the request is accepted, including after an earlier lease was released or expired. Private voice requests capture this origin before showing their assistant host. Calls from an existing assistant session, subsequent credential hosts and Activity recreation continue the original deadline; they do not renew it or undo an explicit screen-off.

Lock-screen presence uses the selected Android voice assistant or an activity with `showWhenLocked`. Ordinary floating bubbles can appear over Settings when Android allows application overlays. Authentication windows and system pages using `HIDE_OVERLAY_WINDOWS` may hide them: neither Device Admin nor Shizuku grants an unrestricted window above every native credential/system screen. The assistant deliberately hands credential entry to SystemUI and hides conversation content during that phase.

Spoken unlock shares the local credential input gate with saved-PIN entry. Ordinary Accessibility observation, captures and actions are suspended throughout private code input. Direct PCM recognition alternates with offline TTS; it does not start Google's recognizer or its repeated tones. Speaking a real password aloud is susceptible to overhearing and replay, so voice matching is never treated as authentication. Protected windows and OEM restrictions remain in force. No source-level test establishes compatibility with a particular phone.

### Local PIN setup

1. Enable **Request Android unlock** and **Use a local unlock PIN**, confirming your identity in Android for each.
2. Enter the real device PIN into **Device PIN (local only)** and choose **Save local PIN**. The field belongs to a screenshot-protected, overlay-protected Activity and is not saved in Compose restoration state.
3. Choose **Remember PIN authorization** and confirm your identity again to keep authorization until you revoke it. It survives app process restart, device restart (after the first manual unlock), app updates and elapsed time. Clearing app data or uninstalling removes it. Existing installations and temporary permits are never silently upgraded to remembered authorization. Alternatively, **Authorize one PIN attempt** retains the in-memory, monotonic 15-minute option; choosing it replaces remembered authorization.
4. Ask Omni to unlock using `device_admin(action="request_unlock")` or `device_admin(action="unlock_with_saved_pin")`. These actions have no PIN parameter. The executor opens native keyguard and waits up to eight seconds for the supported empty SystemUI keypad, checks visible controls and consent, then authorizes exactly one input before the first digit. It verifies Android's locked state before reporting success.
5. Remembered authorization persists after a verified successful unlock, so the next requested unlock does not need another local authorization. Before any PIN decryption or input, the executor synchronously persists a paused state. Failed input, timeout or process interruption leaves attempts paused; another tool call or process restart cannot retry the credential or automatically switch to voice. Use **Resume saved PIN attempts**, with Android identity confirmation, after correcting the problem. Unsupported/absent keypads stop before input and do not consume a permit or pause an unused remembered grant.
6. **Revoke PIN authorization** stops its use without deleting the stored PIN. Saving a replacement PIN clears its previous authorization. Disabling **Request Android unlock** or **Use a local unlock PIN** revokes remembered authorization; **Delete PIN and revoke** or **Revoke all access above** also removes the credential and its key. These controls are available locally; model/tool requests cannot grant or resume permission.

The PIN is never sent to an LLM, echoed in tool results, put in a shell command/clipboard, recorded in a learned routine, or persisted in conversation history. Ciphertext lives in `noBackupFilesDir`; the key lives in AndroidKeyStore. User consent preferences are excluded from cloud backup and device transfer. The vault deliberately uses device-local encryption with a separate authenticated user authorization (temporary or remembered): a hardware key requiring authentication on every decryption could not be used while the device is subsequently locked. This feature cannot unlock credential-encrypted storage before the first manual unlock after boot. The saved PIN is not validated against Android at save time; Android validates the single actual keypad attempt.

### Tools and privacy enforcement

```text
device_admin(action="status")
device_admin(action="consent_settings")
device_admin(action="wake_screen")
device_admin(action="request_unlock")
device_admin(action="unlock_with_saved_pin")
device_admin(action="lock_screen")
device_admin(action="audit_log")
```

Existing password-length and timeout policy actions now validate bounded numeric inputs and report Android policy denial correctly. Unlock reports `UNLOCKED` only after Android's keyguard state verifies it; launching setup or a prompt reports user action required. The full agent and floating assistant share the same checks. The structured tool dispatcher, Accessibility snapshot/actions, assistant image attachments, live capture and learned-event recorder enforce the new boundaries. A Settings consent grants no new Android entitlement and never disables `FLAG_SECURE` or `HIDE_OVERLAY_WINDOWS`. Raw privileged terminal commands retain their existing explicitly authorized root/shell policy; these scopes constrain the structured device tools, not a sandbox around arbitrary root scripts.

### Verification

`SavedPinAuthorizationTest` covers persisted grants across process recreation, repeated successful requests, failed/interrupted input, authenticated resume, write failures, revocation with late callbacks and removed app data. `DeviceConsentPolicyTest` covers independent scopes, denial of lock-screen screenshots/mutations, normal-app compatibility, one-shot consumption, exact expiry, revocation and process restart. `DevicePinVaultTest` runs on a real Android device/emulator and checks ciphertext, tamper rejection, zeroing (including callback failure) and deletion. `ProtectedSemanticObservationTest` checks password/PIN privacy in the semantic tree, executive summary and form placeholders.

`KeyguardUnlockSessionTest` covers lifecycle readiness, one prompt per host, delayed biometric state after cancellation, false success callbacks, revocation, deadline boundaries and stale callbacks. `VoiceSessionPolicyTest` checks every private voice unlock prerequisite and keeps credentials out of ordinary task routing. These JVM tests cover policy/state transitions; they do not simulate OEM SystemUI or establish physical-device support.

```sh
./gradlew :app:testAdminDebugUnitTest --tests '*DeviceConsentPolicyTest'
./gradlew :app:compileNormDebugKotlin :app:compileAdminDebugKotlin
./gradlew :app:connectedAdminDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnidev.workspace.data.admin.DevicePinVaultTest
```

Device checks: denied-by-default scopes in Admin; enable/deny Android identity confirmation; revoke while assistant is visible; lock during an open conversation; unsupported OEM keypad; wrong PIN (one attempt only); manually unlock after failure; background Activity launch denial; first boot before manual unlock; Android 11 and Android 12+ protected Settings windows. Source checks and JVM policy tests do not establish OEM keypad compatibility.

References: [KeyguardManager](https://developer.android.com/reference/android/app/KeyguardManager), [showWhenLocked](https://developer.android.com/reference/android/app/Activity#setShowWhenLocked(boolean)), [secure sensitive activities](https://developer.android.com/security/fraud-prevention/activities), [Android Keystore](https://developer.android.com/privacy-and-security/keystore).

### Assistant screenshots and attachment context

The unlocked floating/native assistant permits ordinary user screenshots. Its host applies `FLAG_SECURE` while locked or entering a private credential and refreshes on screen-off/unlock; enrollment, device-consent and native unlock activities retain their own protection. This does not change capture restrictions of the foreground app.

Context admission and fallback token accounting share a media estimate. Base64 image transport is never counted as plain-text tokens; each inline image uses a conservative 4,000-token proxy, independently of encoded length, while native provider usage remains authoritative. A file path alone is not an inline image. The newest message and its image payloads remain intact during trimming. Three images and a selected file path no longer trigger a multi-million-token local rejection. Up to ten attachments, including the selected screen, are accepted; the 10 MiB individual and 15 MiB combined byte limits still apply. These byte limits are distinct from provider image counts and context windows. Actual oversized text is still rejected rather than silently changed. See [Google’s token-counting documentation](https://ai.google.dev/gemini-api/docs/tokens) for provider-native multimodal counts.

## Accessibility observer ANR regression

The supplied Android 11 trace identifies `onAccessibilityEvent -> refreshRootNode ->
updateRootNode -> countNodes -> AccessibilityNodeInfo.getChild` on the main thread.
Each event previously performed two recursive full-tree scans. The 40 GB allocation
figure is cumulative across the process lifetime; it is not a 40 GB resident heap.

### Repair

- Event callbacks now enqueue a conflated refresh. One background observer performs
  root lookup, consent checks and a single iterative classification pass. It waits
  500 ms after completing a refresh before accepting the next pending refresh.
- The heuristic pass visits at most 256 nodes, requests at most 255 children, and
  descends at most 48 levels. It stops starting child requests after 120 ms. Android
  Binder calls already in flight cannot be preempted by this budget; they stay off
  main and cannot cause a growing queue of replacement workers.
- Partial scans do not declare a small/loading screen. Every acquired child and
  discarded root is released, including exception and cancellation paths.
- Publication is constant-time on main. Generation checks reject results completed
  after invalidation, consent changes or disconnect. Equal Android node identities
  do not leave StateFlow holding a recycled older wrapper.
- Teaching events use a bounded, session-tagged queue and are copied only during
  an active recording. No remote node lookup holds the teaching-state monitor.
  Overflow discards the affected recording rather than silently omitting actions.
- Accessibility subscribes only to events consumed by observation or teaching.

### Automated verification

`BoundedTreeWalkTest` covers deep/wide trees, null children, a simulated five-second
IPC response, cleanup after metadata failure and complete small trees.
`ConflatedRefreshLoopTest` covers a 10,000-event burst, a trailing refresh and
shutdown while work is in flight. The Android state-manager tests cover equal node
wrappers, invalidation during a scan and clearing stale loading metadata.

```bash
./gradlew :app:testAdminDebugUnitTest :app:testLiteDebugUnitTest \
  :app:compileAdminDebugAndroidTestKotlin
./gradlew :app:connectedAdminDebugAndroidTest \
  -Pandroid.testInstrumentationRunnerArguments.class=com.omnidev.workspace.data.accessibility.AccessibilityStateManagerTest
```

### Device validation

Use an Android 11 device, preferably Infinix X689, with the Admin accessibility
service enabled. Scroll a large web page and long lists continuously, switch apps,
open/close the assistant overlay, and leave the service running through a normal
background session. Verify that Omni remains responsive, observation refreshes
continue during scrolling, and the observer thread count stays constant.

Record, stop and restart teaching while switching apps. Confirm old queued events
never enter the new recording. Disable accessibility or revoke device consent
during a refresh and verify the root stays cleared until a new authorized refresh.
Compare allocation rate and main-thread stall reports with the prior build under
the same workload. Unit tests do not establish a measured device speedup or prove
the absence of unrelated ANRs in manual semantic tools or OEM firmware.
