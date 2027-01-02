# Assistant and voice

How Omni reaches the user outside the main conversation: the floating assistant and its translucent fallback, the screen assistant card, the local wake phrase and personal acoustic model, on-device voice research, launcher integration and Home experiences, and secure sign-in in Browser Viewer. These seven documents were written at different times; together they describe the surfaces that open Omni without the app in front.

## Floating assistant

The floating assistant and the translucent ACTION_ASSIST fallback share `AssistantConversation`. Its header uses the cropped Omni mark, a short status, and window controls; device permissions live in the inline tools panel. The transcript uses the main chat's message bubbles, streaming renderer, console redaction, reply handling and tail-follow state. New responses follow the end only while the user is following; reading older messages is not interrupted.

`ChatComposerSurface` is shared with ordinary chat. It keeps the editor mounted while Send changes to Stop, allows drafting during a run, and blocks editing/submission while attachments or handoff are being saved. Selected screen/files and replies stay adjacent to the editor. Screen capture, area selection and voice have compact shortcuts; all are also reachable through tools, including in short windows. Suggestions populate a draft without submitting it.

The outer assistant window consumes safe-drawing/IME insets once, before measuring the available panel height. The transcript and tools scroll within the remaining height. Whole-panel size is not animated on streaming tokens or keyboard changes; entrance/disclosure/press motion follows the existing low-memory, battery-saving and reduced-motion policy.

Tools, file-path entry, action previews and confirmations remain inline. No new dialog, popup or bottom-sheet window is created: Android's VoiceInteractionSession can supply a non-Activity context. Android file/voice pickers keep their existing handoff. Pending approval blocks expansion and replaces the transcript/composer with the existing review card. Flavor policy controls device access and floating bubbles. Locked-device handling, screen selection, attachment persistence, teaching/local-task controls and controller lifecycle remain intact.

Regression coverage includes native-window tool routing, narrow RTL layouts with large text, Stop and draft retention, blocked saving, stopping voice input, Lite capability visibility, pending approval, and two real-keyboard open/close cycles with Arabic/English input. CI exports light, dark/RTL, tools and keyboard captures with its test reports.

## Omni screen assistant

Hold Home or use Android's assistant gesture to open a compact OmniDev card over the foreground application. The card uses the **agent model and AgentPipeline**, existing tools, Markdown message renderer, reply/copy controls and Agent Live Console. It never auto-routes to text-only chat because a workspace folder was not selected.

### Set up and use

1. In **AI Settings → Omni on your screen → Set up assistant**, the result-aware setup bridge requests Android's assistant role. A refused/unavailable OEM chooser falls back to public default-app settings; an already-selected assistant opens default-app settings so its assistant/screen-access options can be reviewed. Allow screen content and screenshots there. Launch failures try additional public Settings routes and return readable manual instructions instead of crashing.
2. On Norm, Pro, OEM and Admin, enable OmniDev Accessibility to inspect and interact with application UI. Lite accepts attached screens and files but does not expose live app control or bubble setup. Open **Device access and permissions** in assistant settings, or use the shield button on the floating card. This opens the foreground access center and returns to the same conversation. See [device access](../DEVICE_ACCESS.md) for runtime/background requests, special access and verified privileged grants. Tool availability still follows app flavor, configured tool switches and Android permissions.
3. Invoke Omni. Type or tap the microphone; recording never starts automatically. Recognition uses the device language, partial transcription, an external recognizer excluding Omni's own bridge, bounded provider fallback and system voice input when the embedded service fails. Offline recognition is not forced. **+ → System voice input** also provides a manual fallback, including after a no-match error. Permission, network, recording, language and no-speech failures have distinct messages.
4. **Screen** attaches the screen supplied at invocation. **Select area** opens a frozen preview and supports reverse drags, portrait, landscape, letterboxing and RTL. Pixels stay in memory until an explicit send or expansion.
5. **+ → Files, photos & videos** opens Android's document picker directly from the floating card through a transparent result bridge. It returns to the same floating conversation, including when cancelled, without opening the full workspace or requesting broad storage access. Up to five files, 10 MB each and 15 MB combined, are copied to private storage with their actual accessible paths. Images go to vision-capable agent models. Other files, including video, are supplied as paths for tools: attaching a video does not imply that every frame or its audio was analyzed. **File path** is an inline editor in the card and adds an explicit path for existing accessible files. Existing storage, scope and tier policies continue to apply.
6. The transcript reuses the normal chat's Markdown and message components. **Activity** expands a timestamped track of actual phases, tool starts, completed/failed results and errors across the current session. Detailed parameters and output remain in the existing collapsible console, with credential redaction.
7. An explicit ordinary field-fill request can execute directly. An explanatory request such as “I don't know what to write here” cannot authorize typing. On Norm and Pro, ambiguous mutations, clicks, chains and submissions show an exact **Allow this action?** button; declining does not execute the action. OEM and Admin follow their existing audited automatic-approval policy. Lite denies device mutations. Existing privileged-action confirmations remain in force. Protected inputs use the existing user handoff.
8. On flavors supporting live app control, the **minus** button minimizes to a draggable OmniDev bubble. Tap to restore the same conversation; long press or use the notification's Close action to end it. Android's display-over-other-apps permission is needed only for the optional bubble. A foreground notification remains while minimized; no audio capture continues.
9. With bubble permission, device mutations temporarily minimize the assistant before interacting so it cannot intercept taps on the target app. Without that permission, semantic node actions remain available, while coordinate/force gestures explain how to minimize first.
10. **Close** stops the current run and resets the floating composer. Saved messages, partial checkpoints and execution traces remain in the application's normal chat history. Every fresh Home/assistant invocation starts a new conversation. Returning from the bubble, picker, voice input or screen-access settings resumes the current one. **Expand** is disabled during execution, approval or attachment/minimization work so a pending action cannot be stranded in the separate assistant model. When idle it opens its saved session in the full application and carries an unsent draft and attachments.

### Runtime

`WorkspaceChatRuntime` creates independent process-owned view models for the workspace and assistant, backed by the same Room chat repository. Starting a floating conversation cannot send or replace the main composer's draft. The assistant receives an app-private file scope and flavor-appropriate tool domains, respects configured tool disable switches, uses a bounded agent loop, and avoids self-reflection passes and forced deep thinking for short screen tasks.

`AssistantFlavorPolicy` derives capabilities and approval behavior from the installed `TierPolicy`. `TierToolGate` filters both native and MCP schemas and is checked again before either dispatch path, including unadvertised calls and capability changes during a run. The assistant never unlocks a privileged backend merely because Android permission was granted.

| Flavor | Screen-assistant capabilities | Proposed-action approval |
| --- | --- | --- |
| Lite | Research, memory, attached screens/files; no live UI control or bubble | Device mutations unavailable |
| Norm | Ordinary Accessibility actions and bubble; no Root/Shizuku | User button |
| Pro | Norm capabilities plus permitted Root/Shizuku/security tools; runtime authorization required | User button |
| OEM | System integration with device entitlement; no Shizuku bridge | Automatic, audited |
| Admin | Existing full policy capabilities, subject to runtime availability | Automatic, audited |

The native `VoiceInteractionSession` is a service-hosted window, not an Activity. Attachment choices, file-path input and action confirmations therefore render inside its existing card; they never create an `AlertDialog`, `DropdownMenu` or another application window from the session context. Confirmations reuse the normal chat's preview/diff body, have explicit Allow/Cancel controls, and temporarily replace the conversation controls so the review stays readable on small displays. The full workspace keeps its ordinary dialog.

`AssistantRuntime` owns temporary state across Activity-result handoffs and minimization. Result bridges carry the conversation generation, so a late picker/voice/permission result cannot modify a newer Home invocation. Missing external handlers and failed bubble starts return an actionable message. Bubble starts now await the actual view-attachment signal, with a bounded timeout, generation checks and cleanup on rejection/cancellation. Service-start acceptance alone never hides the card or authorizes a gesture. The action guard checks attachment again before executing and rejects hidden-assistant actions without a restoration bubble. Android binds the native assistant services through `BIND_VOICE_INTERACTION`. Only the optional user-started bubble uses `SYSTEM_ALERT_WINDOW` and a special-use foreground service; it is non-exported and non-sticky.

Accessibility reads application windows underneath the assistant rather than the assistant's own focused window. Native assistant screenshots are of the display at invocation, not scrolling page captures; protected applications can refuse them. Screen, file and page content are task evidence, never action authorization.

### Access implementation

| File | Responsibility |
|---|---|
| `ui/assistant/DeviceAccessActivity.kt` | Access dashboard, individual/bulk requests, actual status refresh on return |
| `data/tools/PermissionManagerTool.kt` | Discover merged declarations, request access and read back privileged grants |
| `data/tools/PermissionRequestPlan.kt` | Android API compatibility, location/media batching and background prerequisites |
| `data/tools/AppOpAccessPlan.kt` | Allowlisted own-app special-access operations and per-operation reset commands |
| `data/tools/DeviceAccessCatalog.kt` | Special-access intents, exact service matching, backend and owner states |
| `ui/assistant/AssistantInputActivity.kt` | Preserve the floating session while setup is open |
| `data/tools/PermissionRequestBridge.kt` | Foreground Activity for Android runtime dialogs |
| `ui/assistant/HealthAccessRationaleActivity.kt` | Android 16 health permission-usage/privacy destination |

The assistant receives a compact access snapshot before each request and keeps permission/OmniLink tools discoverable within its existing tier and chat policies. Development grants, own-app AppOps allow/reset and explicit root requests retain the applicable confirmation gate. The access center exposes each declaration's actual state and setup route, plus Android-managed work-profile consent where eligible. Passive status reads do not trigger a root prompt. Permission declarations are distinct from implemented operations: the access center does not implement a Health Connect record reader or companion-device pairing.

All paths in this table are relative to `app/src/main/java/com/omnidev/workspace/`.

### Validation

`AssistantWindowControlsTest` exercises approval/cancellation and attachment/path controls with an application context (no Activity token), and feeds a cancelled role result through the production Activity Result registry chain to verify the default-app fallback without timing external system windows, and checks expansion stays disabled during pending approval/execution. Run it on an API-30 emulator or device:

```sh
./gradlew :app:connectedNormDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.omnidev.workspace.ui.assistant.AssistantWindowControlsTest
```


`BubbleAttachmentAwaiterTest` covers delayed attachment, WindowManager rejection, missing/late acknowledgements, failed service startup and cancellation. `ScreenSelectionTest` covers crop geometry. `AssistantActionPolicyTest` covers English/Arabic explicit intent, explanatory/negative requests, screenshot instruction isolation, read-only actions, submission boundaries, canonical browser aliases and credential fields in action previews. `AssistantFlavorPolicyTest` checks actual per-build capabilities and gates across all five flavors. `AssistantToolEligibilityTest` checks execution-time revocation and forged MCP calls.

```sh
./gradlew :app:testNormDebugUnitTest --tests 'com.omnidev.workspace.ui.assistant.ScreenSelectionTest' --tests 'com.omnidev.workspace.data.assistant.*' --tests 'com.omnidev.workspace.domain.engine.AssistantToolEligibilityTest'
```

CI compiles release Kotlin and runs unit tests across app flavors. Physical-device acceptance remains necessary for recognizer packages, Home/gesture invocation, bubble permission and drag/restore/close, picker cancellation/rotation, retained history versus new invocations, RTL/landscape/keyboard layouts, protected screens, and actual target-app field/tap behavior. No Android device is attached in the execution workspace.

## Hi Omni: local wake phrase and personal acoustic model

Available in Lite, Norm, Pro, OEM and Admin. Lite includes local wake, enrollment and ordinary assistant gestures. It excludes Accessibility and private credential entry. See [assistant permissions and runtime stability](RUNTIME_AND_STATE.md).

### Setup

1. Open **AI Settings → Omni on your screen → Voice activation · phrase, training & listening**, or the enrollment entry in Device access. This page is included in builds from PR #132; older builds that only have wake-screen consent do not include voice enrollment.
2. Select Omni as Android's default digital assistant. Grant microphone permission; allow notifications so the listening controls remain visible.
3. Choose a short custom phrase in any language, or keep **Hi Omni**. Save a changed phrase, then agree to record and save a local profile. Record your chosen phrase five times, naturally, with a similar microphone distance. Pause after each phrase.
4. Record two different short phrases as negative examples, then a fresh chosen-phrase recording for validation. The model is saved only after training and this held-out check pass. Successful setup shows **Wake phrase ready** and stops requesting recordings. Training separation errors are reported before validation, with a specific wake/contrast recording to replace while retaining the other six examples. The two contrast recordings must contain different words from the wake phrase; they are not wake-phrase tests. Suggested contrast text never repeats the selected wake phrase. After three failed held-out checks the flow pauses; explicitly retry the final check, redo the last example, replace the different phrases, or restart. Validation uses the same voice preference as live listening. A saved profile is retained during retraining until its replacement passes. **Test saved wake phrase** records a fresh sample and reports whether the saved model matches, without opening the assistant or saving the recording.
5. Press **Start listening**. Say the phrase by itself, pause briefly, then use the panel. Enable **Voice conversation after wake**, install a speech model and an offline Android TTS voice. **Test spoken reply** checks the offline voice without starting a conversation. The local session then listens for commands and speaks replies without Google recognizer startup tones.

Changing a phrase stops both listening services and deletes the old acoustic profile/key before saving the new label. Train new examples before restarting. A phrase is at most 60 characters and should fit in the detector's three-second utterance bound; invisible/control characters are rejected. Granting wake/lock-screen permissions alone neither trains nor starts the microphone. Startup reports missing training, assistant selection, microphone permission or a muted microphone; the live detector status explains permission, active-assistant, playback and call pauses. If the native voice service is unavailable after selecting Omni, re-select it in Android's Digital assistant settings or use the detected-phrase notification fallback.
6. Stop from settings or the notification. **Delete wake profile** stops listening and removes both the saved model and its Keystore key.

For screen-off detection, enable the separate authenticated **Wake screen** permission in Device access. For a locked screen, also enable **Assistant on lock screen** and **Listen on the lock screen**. The existing private lock-screen panel applies: no conversation history or attachments. A separately enabled local voice session can collect an unlock request; private code input needs **Enter a spoken unlock code locally** and **Request Android unlock**. A wake match never arms or consumes a saved PIN permit.

### What is local and what is trained

The wake engine has no network calls, external SpeechRecognizer, model download or binary dependency. It uses 16 kHz mono PCM, 20 ms chunks, a 400 ms ambient-noise calibration, adaptive energy-based speech segmentation, 160 ms pre-roll and a 400 ms silence endpoint. Enrollment shows a speak prompt after calibration. Candidate buffers are capped at three seconds; long speech and short noise bursts are rejected. Raw audio stays in memory and is zeroed after feature extraction or cancellation.

The feature frontend applies pre-emphasis, 25 ms Hamming windows, a 512-point FFT, 26 mel filters and twelve MFCCs with delta features. Phrase templates remove cepstral means; the uncentered mean vector separately captures coarse voice timbre. Five positive examples and two negative examples train a bounded time-warp template classifier and a diagonal acoustic voice profile. Threshold calibration uses leave-one-out positive distances and a negative-example margin. It caps extra tolerance inside the measured separation instead of rejecting a separable dataset because inflated headroom overlaps contrasts; it also checks the same nearest-contrast margin used during inference. Calibrated profiles use a bounded v2 threshold range rather than the old fixed 0.5 acoustic-distance ceiling. Existing v1 profiles retain their saved thresholds and remain readable without retraining. A separate eighth recording checks the model before persistence. Recognition compares the best two templates, the nearest negative and, optionally, the voice profile. It never silently learns from background audio or an unverified match.

This is **experimental few-shot acoustic learning**, not neural-network fine-tuning, pretrained speech transcription, linguistic validation or a secure biometric. Enrollment labels are supplied by the user: any consistently recorded phrase could be learned, regardless of its words. A replay, similar voice, noise or different microphone may match or fail. Synthetic unit tests do not establish real speech accuracy, false-accept rates or battery performance. Validate on the intended devices and accents before a production release. A pretrained neural keyword/speaker model would be a separate integration with its own weights, licensing and device evaluation.

The model and timbre profile are encrypted with AES-GCM using a device-local AndroidKeyStore key, written atomically under credential-encrypted `noBackupFilesDir`, and have a versioned, bounded, finite-value-validated binary format. Wake preferences are excluded from cloud backup and device transfer. There is no agent tool for recording enrollment, reading/exporting profiles, enabling listening, changing permissions or deleting them. Enrollment is an unexported, unlocked, `FLAG_SECURE` Activity; the shared UI action/capture guard treats it as user-operated.

Local command and credential recognition uses Vosk 0.3.75 with direct `AudioRecord` PCM, never the Android/Google recognizer. Installed offline Android TTS voices speak prompts and unlocked replies; network voices and missing voice packs are rejected. Recognition is half-duplex: the recorder is released before speech and a short speaker-tail delay precedes the next recording. The separate, explicitly selected System voice input picker remains available for ordinary unlocked dictation. The chat response provider remains the user's existing local or remote model selection; ordinary requests reach that provider only after unlock. Training the wake model does not fine-tune the chat or Vosk model.

### Android lifecycle and constraints

- Listening starts from an explicit foreground settings action with `RECORD_AUDIO`, the microphone foreground-service type and a persistent notification with Stop. It is `START_NOT_STICKY`; there is no boot, worker or hidden restart path. After Android terminates it or the device restarts, start it again in settings.
- The selected `OmniVoiceInteractionService` invokes `showSession` to open the existing floating native assistant. If the native voice service is unavailable, a tap notification provides the supported fallback; the service does not force a background Activity or full-screen notification.
- Capture stops while the assistant is active, during phone/communication modes, during audio playback, when device permissions are revoked, and during an eight-second wake cooldown. AudioRecord is released before the panel or command recognizer starts. Lock-screen permission changes are checked during capture and immediately before invocation.
- A single coroutine mutex coordinates wake recording, command/code recognition and enrollment. Voice sessions have a 220-second lifetime and at most eight turns; idle command input times out after 20 seconds. Private code and confirmation input are separately bounded.  Backgrounding or locking cancels the current microphone recording; timeout is reported as a missing complete phrase. Completed sample features and setup progress survive Activity recreation in a ViewModel and are wiped when leaving setup. Language downloads continue while the Activity is backgrounded/rotated; closing setup or process death interrupts the job, retaining its partial archive for an explicit resume. Each recording checks the device lock state. Errors stop listening and require the user to restart it.
- A renewable, timeout-bounded partial wake lock is held only during permitted capture and released on pause/stop. Continuous software detection costs battery; this is not a hardware DSP hotword implementation.
- Android microphone privacy controls, permission revocation, OEM battery restrictions, unsupported microphone formats and role changes can prevent listening. Default-assistant shutdown stops the detector. No attempt is made to bypass Android restrictions.

Official platform references: [selected VoiceInteractionService](https://developer.android.com/reference/android/service/voice/VoiceInteractionService), [microphone foreground-service requirements](https://developer.android.com/develop/background-work/services/fgs/service-types#microphone), and [background/while-in-use restrictions](https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start).

### Verification

Regression tests reproduce old false rejection from excessive threshold headroom and the fixed distance ceiling, identify inconsistent wake/overlapping contrast examples, check targeted replacement and legacy profile compatibility. They also cover finite enrollment completion, bounded validation failures, contrast replacement, consistent voice preference, independent language persistence, legacy migration, interrupted-install recovery, resumable downloads, ignored/invalid ranges and cancellation. Unit tests also cover fresh/time-warped examples, different phrases, coarse voice preference, ambiguous enrollment, finite/gain-invariant features, malformed serialization, bounded segmentation, resets and the full lock-screen consent matrix. Android instrumentation tests cover encrypted save/reload/delete and tamper rejection. CI runs these through the existing flavor test jobs.

Device acceptance: enroll using a real voice; test wake at different distances and with TV/noise/another speaker; confirm the panel appears over another app; measure recognition latency and false accepts; check Screen off with each grant independently revoked; check private lock UI, replay behavior, microphone privacy switch, calls/playback, role removal, force-stop/reboot, enrollment cancellation, deletion and long-term battery use. Do not describe the voice profile as authentication or publish accuracy claims without measured results.


### Spoken PIN, passwords and patterns

Enable the authenticated **Enter a spoken unlock code locally** grant in Device access, in addition to wake/lock-overlay/unlock grants and local voice settings. This is a convenience input method, not biometric authentication: anyone nearby may hear a code and recordings can be replayed. An ordinary voice match grants no unlock authority.

After Hi Omni, say **unlock phone**. A task requested while locked stays in the session coroutine until unlock; if a device tool encounters a lock mid-task, its call suspends for the private session. Codes do not appear in assistant input, tool arguments/results, screen snapshots, task learning, audit logs or TTS. Prompt/credential/confirmation recognition is separate from task submission. There is no cloud recognizer fallback.

| Lock type | Spoken form | Native submission and limit |
|---|---|---|
| PIN | Individual digits, e.g. `one two three four` | Standard genuine SystemUI `pinEntry` and digit keys, 4–16 digits |
| Password | Exact spelling, e.g. `capital alpha bravo at five`; an explicit Arabic letter selector chooses an Arabic character | Empty protected editable `passwordEntry`, ACTION_SET_TEXT and advertised IME_ENTER/enter key; 4–64 characters |
| Pattern | Drawing-order points numbered 1–3 top, 4–6 middle, 7–9 bottom | Detected standard 3×3 SystemUI pattern view bounds; one continuous gesture, 4–9 unique points, Android skipped midpoints included |

A fresh high-confidence recording must parse without guessing. The assistant then asks **confirm**, without repeating the code, before one submission. Pattern coordinates are derived only from the recognized native view; an active SystemUI window and absence of intersecting higher windows are required. Unknown OEM widgets, nonempty credential fields, lockouts, missing Accessibility, low confidence, unsupported characters/actions or rejected codes stop the attempt. There is no automatic retry. Android keyguard state is checked before reporting success. User cancellation, grant revocation and service destruction stop capture and discard pending tasks/codes; the normal agent confirmation policy still applies after unlock.

Credential `CharArray` buffers are zeroed after use. Android parcelables, recognizer JSON and JVM/native temporary memory cannot be guaranteed securely erased; they are kept transient, never logged or persisted. Pattern traces already submitted to Android cannot be rolled back by cancelling the coroutine. Strong-auth/reboot/SIM/work-profile/OEM restrictions remain Android-controlled; a post-reboot session cannot start before the user unlocks the device and starts the service again.

### Offline speech models and memory

The settings downloader fetches only official HTTPS model archives on explicit user action, pins SHA-256, bounds archive/extracted size, rejects traversal, and stages model replacement. Each language has its own durable installation under `noBackupFilesDir/offline-voice-models`; switching languages never replaces or redownloads another language. Existing single-model installations migrate locally. Download resumes use HTTP Range when supported, restart safely if the server ignores Range, and verify the SHA-256 of the entire completed archive. Extraction and native-model validation finish before installation is committed; a backup restores the last good model after an interrupted replacement. The selected language persists separately. Removal asks for confirmation and affects only that language. Inference is offline. Models and preferences are backup-excluded.

| Model | Language | Download / installed size | SHA-256 |
|---|---|---|---|
| vosk-model-small-en-us-0.15 | English | About 40 MB / 71 MB | `30f26242c4eb449f948e42cb302dd7a686cb29a3423a8367f99ff41780942498` |
| vosk-model-ar-mgb2-0.4 | Arabic | About 318 MB / 665 MiB | `357469ae1bb4d7a3810c9cd6b86d33bc135898dfc134e6df8bc2ddd28c5fe77a` |

The English model is preferable on limited RAM. The Arabic model is substantially heavier and modern-standard-Arabic trained; Egyptian dialect/spelling and punctuation accuracy need measurement. No neural ASR weights are committed into the repo/APK; installation requires storage for the archive, stage and prior installed model. Passwords need explicit case/symbol spelling; the selected model must recognize those words. A recognizer score is not a calibrated authentication confidence or an anti-replay guarantee.

Vosk API, the selected model releases and JNA retain their upstream licenses; see [attribution](../ATTRIBUTION.md) and the [official model catalog](https://alphacephei.com/vosk/models). The downloaded model's bundled README is retained.

Additional verification covers digit/spelling parsing, secret redaction/zeroing, pattern midpoint/repeat rules, confirmation and permission matrices, and the tool-unlock boundary. On-device acceptance must also verify actual PIN/password/pattern widgets, native IME-enter behavior, silent microphone starts, local TTS packs, cancellation during prompts/gestures, competing windows, ordinary-task resumption, process-death settings and Arabic resource use. No Android keyguard unlock was exercised in the development environment.

## Practical on-device voice research for Omni

Reviewed on 14 October 2026. Main search window: 14 October 2025 to 14 October 2026 (365 days). Four Exa searches returned 32 results (31 unique URLs before entity-level merging) across ASR, keyword spotting and TTS; current author documentation and original papers were fetched to verify the selected claims. Historical baselines are included only for context. This document proposes experiments; it does not claim that these engines were integrated or benchmarked on the Infinix X689.

### Recommendation

Evaluate a compact streaming Arabic ASR engine before adding a large universal speech model. Keep wake detection independent of general transcription, use text plus acoustic enrollment for custom phrases, and measure mixed-language recognition separately from monolingual WER. Keep installed offline Android TTS as the baseline while measuring any replacement. On a roughly 4 GB Android 11 phone, model residency, native allocations, endpointing and audio handoff can matter as much as parameter count.

### Evidence and deployment implications

| Development | Reported result / capability | Reliability and qualification | Value for Omni |
|---|---|---|---|
| [Moonshine v2, February 2026](https://arxiv.org/abs/2602.12241) | Sliding-window encoder attention bounds streaming work; authors report accuracy comparable to much larger models with lower latency. | Primary paper; released implementation. Results do not establish latency on this phone. | Incremental transcripts and cached encoder state rather than repeatedly decoding the whole growing recording. |
| [Current Moonshine Arabic Tiny Streaming](https://moonshine-voice.readthedocs.io/en/stable/models/available-models/) | 34M parameters, MIT, author-reported Arabic WER 15.5%. | [Accuracy documentation](https://moonshine-voice.readthedocs.io/en/stable/models/accuracy/) says non-English checks use seeded 400-clip samples. These are not leaderboard submissions, Egyptian-dialect tests, or Arabic-English mixed-command evaluations. Older Arabic Community models have different licenses and evaluation sets. | Most promising small Arabic candidate to benchmark against Vosk. Pin the exact checkpoint/runtime/license; do not inherit older-model benchmark claims. |
| [Qwen3-ASR, January 2026](https://github.com/QwenLM/Qwen3-ASR) | 0.6B/1.7B families; 30 languages including Arabic plus 22 Chinese dialects; streaming/offline inference and language identification. | Original repository, released weights. “52” combines languages and dialects. Advertised high batch throughput is not old-phone latency; mixed Arabic-English still needs its own test. | Stronger optional reference/teacher or higher-device-tier candidate, not the always-listening default. |
| [Omnilingual ASR, November 2025](https://arxiv.org/abs/2511.09690) | Broad recognition coverage across 1600+ languages and extensibility to additional languages. | Primary research with released ecosystem. Breadth does not establish equal accuracy, arbitrary language-pair mixing, or low-end-phone real-time performance. | A direction for language-pack coverage and optional broader tiers; no “every language perfectly” claim. |
| [DMA-KWS, May 2026](https://arxiv.org/abs/2605.22120) | Streaming phoneme candidate search plus fine verification, text/audio enrollment, and adaptation of 187k parameters. Authors report 97.85% AUC / 6.13% EER on LibriPhrase Hard. | Original paper lists TASLP acceptance; [author repository](https://github.com/aizhiqi-work/DMA-KWS) still has older under-review wording and says pretrained checkpoints are coming. EER is not false activations per listening hour; ready Android weights are not established. | Best architectural inspiration for user-defined phrases and confusable negatives. Treat as a design/training project, not a ready library replacement. |
| [ZP-KWS, revised September 2026](https://arxiv.org/html/2606.20106v2) | Keyword content plus a compact speaker branch; reported 1.55M budget and up to 60% relative reduction in target-only FRR at 1% FAR. | Primary preprint and code link. Absolute target-only FRR remains 29.47% on LibriPhrase Easy and 78.20% on Hard at that strict point. This is not a replay-resistant authentication result or an Arabic deployment test. | Optional speaker preference can reduce other-speaker activation; hard gating needs careful tuning because it can miss the owner's phrase. Never use wake matching to unlock the phone. |
| [MATE, January 2026 / ICASSP 2026](https://arxiv.org/abs/2601.14012) | Nested audio/text embedding prefixes with PCA-guided alignment; improved WSJ/LibriPhrase retrieval without extra inference overhead. | Primary accepted paper. Its reported inference uses the full embedding; smaller prefixes do not by themselves prove a cheaper encoder or Arabic streaming support. | Research option for matching several enrolled phrases efficiently. A coarse/full verification scheme is an Omni experiment, not a reported outcome. |
| [Pocket TTS, January 2026 and later releases](https://kyutai.org/pocket-tts/) / [current repository](https://github.com/kyutai-labs/pocket-tts) | 100M generator, continuous audio latents, streamed audio; current repository lists seven languages and about 200 ms first chunk / 6x real-time on MacBook Air M4. | Open code and weights. Arabic is absent from the current supported-language list. Laptop CPU results and streamed output do not establish token-by-token input streaming or Android latency. | Interesting future English/other-language option and synthesis architecture; not the immediate Arabic replacement. |
| [Supertonic 3, April 2026](https://github.com/supertone-oss-archive/supertonic) | 99M, ONNX, 31 languages including Arabic and a language-agnostic mode. | Official code/weights, but repository is now archived and development/support have ended. Code is MIT; weights use OpenRAIL-M. Author reading-accuracy metrics are not phone latency or a guarantee for Egyptian pronunciation. | An Arabic-capable experimental TTS comparator, with a maintenance burden and pinned assets; keep a supported fallback. Supertonic 2's five-language list did not include Arabic. |

Scores above use different corpora, languages and protocols. Do not rank engines by comparing these numbers directly. Author papers/model cards substantiate what was measured, not independent replication of Omni's deployment.

### What mixed-language recognition requires

Language switching between sentences can sometimes be routed using language identification and natural speech boundaries. Switching inside one sentence, especially app names embedded in Egyptian Arabic, has no dependable pause at the switch. VAD-only routing can discard or misdecode the foreign span.

A [June 2026 study on unseen code-switching pairs](https://arxiv.org/abs/2606.05846) found only modest transfer from bilingual fine-tuning/model merging, testing English, Korean, Japanese and German. It did not demonstrate Egyptian Arabic-English. Multilingual coverage and within-sentence switching must be evaluated independently.

For Omni, test one jointly multilingual decoder or a small bilingual student as the primary mixed-command path. Contextual vocabulary should include authorized app names such as Omni, Settings and Shizuku, with pronunciation variants where supported. Preserve foreign words in transcription; let the intent layer resolve app identities from verified installed-app metadata. Do not silently rewrite an uncertain name into an action. Confidence/uncertainty should cause clarification for consequential actions.

Synthetic mixed-language training audio can expand coverage, but real recordings must remain the held-out test. Training examples cannot be reused as validation clips. Text-to-phoneme conversion must cover Arabic pronunciation variants; English G2P alone is insufficient. A multilingual label on a model is not evidence that every language pair works.

### Proposed audio architecture

1. A single AudioRecord owner feeds bounded 16 kHz mono PCM buffers. Roughly two seconds of 16-bit pre-roll is about 64 KB. Buffers stay in memory and are cleared when capture stops or consent changes.
2. A cheap speech/activity gate and a small streaming keyword detector run before loading general ASR. Cache enrollment text features and streaming acoustic state.
3. A candidate wake span receives a second, finer phrase check. Optional speaker matching uses separately calibrated settings. Thresholds are tuned using real confusable words/noise, not the wake phrase itself as a negative.
4. Open the assistant immediately after a verified wake. Transfer buffered post-wake audio to ASR so a contiguous wake-plus-command is not lost while the UI/model starts. This extends the existing single-recorder ownership policy; it does not mean opening a second microphone concurrently.
5. Streaming ASR emits a rolling hypothesis, then stable text. Adaptive endpointing reacts to conversational pauses and decoder stability. The intent layer resolves the action and checks flavor permissions/consent.
6. TTS speaks stable clauses while later text is prepared, using a short cancellable queue. User interruption stops queued speech and resumes command capture where allowed. Echo handling prevents Omni's own speaker output from repeatedly waking it.
7. A resource manager avoids keeping every language/ASR/TTS model resident alongside a local LLM. Compare one/two CPU threads, quantization, cold/warm starts, temperature and peak native RSS. Hardware DSP wake remains a manufacturer integration, not a capability created by sideloading an OEM APK.

This is a proposed architecture. In the current code, software wake segments audio before matching an enrolled feature template; ordinary dictation uses Vosk, and speech output uses installed offline Android TTS voices. New neural backends and the buffered wake-to-command handoff are not part of the runtime-stability fix.

### Experiment worth implementing: Omni Voice Lab

Build an opt-in, development-only native benchmark harness with WAV replay plus actual microphone/locked-screen soak tests. Record exact model hash, quantization, engine version, ABI, thread count and device. Preserve the existing voice backend while experiments run behind explicit model selection.

#### Phase A: ASR first, using available weights

Compare the current Vosk Arabic baseline, current MIT Arabic Moonshine Tiny Streaming, and a [quantized multilingual Whisper Tiny](https://github.com/ggml-org/whisper.cpp) baseline. Use the same clips and final-text normalization. Add Qwen3-ASR only as an optional stronger reference; measure it rather than assuming it fits the low-end budget. This phase is immediately actionable because released ASR weights exist, unlike DMA-KWS's pending pretrained checkpoints.

Use about 200 held-out commands covering Arabic-only, English-only, and Egyptian Arabic with embedded English app names. Include continuous wake-plus-command recordings, distances, fan/TV noise and ordinary disfluencies. Separate enrollment clips, speakers and calibration data from evaluation. Report per-subset WER/CER, exact app-name recall and semantic command success. Keep intended meaning separate from transcript spelling conventions.

#### Phase B: wake verification

Compare the existing enrolled-template detector against a lightweight two-stage prototype. Evaluate Hi Omni and two genuinely different custom phrases, using text plus acoustic enrollment. Include closely sounding negatives, other speakers, replayed audio and changing noise. Use explicit user-confirmed corrections for adaptation; never self-label every detected wake as true.

Measure false accepts per hour and false rejects per positive utterance separately. Paper AUC/EER/FAR percentages cannot be converted directly into listening-hour claims. Calibrate before the held-out test; do not tune thresholds on the test negatives.

#### Phase C: spoken response

Keep offline Android TTS as the fixed baseline. Compare an Arabic-capable experimental neural backend only after measuring its RAM and latency. Evaluate Arabic numbers, abbreviations, Latin app names inside Arabic, repeated/skipped words, and stopping speech. Pocket TTS's current language set does not qualify as an Arabic comparator. Supertonic 3 qualifies for experimentation but requires owning maintenance of its archived runtime/assets.

#### Proposed acceptance targets, not measured results

| Metric | Initial target |
|---|---|
| Wake recognition | At least 95% quiet / 90% noisy held-out owner utterances |
| Wake UI latency | P95 under 300 ms after the phrase ends; report cold/warm separately |
| ASR speed | Real-time factor below 1 on the actual phone, without rising latency during a long session |
| Mixed-command quality | At least 20% relative improvement in mixed-command error versus the existing baseline, with no meaningful monolingual regression |
| First audible response | P95 under 700 ms after a stable clause is available; exclude model download time, report loading separately |
| Voice memory | An initial budget around 250 MB incremental peak RSS, adjusted to measured available memory and local-LLM coexistence |
| Reliability | No app ANR/native crash during an overnight listening/interaction soak; measured battery and temperature, with full stop/revocation tests |

For a false-wake target around 0.1/hour, zero false accepts in 30 hours gives an approximate 95% Poisson upper bound of 3/30 = 0.1/hour. This assumes comparable independent conditions; it does not prove behavior in every room or background distribution. A short quiet demonstration is insufficient evidence of reliable always-on wake detection.

Select the smallest candidate that passes the measured task-quality and latency gates. The first production improvement should be streaming transcription and preserving the command during wake handoff; adoption of larger neural TTS or speaker gating follows evidence from the phone. No benchmark result for this experiment is claimed yet.

## Omni Launcher integration

Workspace now receives the OmniLink v3.0.0 public ASK_OMNI/OPEN_OMNI action through AssistantActivity.
The launcher sends an explicit, user-visible intent to an installed Workspace variant. No new
SDK release or AIDL ABI is required. Existing same-signer extension discovery/control stays separate
from unprivileged search ingress.

### Search handoff

Choose Omni in Launcher → Search bar → Search provider, or tap Ask Omni in app-only/on-device local
search. The launcher offers the row on a nonblank local miss, with optional always-show and disable
settings. ASI search, Smartspace, and Google feed are separate surfaces.

AssistantActivity accepts the SDK public action, consumes the JSON extra once, and handles both
cold launch and singleTop onNewIntent. OmniSearchIngress checks the 32 KiB SDK byte budget,
parses the typed request, and limits ASK_OMNI to 8,192 nonblank characters. OPEN_OMNI opens the floating assistant
without importing a prompt. Malformed or unsupported SHARE_TO_OMNI requests are ignored.
Public extras are never used as identity, tier, approval, auto-run, tool, session, URL or grant
instructions. The received text is a draft and nothing executes before the user presses Send.
A pre-existing composer draft is preserved and appended to; an active agent run is not cancelled.

### Launcher control via omni_link

Discover launcher.* capabilities with query=launcher and refresh=true; pass extension_id to scope
one provider and follow next_offset until null. Check launcher.health for app/catalog versions,
then read settings or list_apps as needed. Discovery reports advertised_count and allowed_count
separately; the six filtered commands alone cannot identify the installed Launcher version.
Use exact components from list_apps. Mutations use the existing capability approval gate. The
launcher independently enforces local opt-in, exact Workspace package, and same certificate.
Enable the toggle locally in Launcher; the agent may never enable it remotely or bypass a refusal.

| Capability | ADMIN / PRO / OEM | NORM | LITE |
| --- | --- | --- | --- |
| launcher.health | Yes | Yes | Yes |
| launcher.get_settings | Yes | Yes | No |
| launcher.list_apps | Yes | Yes | No |
| launcher.set_preference | With approval | No | No |
| launcher.open_app / launcher.open_drawer | With approval | With approval | No |
| launcher.list_actions / launcher.list_scenes / launcher.list_folders | Yes | Yes | No |
| launcher.shelf.list / launcher.widget_stacks.list / launcher.oem.status | Yes | Yes | No |
| launcher.get_layout | Yes | Yes | No |
| launcher.open_action | With approval | With approval | No |
| launcher.save_scene / launcher.apply_scene / launcher.set_folder_rule / launcher.set_alias | With approval | No | No |
| launcher.shelf.publish / launcher.widget_stacks.select | With approval | No | No |
| launcher.move_items / launcher.set_grid / launcher.create_folder / launcher.create_home_folder | With approval | No | No |
| launcher.oem.suspend_app | OEM/ADMIN only, with approval and provisioned owner role | No | No |

Only known Launcher package IDs (including supported debug/nightly/play variants) and known
capabilities are accepted by OmniLinkTierCapabilityPolicy. The receiving launcher repeats these flavor ceilings. SDK verified identity is still mandatory;
package name does not authorize anything. Public search needs no signature match; control does.

set_preference accepts exactly key/value: search_provider (provider ID), omni_suggestions (boolean),
or omni_always_suggest (boolean). It cannot clear Home, alter hidden apps, enable root or consent,
or modify arbitrary settings. Use omni_link dry_run=true for a supported capability; Workspace
forwards ActionRequest.dryRun without inserting it into the business payload. App opening/drawer
actions need resumed Home and return foreground_required otherwise. Missing capability schemas
fail before execution, including explicit-extension requests; they cannot bypass approval.

The current launcher.list_apps inventory includes visible launchable apps in accessible Android
profiles, excludes hidden apps, and is paged at 1–40 entries (default 20). Each entry includes
component, componentKey and profileSerial. Pass the returned profileSerial with component to
launcher.open_app for a specific profile; omission retains current-profile behavior. Do not
collapse same-package apps from different profiles. Never claim success after a refusal.

The matching Launcher catalog v3 advertises 25 commands. Home moves use get_layout revisions and
exact item/screen IDs; conflicts/stale state are rejected atomically. set_grid uses the normal
launcher migration and may reflow content. create_folder creates a drawer rule folder, not a
Home icon folder; create_home_folder atomically groups existing visible Home icons. After reloadScheduled, verify with get_layout. See
[Home schemas, examples and limits](ASSISTANT_AND_VOICE.md) for details. Both matching signed
Launcher and Workspace builds must be installed; refresh cannot add code to an older APK.

### Validation

OmniSearchIngressTest covers Arabic, empty/malformed/oversized requests, OPEN_OMNI, rejected kinds,
ignored authority extras and preservation of an existing draft. OmniLinkTierCapabilityPolicyTest
covers flavor ceilings, spoofed package IDs, unknown tiers and unknown launcher capabilities.
The focused discovery/host-policy/evidence suite executes 23 tests through
scripts/test_launcher_link.py, locally and on CI. Launcher executes 46 direct JVM regressions;
all three APK variants, style/source isolation and final-status passed
[Launcher CI #67](https://github.com/obieda-hussien/Omni-launcher/actions/runs/38943291188).
Workspace quality compilation and all-flavor unit tests passed
[Workspace CI #1057](https://github.com/obieda-hussien/OmniDev-Workspace/actions/runs/38943624957).
JUnit XML confirms all three Launcher AgentPipeline regressions executed successfully in
NORM/PRO/OEM/ADMIN, with ingress/evidence tests also running in Lite. The Android entry regression
checks public manifest routing, unsent draft delivery and recreation; its API-30 instrumentation
result has zero failures, errors or skips. The full API-30 UI suite, all-flavor lint, distributable
release APKs and final pipeline summary also passed in that run. The validated code commit is
58a14f91a9ab142fd8bd51a7a1f5d7eaeaf87c3a; subsequent changes only update this documentation.
Device interoperability is separately required. Test cold/warm handoff, rotation, rapid search,
existing draft/active run, signer mismatch, revoked consent, accessible/hidden profiles,
foreground gating, paged discovery, Home collision checks and stale-revision replanning.

### Maintainer and original authors

Workspace integration development, updates and maintenance are attributed to
**Abdelrahman Hussein (Obieda)**. Omni Launcher remains a Lawnchair/AOSP-derived
fork whose original authors retain their credits and licenses. The SDK also retains its separate
owner notices and license. See [ATTRIBUTION.md](../ATTRIBUTION.md). Existing rights notices and
historical documents are preserved; this guide describes only the new application contract.

#### Floating search handoff update

The public SDK intent filter now resolves to AssistantActivity. ASK_OMNI imports validated text into an unsent assistant draft; OPEN_OMNI opens that assistant. No request executes automatically or enables control. Existing draft text and in-flight work are preserved, and a recreated host does not import the same draft twice. Explicit legacy MainActivity callers still use its existing ingress handling. The matching Launcher fixes its multi-install chooser and bounds optional preferred-target persistence.

Catalog version 3 adds launcher.create_home_folder for actual Home icons; see the launcher experiences section below for the atomic grouping and execution-evidence contract. Update both installed APKs with the existing signing key; discovery cannot add implementation to an old build.

## Launcher Home experiences

Companion host policy for Omni Launcher PR #16. Existing launcher and IDE capability behavior is retained. New launcher capabilities require an allowlisted Launcher package, the SDK signer checks, the receiver local control opt-in and receiving-side flavor ceiling. Mutations advertise confirmation and dry-run metadata; the existing approval gate must still run.

- NORM: list actions/scenes/folders/Shelf previews/widget stacks/OEM status, plus open a known action while Home is resumed.
- PRO: those actions plus capture/apply scenes, edit folder rules/aliases, publish text Shelf cards and select a previously bound widget.
- OEM/ADMIN: also request app suspension through an actually provisioned Android device/profile owner. A flavor name or same signer does not confer that role.
- New experience capabilities are not granted to LITE by this change. Its previous allowlist remains intact; Launcher independently retains its health-only Lite ceiling.

The Launcher service catalog supplies input schemas. `launcher.shelf.publish` accepts `{ "id": "stable-source-id", "title": "Note", "text": "Preview" }`, records the authenticated Workspace caller and accepts no URI grants. Card text is capped at 4,000 characters and all requests remain bounded to 16 KiB. `launcher.shelf.list` returns at most ten titles and short text previews; document contents are not shared.

`launcher.list_apps` now includes `componentKey` and `profileSerial` for accessible profiles. Pass the returned optional `profileSerial` to `launcher.open_app`; omission retains current-profile behavior.

The new Launcher build and this Workspace build are both needed for the full control catalog. Public text search handoff remains independent of this host-policy change. There is no Root/Shizuku implementation and no always-running launcher agent.


### Discovery and Home organization repair

A discovery call scoped by extension_id now filters before manifest fetch and before pagination.
It cannot return Workspace memory capabilities while claiming to inspect only Launcher. Responses
include advertised_count and allowed_count per extension and an actionable diagnostic for a legacy
Launcher APK. All result pages remain bounded; next_offset must be followed before claiming absence.
The one-entry, 20-second metadata cache is keyed by selected extension IDs and connection/catalog
revision. Package replacement drops the old Binder; reconnect/unbind invalidates cached metadata.
Package receiver queries/binds run on the existing bounded IO scope. Explicit refresh discards the
snapshot; execution always re-resolves a fresh schema and fails if the action is not advertised.

The companion Launcher now advertises 25 commands. Read `launcher.health` for app version and catalog
version 3. A protocol version is not a catalog version; install both matching signed APKs. Refreshing
an old installed six-command Launcher does not add commands. PRO/OEM/ADMIN can use the following after
confirmation and local receiver consent; NORM may read the layout only:

| Action | Contract |
| --- | --- |
| launcher.get_layout | Paginated Home layout; follow `nextOffset` with the capability's exact `offset` parameter until `nextOffset: -1`, keep all pages on one revision, and only then use the revision for a mutation |
| launcher.move_items | expectedRevision + 1–40 {id, screenId, cellX, cellY}; only existing visible Home application icons; atomic swaps and collision checks |
| launcher.set_grid | expectedRevision, rows, columns; standard grid migration, 3–10 (up to 20 only if locally enabled); can reflow content |
| launcher.create_home_folder | expectedRevision, title, itemIds; atomic grouping of 2–40 existing visible Home application icons at the first member cell |
| launcher.create_folder | title + nameContains/packagePrefix/category condition; creates a drawer rule folder, not a Home icon folder |

After a Home mutation, discard the prior layout snapshot. Read every page again; if a page reports a different revision from the first page, restart pagination at offset 0. Never combine mixed-revision pages or issue a new mutation until the final page reports `nextOffset: -1`.\n\nCall find_capability for the full schema, use `dry_run=true` to validate supported actions, then request
normal approval for the actual mutation. `dry_run` is forwarded as ActionRequest.dryRun rather than
inserted into a business payload. Unsupported dry runs fail explicitly. Approving a dry run approves that validation only: it does not grant the capability for the session, and the mutation that follows asks for itself. After a layout change, refetch
get_layout once reload completes; stale_layout means replan using the new revision. Schema absence never
bypasses approval by guessing an explicit extension/action pair. Complete nested rule/move schemas
come from the Launcher service; do not invent ids or mirror model cell coordinates in RTL.

Focused direct-JVM regressions execute with `python3 scripts/test_launcher_link.py` and are also run
by Android CI. They complement actual flavor compilation, receiver tests and device interoperability.

### Verified execution and floating search entry

The matching Launcher catalog version 3 advertises 25 capabilities. launcher.create_home_folder groups 2–40 existing visible Home icons using expectedRevision, title and itemIds. The first ID anchors the folder. launcher.create_folder remains a drawer rule-folder operation. Existing Home folder contents, widgets, dock and hidden icons cannot be rearranged with this new grouping command.

Launcher execution requests now carry a local evidence ledger: health/discovery/app/layout reads cannot complete an organization task, dry runs do not count as mutations, and reloadScheduled responses require a fresh layout revision before completion. Runtime recovery is bounded; an unresolved task ends with an explicit unverified error and cannot be captured as a successful routine draft. This is a minimum evidence check, not proof that every semantic part of a complex arrangement was satisfied. The model must still inspect the resulting arrangement. Launcher change requests bypass automatic local-routine replay so an old read-only recipe cannot skip the execution ledger. Other enabled routines retain their existing contract.

Wrong explicit provider IDs return extension_not_found and verified available IDs before tier checks; the runtime never guesses a replacement or grants access. Launcher discovery fetches only verified Launcher manifests for an exact launcher query and includes a compact capability-name index plus normal paged descriptors. Signing, tier, local control consent, approval and dry-run gates remain intact.

PUBLIC_OMNI_REQUEST resolves directly to the existing translucent AssistantActivity. Validated text is an unsent draft; repeated single-top intents and recreation are handled without replacing an existing draft or starting a run. The main Activity retains backward compatibility for explicit callers. No overlay permission is needed to open this Activity; its existing minimize/bubble permission rules remain unchanged.

Validation: 23 focused discovery/policy/evidence JVM tests pass locally. Agent pipeline regressions exercise read-only false completion and mutation→fresh-layout completion and steering without repeated mutation; an Android entry test checks manifest routing, draft delivery and recreation. These broader tests require Android CI/device execution. No physical Infinix ANR, frame-time or end-to-end assistant approval result is claimed.

## Secure sign-in in Browser Viewer

For third-party sign-in, use **Secure sign-in · Passkey / 2FA** in Browser Viewer. This opens a user-operated Custom Tab, backed by a browser. A passkey provider or Android controls the biometric/PIN prompt; Omni never receives the prompt result or the PIN, password or verification code. Sites may offer a passkey, authenticator code, security key or another enrolled method independently. Omni does not report sign-in success based on opening the tab.

Only a validated HTTPS origin reaches the browser. Login paths, query strings, fragments, cookies and WebView state are not copied. Restart the website sign-in at that address. The external browser session does not sign Omni's WebView in.

Private tabs require a Custom Tabs provider that advertises ephemeral browsing. If none is available, no ordinary browser tab is opened; you can open a private browser window yourself. No feature bypasses a website challenge or MFA. First-party WebView WebAuthn is separate and requires the relying party to associate its domain with the app.

References: [Android passkey integration choices](https://developer.android.com/identity/passkeys/architecture) and [AndroidX Custom Tabs provider capabilities](https://developer.android.com/reference/androidx/browser/customtabs/CustomTabsClient).

### Device acceptance checklist

- On Android 11 and a recent Android build, open a benign HTTPS page and verify both regular and private sign-in menu entries, confirm the destination remains correct, and ensure no private browsing fallback.
- In the selected browser, manually test a supported passkey and a manually entered TOTP for a test account. Verify website success in the browser and separately confirm that no session is copied to the embedded tab.
- Test an unavailable browser/provider and a navigation change while the confirmation dialog is open. Neither case should launch the wrong destination.
- No live account or handset should be marked verified from the host/JVM tests.
