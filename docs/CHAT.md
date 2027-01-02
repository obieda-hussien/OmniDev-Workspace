# Chat

How the chat surface works: the conversation layout and composer, the keyboard and model selection, the boundary between Chat and Agent, source-backed history recall, local history metadata, media and unlock recovery, and the long local FAQ reader. These seven documents were written at different times; together they cover the path from the composer to the stored conversation.

## Chat experience

The conversation has one compact header and a composer that starts as a single toolbar row. The header title opens the Chat / Agent / Multi-agent picker. The composer `+` opens file attachments, project scope and capability settings. A selected workspace remains visible for execution modes when the editor is unfocused; scope is also reachable from the header menu.

Assistant replies use a reading surface with the same typography and width during streaming and after completion. Short user messages wrap their text. Copy and reply actions remain separate from text selection, and copying an abbreviated long message copies its complete content.

Live execution activity sits in the scrollable transcript. It no longer takes fixed space away from the message list or composer. Replying focuses the editor. Sending dismisses the keyboard. The editor remains usable during an active run so the user can prepare the next draft; Stop acts only on the current run and does not submit that draft. Sending attachments without a caption uses the explicit default prompt `Please review the attached files.` Existing scope checks and mode approvals still apply.

### Motion and rendering

- Small mode and Send / Stop changes crossfade using the shared motion policy, rather than animating transcript size or restarting a scroll for every token.
- Reply previews expand and collapse with the shared disclosure motion. The focus border transitions without moving the text editing node.
- History reorder motion is disabled for compact and reduced-motion policies. Closed history is removed from composition while retaining its saved search and sort state.
- Streaming Markdown refreshes are coalesced to a maximum cadence of one update every 32 ms, or 64 ms with the compact policy. This changes presentation cadence only; the latest chunk and final response keep their full content and rich formatting.
- The existing tail-follow state preserves the reading position when the user scrolls into history. Jump to latest remains available. Text continues to use content-based direction, and controls follow the app's layout direction.

No device frame-rate or battery improvement is asserted without a device trace. The implementation avoids bitmap effects, background blur and per-token layout transitions.

### Adaptive composer

After system and IME insets, a conversation area shorter than 280 dp uses a compact composer: reply and attachment previews share one horizontal row, the editing area has up to three visible lines, and the workspace badge gives its space to the editor. Larger areas allow five visible lines and a full reply excerpt. Errors live in the transcript, with dismissal and a selectable details dialog, so diagnostics cannot push Stop off screen.

### Verification

Compose regressions cover mode selection, full-content copy and reply identity, drafts while processing, Send / Stop, confirmed history deletion, source search, the one-row empty composer, attachment-only submission, tool routing, latest-chunk Markdown rendering, reduced motion, and starter prompts that prepare a draft without sending it.

Two native captures are exported with GitHub UI test reports: `chat-previews/welcome-light.png` and `chat-previews/compact-dark-rtl.png`. The compact case uses a 320 × 340 dp viewport, 1.5× text scaling, a reply, attachment, active console and a long error. Capture production and execution are CI tasks; adding a case alone is not a passing test result.

On a physical Infinix X689, check portrait and landscape with the Arabic and English keyboards, a long streamed code reply, scroll-back while streaming, an expanded console, text selection, and Stop with a pending draft. Compare frame-time traces in a release build before reporting performance numbers.

## Chat, keyboard and model selection

The main activity explicitly uses `adjustResize`, matching edge-to-edge Compose IME handling. Chat's Scaffold owns `safeDrawing` insets (including the keyboard); its body applies and consumes that padding exactly once. There is no additional `imePadding` on the transcript/composer container. The composer remains anchored above the keyboard and keeps its existing compact layout in short viewports. A device test opens the real IME twice with an Arabic/English draft, checks the composer-to-keyboard distance, exercises Stop, and verifies that the main activity's merged manifest declares the resize mode.

The conversation header contains history, the conversation/mode title, and New conversation. Settings and Browser are available once, in the history drawer. The composer offers project scope only in execution modes with limited file access. Extended access has no shortcut that unexpectedly opens settings. Browser handoff and links in execution output still work.

The drawer uses the Omni mark, a simple new-conversation action, a filled search field, filters, dated history, and one footer for app navigation. Pin, rename, confirmed bulk deletion, stable message/session identity and saved search/sort behavior remain available. The assistant and welcome state use the cropped launcher artwork rather than a sparkle symbol.

Tools & skills has separate tabs and scroll positions. Each tab offers a compact instruction-loading policy, followed by the relevant controls. Tool-off and search/deep-research dependencies remain enforced. Individual skill selection uses normalized names, supports search, and retains the eligible-skill policy. The sheet explicitly states that changes apply across conversations, matching the existing persistence scope.

Model selection uses one lazy overview and a searchable bottom sheet. Chat, Agent, Coordinator and Worker assignments are distinct. Only connected providers and a configured local model are offered; empty, loading and failed catalogs remain visible with recovery actions. A successful empty catalog does not resurrect stale models. Failed refreshes retain the prior catalog. Copilot refresh uses the authenticated Copilot catalog; catalog IDs are canonicalized once and shared by the registry, picker and persisted assignment. Model details and pricing are optional, and saving/failure state stays inside the picker.

Validation includes catalog identity/availability unit tests and native Compose regressions for real IME positioning, duplicate navigation, history actions, capability dependencies, skill selection, long model catalogs, role identity, saving/failure and setup states. CI exports native captures for the keyboard, drawer, tools/skills and model picker alongside the existing chat previews. A native capture or a new test case is not by itself a measured physical-device performance result; confirm keyboard behavior on the Infinix X689 with its installed keyboard as well.

## Chat talks and reads; Agent acts on the device

Product decision, confirmed by the owner on 2026-12-12. This is the intended shape of the product,
not a temporary limit or a missing feature.

### The boundary

Chat is for talking and for simple, fast, read-only tools: search, the web, the browser, files and
memory. Device control stays out of it. A request that needs the phone itself - open an app, play a
video, tap a screen, read the notification shade - is handed to Agent mode, which owns the device
tools.

The hand-off is a normal next step, not an error. The answer says what is about to happen and offers
the switch. On a build without Agent mode the answer states plainly that this build cannot do it from
chat, rather than promising an action it cannot perform.

### Why

A chat surface that can drive the phone is a different product: every conversation would carry
device-control authority, and a misread sentence would become a tap. Keeping Chat read-only means a
wrong answer in chat costs an answer, not a phone state. The capability still exists; it lives in
Agent mode, where the run has an explicit objective, its own tools and its own record.

### How it is implemented

- `ChatDeviceIntent` recognises a request that needs the device and answers it before any model call.
  Nothing is executed on the device from Chat.
- The hand-off returns an `ExecutionModeRequest` with trigger `CHAT_CAPABILITY_GAP`, so the UI offers
  the switch.
- `ChatActionClaimGuard` refuses to publish an action promise or a success claim from a run that made
  no successful tool call. A run that did nothing says it did nothing.
- `ChatToolLoop.CHAT_TOOLS` gains no device tool. Adding one would cross this boundary and needs the
  owner's decision, not a code change.

### Related

- `docs/AGENT_EXECUTION_RECOVERY.md` - what happens when an execution run fails.
- `docs/NEURAL_EXPERIMENTS.md` - the capability-gap note, and how a missing capability is detected and routed.

## Source-backed chat history recall

OmniDev stores original conversations in its Room database. The Agent runtime can recall
excerpts when the user refers to older work, and the history tools can search or page through
the local archive. This feature runs on the phone; it does not need a desktop companion.

### Agent tools

- `list_chat_sessions(query?, offset?, limit?)`: find a conversation by title/date.
- `search_messages(query, sessionId?, limit?)`: ranked original USER/ASSISTANT messages,
  across saved sessions by default.
- `read_chat_session(sessionId, beforeId?, limit?)`: newest-first pages of source messages.
- `read_chat_message(sessionId, messageId, offset?)`: retrieve a long message in chunks.

Results use `[session:ID message:ID]` references. A request in a USER message establishes
what was requested, not what was completed. An ASSISTANT message is a historical claim; verify
current repository or tool state before reporting completion. When sources conflict, check
their timestamps and the original messages. When the archive has no evidence, say so.

Only bounded original excerpts are injected automatically for explicit old-work cues. Generated
summaries are not silently promoted to facts. Deleted sessions are excluded by the existing
foreign-key cascade. Connected-app and messaging sessions may search only their own conversation.

### Limits

The search uses bounded lexical candidates with Arabic spelling normalization and title matching;
it is not a complete semantic index of every message. Very broad queries may miss old matches:
try a distinctive term or list sessions and read one directly. No history can be recovered if
the local database was deleted or never contained it. Source grounding reduces unsupported
answers but cannot guarantee that a language model never makes an error.

## Local chat history metadata

### Scope and current implementation

The history drawer now combines persisted topics, short title suggestions and multiple service tags with its existing search, pins, date grouping and actual-source filters. This is a deterministic extractive local baseline, **not a newly trained neural title model**. It adds no model download, cloud call, permanent service or permission. It does not depend on neural-core or enable experimental weights in the application.

New in-app sessions use automatic titles. Existing/imported names and externally supplied contact/conversation names stay authoritative; they can show a separate suggested title. A row's Rename action sets manual title ownership, and Category sets a manual topic or restores Automatic. Use local suggested title is an explicit rename. Automatic classification cannot change an entry's actual source, enable an integration, authorize a tool or manufacture completion evidence.

Topic IDs are uncategorized, development, device, research, omni_help, messaging, connected_apps, writing, personal and general. Service tags include WhatsApp, Telegram, Discord, connected apps, GitHub, MCP, OmniLink, Slack, Notion, Gmail and AndroidIDE. Arabic aliases and normalization help search and matching; the existing application UI remains English.

### Data flow and bounds

1. ChatRepository creates the session and initial metadata atomically through ChatSessionDao.
2. Saving a USER row triggers local metadata refresh. Assistant, tool and system rows do not classify a chat.
3. Refresh reads the first three and latest three USER rows, deduplicated and ordered by durable row ID. Each projection limits content to 1,500 SQLite characters. Original-input extraction reads metadata in pages of 2,048 SQLite characters, decodes only a bounded root userInput prefix and stops after 262,144 scanned UTF-16 units; the complete JSON envelope and long input value are never materialized. If that scan limit is exceeded, extraction abstains instead of deriving a title from quoted fallback context. HistoryMetadataText prefers the original composer userInput over expanded context when available and limits input to 1,500 UTF-16 units without splitting a surrogate pair.
4. ChatMetadataModel examines at most six inputs, selects the first substantive cleaned request, caps a title at 64 Unicode code points and assigns deterministic keyword/topic scores and stable service tags. It removes code fences, URLs and common secret/contact patterns from automatic titles. These patterns are not a universal privacy detector. This produces presentation metadata, not an operational checkpoint.
5. The DAO transaction rereads current ownership, preserves manual topics/names and provided titles, and retains the runtime-owned status suffix when updating an automatic title. Deletion cannot resurrect a session; the foreign key cascades its metadata.
6. Editing the latest user turn invalidates metadata in the same transaction as the edit. A crash after a USER insert is detected by the stored lastUserRowId. Opening history backfills pending sessions in cancellable batches of 20, with one invalidation boundary per batch. There is no transcript replay or background polling service.

The current small rules run inside bounded local transactions so concurrent refresh, rename, deletion and status updates serialize consistently. No network/tool operation runs inside a Room transaction. A future learned replacement with appreciable inference cost must compute outside the transaction and commit only against matching input/ownership revisions. A neural score must never override permission or evidence policies.

The drawer observes existing sessions plus their compact metadata map. Search matches stored and suggested titles, source labels, topic labels and service aliases. Source, topic, mentioned-app and query filters intersect. For example, an App conversation about WhatsApp matches Apps mentioned → WhatsApp while still failing Sources → WhatsApp bridge. A Telegram-originated development discussion can match both Sources → Telegram and Topics → Development.

### Persistence and migrations

Room version **20 → 21** adds only chat_history_metadata:

| Field | Purpose |
|---|---|
| sessionId | Primary key and cascading foreign key to chat_sessions |
| topic / topicOrigin | Stable topic ID and automatic/manual ownership |
| serviceTags | Bounded stable pipe-delimited service IDs |
| generatedTitle / titleOrigin | Suggested title and automatic/manual/provided ownership |
| modelVersion | Local derivation version; zero invalidates a row |
| lastUserRowId | Latest observed USER row for interrupted-update discovery |

MIGRATION_20_21 is registered in ALL_MIGRATIONS. Existing session/message tables, source identities, pins, chat payloads, task/team records and evidence are retained. Missing legacy metadata is created lazily with provided title ownership, preventing automatic replacement of previously chosen names. Source-provided name updates preserve both automatic and manual ownership, so background recovery cannot replace a redacted automatic title with a raw prefix. Imported records require no separate metadata import because derived metadata is rebuildable.

### Product knowledge and future training

README links to the reviewed bilingual product FAQ and its documentation-only JSONL export. The export is a preparation step for future retrieval/training, not a runtime support model, executed training job or claim of accuracy. It never reads application sources or private chats. Translations share a group ID, document hash and explicit feature/edition status. Future evaluation must split by group and test troubleshooting, stale versions, ambiguous permissions, unsupported features and abstention independently before enabling learned answers.

### Validation

Added real application tests:

- ChatMetadataModelTest: 13 JVM tests for titles, multilingual matching, source/tag separation, multiple services, common secret redaction, status spoofing, bounded inputs and Unicode truncation.
- HistoryMetadataTextTest: original composer preference, malformed legacy metadata and surrogate-safe limits. HistoryUserInputReaderTest exercises long/late fields, nested field rejection, escapes and scan limits.
- ChatHistoryMetadataRoomTest: repository save/edit flow, manual override persistence across database reopen, concurrent refresh/rename, deletion cascade, connected-source title ownership, assistant exclusion and preserved status suffixes. The migration test constructs each supported version 1–20 through actual migrations and opens version 21 with Room schema validation.
- ChatHistoryMetadataUiTest: topic and mentioned-app filters intersect with actual-source filters. This package is part of the existing API 30 regression selector.
- Product knowledge guard tests: deterministic bilingual export, grouped translations, rejected code/private/unlisted paths, invalid fields and rejected code fences. CI verifies the checked-in export before Android compilation.

Local JVM tests and Python guards can run without an Android SDK. The local Gradle attempt was blocked during wrapper download by network access; Kotlin, generated Room code and Compose instrumentation require CI validation. This document does not assert those pending checks passed. There has been no physical Infinix, peak-heap, latency or battery benchmark for this feature.

Reproduce:

```sh
python3 scripts/build_product_knowledge.py --verify
python3 scripts/test_product_knowledge.py
python3 scripts/check_project_language.py
python3 scripts/check_docs.py
bash gradlew :app:testLiteDebugUnitTest --tests '*ChatMetadataModelTest' --tests '*HistoryMetadataTextTest'
bash .github/scripts/run-ui-regressions.sh
```

The default labels are a baseline, with predictable keyword limitations. Manual correction is available. No neural training, universal secret detection, automatic support-answer generation or on-device speed claim is implied.

## Private unlock recovery and chat media

`device_admin(action=request_unlock)` selects one authentication route: an authorized saved local PIN, a configured private offline voice session, private local code entry when voice is unavailable, or Android's own authentication prompt. A failed saved PIN input never falls through to another credential attempt. Android keyguard state, rather than a successful click or dismissal callback, proves that the device unlocked.

### Fixes for the reported stopped voice session

The old voice session initialized TTS before opening the keypad and replaced most preparation/capture exceptions with “Voice session stopped. Check the local model, offline voice and device permissions.” The tool could therefore stop before entering a digit even with microphone/accessibility permissions granted. The reported log alone cannot identify which preparation stage failed on the actual phone.

- A resumed private Activity now starts the microphone foreground service before handing focus to Android. Starting a microphone service is distinct from merely possessing RECORD_AUDIO permission.
- Missing offline speech output before credential capture can open the private local code dialog. No captured credential is retried. Codes are never put into chat, provider requests, intents, saved view state, logs, or clipboard.
- Preparation and capture failures have separate redacted model, TTS, microphone and native-prompt diagnostics. Exception messages are not interpolated into voice diagnostics.
- Saved and spoken/local entry share genuine SystemUI credential-window discovery. A notification or another SystemUI window cannot hide a supported keypad from discovery. Recognized OEM resource-ID aliases are supported; ambiguous controls remain unavailable.
- Empty PIN inputs include the AOSP PasswordTextView representation. Ten visible, enabled, clickable digit controls are required. Input is paced so SystemUI can consume each digit; keypads that auto-submit need no enter button. Success always requires Android to report unlocked.

Automatic PIN entry still requires the Admin edition, a saved local PIN and explicit authorization from Device access. Choose **Remember PIN authorization** to retain it until revoked, deleted, app data is cleared or the app is uninstalled. Failed/interrupted remembered input pauses further attempts until the user resumes it. Device Admin, root and Shizuku permissions do not provide or authenticate a missing device credential. After reboot, first unlock is still controlled by Android; credential-encrypted app data is unavailable before it.

The private dialog requires the private credential, unlock and lock-screen overlay grants. The user enters PIN, password, or 4–9 numbered pattern points and confirms one attempt. Unsupported keypads remain a manual handoff. Infinix/XOS keyguard behavior requires phone validation; no physical phone was controlled during development.

### Chat media

Both user and assistant messages use the same renderer, including the floating assistant's conversation. Uploaded files are imported into app storage so their URI grants do not expire when the original picker closes. Image payloads sent to models remain separately bounded; storing/previewing a video does not claim the text model can interpret it.

- Images: sampled inline previews, full-screen viewer, pinch zoom/pan, double-tap zoom/reset, close, gallery save and sharing.
- Video: explicit playback in a full-screen viewer with platform playback controls. Unsupported codecs have a visible error.
- Audio: play/pause, seek, duration, stop/close. A shared playback owner prevents overlapping chat audio. Playback pauses when the host stops and releases when the card/viewer leaves composition.
- Documents/other files: filename/type/size, open with another app, save, share.
- Phone paths: existing readable files under shared/external storage and app media/assistant attachment directories. Quoted or Markdown paths support spaces and Arabic names. Other private app data, including the credential vault, is not automatically rendered/exported; the file picker grants explicit access.
- Direct public HTTPS media links can be previewed/downloaded. Size limits, private-network DNS checks, bounded redirects and credential-free external downloads apply.
- Android 10+: saving uses MediaStore pending rows and publishes only after the complete streamed copy; failure removes the row. Older Android uses the document picker. Sharing uses scoped FileProvider directories and temporary read grants.

### Generation

In **Settings → Model Selection → Media generation**, choose independent image, video and music/song models from connected Providers. All three types start **Off**. Each can be disabled independently without changing Chat, Agent or Team text-model assignments. Disabled types are rejected in the tool and before worker execution; turning a type off cancels its pending local jobs. Removing a provider key never falls back to another account.

| Type | Implemented providers | Generation controls |
|---|---|---|
| Images | Gemini, OpenAI, xAI, OpenRouter image-output catalog | Aspect ratio; supported resolution/quality; PNG/JPEG/WebP, background and compression where supported |
| Video | Gemini Veo 3.1, xAI Grok Imagine | Aspect ratio, supported resolution/duration; optional audio for xAI |
| Music & songs | Gemini Lyria 3 Clip / Lyria 3.5, existing paid MiniMax music API accounts | MP3 or supported WAV, vocals/instrumental, lyrics/language, genre, mood, instruments, tempo and duration guidance |

Only implemented generation families are offered. Image/video input support on a text model does not imply generation support. Refresh OpenRouter to discover models declaring image **output**. Built-in IDs are suggestions, not a promise that an account has quota/access. MiniMax music requires an existing paid API account under its current availability rules. Advanced model IDs are validated within the selected provider's supported generation family.

Each type also saves creative direction, things to avoid, whether chat may override supported defaults, whether to announce readiness, and optional automatic device saving (Android 10+). Music length/tempo are prompt guidance rather than exact timing guarantees; Lyria Clip is a fixed 30-second MP3. Jobs snapshot their request settings; changing defaults affects new jobs. The text agent cannot enable a type or substitute its selected provider/model.

The `media_generation` tool supports `image`, `video`, `music`, `attach`, `status` and `cancel` under the existing tier/tool policy. Team workers share the same media selections and deliver their job/file cards through the same conversation handler as Chat and Agent. For example, after enabling a video model, ask **Create a video of a sunset over the sea** in ordinary Chat. The tool creates a persistent job and immediately attaches its card. WorkManager generates/polls/downloads; the card becomes playable only after the complete file is saved. A ready message is inserted once into the originating conversation, including while that conversation is closed; deleted conversations are never recreated. Optional auto-save sends images to Pictures/Omni, video to Movies/Omni and audio to Music/Omni. A save failure preserves the generated chat file and offers manual Save.

Provider operation IDs persist so video polling resumes without another billable create request. Job/card records remain available in old conversations. Cancellation prevents late completion from overriding a cancelled card; provider work already submitted may still incur usage. Queued/processing work is never announced as a completed output.

Creation is not automatically replayed after an ambiguous interruption. HTTP automatic connection retries and credential-bearing redirects are disabled. Only the exact Google file-download host/path receives its key, and external redirects do not receive it. Failed existing video operations can be checked again without generating a second video. Outputs and temporary writes are bounded; partial downloads are removed.

### Generation status and presentation

Every card distinguishes queued, requesting/generating, downloading, waiting, completed, failed and cancelled states. HTTP access/quota errors, invalid responses, unexpected exceptions and worker interruption persist a curated error code/detail before exit. Failed creation results still attach their cards in Chat, Agent and Team, and terminal failures are announced once in their original conversation. Raw provider responses and exception messages are not exposed.

Only existing video operations retry transient status-check failures, with a bounded consecutive failure budget; the card retains the last error while waiting/checking. Authentication/model refusals stop immediately. **Check existing job** is available for recoverable failed operations and never submits a second create request. A missing job/file or ended/missing WorkManager task renders an explicit failure rather than an indefinite generating indicator. Foreground lifecycle monitoring reconciles stale jobs and pauses in the background.

Interactive requests use expedited WorkManager scheduling, with a quota fallback and an Android 11 foreground notification. Legacy queued WorkSpecs are promoted in place, preserving their work ID without cancelling or replaying creation. While a card is visible, an unstarted request older than five minutes becomes `QUEUE_TIMEOUT`; its original prompt remains available through **Start now**. A restart retains the job/conversation ID and resets only its queue deadline. Provider requests with uncertain outcomes are never restarted through this action. Atomic snapshot checks keep a stale queue monitor or failure announcement from overwriting a worker that already claimed the request.

Media output cards appear below the current run console and below the saved console when reopening history. Stored message ordering is unchanged. The floating assistant shares this presentation. Cards use a bounded rounded preview, status chip, inline diagnostics, prominent Save and a secondary actions menu. Images expand into the existing zoom viewer; local videos have a sampled cover and explicit play action; audio has play/pause/seek/stop with formatted duration.

Active cards, including queued/waiting requests, display moving soft gradient light with distinct image sheets, a travelling video film strip, or a music equalizer and sound rings. These are decorative scenes rather than fabricated provider output or progress percentages. Failure/cancellation stops ambient animation. Reduced motion freezes the scene; compact/low-memory phones keep fewer primitives at 30 fps. Frame updates stop when the foreground lifecycle stops. No Android 12-only blur API or full-size blur bitmap is required. Card resizing uses a short interruptible transition when motion is enabled.

### Validation limits

Local validation compiles the changed Android/private-unlock/media implementation and Compose media renderer against Android/AndroidX APIs, with fixtures isolating unrelated app services. JVM regressions cover route precedence and cancellation, keyguard verification, voice policy/diagnostics, file-reference extraction, Chat tool-policy execution, and provider HTTP contracts. Provider contract fixtures do not call billable APIs. Instrumented provider tests are included for Android CI/device execution.

This validation is not a full all-flavor Gradle/APK build or a physical keyguard/playback/gallery test. Verify on the target phone: saved PIN with remembered authorization; missing/offline TTS fallback; native/biometric unlock; one failed/cancelled input; image zoom and gallery save; MP3 seek/stop; MP4 close/background pause; attachment retention after restart; queued video completion and cancellation.

Primary contracts:
- https://developer.android.com/about/versions/11/privacy/foreground-services
- https://developer.android.com/develop/background-work/services/fgs/restrictions-bg-start
- https://developer.android.com/training/data-storage/shared/media
- https://developers.openai.com/api/reference/resources/images/methods/generate
- https://ai.google.dev/gemini-api/docs/image-generation
- https://ai.google.dev/gemini-api/docs/veo

Media API contracts:
- https://ai.google.dev/gemini-api/docs/music-generation
- https://ai.google.dev/gemini-api/docs/video
- https://docs.x.ai/developers/model-capabilities/images/generation
- https://docs.x.ai/developers/model-capabilities/video/generation
- https://openrouter.ai/docs/guides/overview/multimodal/image-generation
- https://platform.minimax.io/docs/api-reference/music-generation

## Long local FAQ messages

The experimental Java reader accepts up to 8,192 UTF-16 code units and routes one question of up to 512 units through the frozen v10 support checkpoint and v15 quantity veto. It returns a reviewed FAQ answer or an extracted English numeric witness with its source ID. CLARIFY and NO_MATCH are separate caller-visible outcomes. No additional learned weights, backend or chat-history scan is required.

A question may follow an explicit question or correction marker. For long messages without a marker, the reader also recognizes a final punctuated interrogative clause. Multiple question marks, competing explicit markers, certain conditional prefixes and oversized inputs trigger clarification. These rules cannot resolve arbitrary references, implicit qualifications or multiple intentions. Ambiguous messages can still be segmented incorrectly. The reader is not activated in the application.

The host replay adds a repeated 2,430-unit bilingual preamble to 58 canonical FAQ questions. Explicitly marked questions reproduced the short answer and source in all 58 cases. These questions already appear in the index. In a harder retrospective replay on 36 unmarked v15 variants, it returned two correct references, no wrong references and withheld 34. Fifteen of those 36 have supported answers. The benchmark measures host read calls with preconstructed strings and a loaded model. It does not measure Android startup, memory or phone latency.

A next experiment should reserve naturally written long messages with scope changes and pronouns, annotate which clauses constrain the answer, and compare this one-clause baseline with bounded selection of two evidence-bearing clauses. Break out supported refusals and context-changing errors before considering app integration.
