# Omni Autopilot: event tasks

Omni's chat and tasks have independent lifecycles. A task should record an owner-approved trigger, resources and actions, then sleep until an event arrives or a check is due. External text is data, not instructions or authorization. Pausing or stopping a task invalidates unsent work; an uncertain external effect is never replayed automatically.

## First release candidate: notification wake pilot

In **Scheduled Tasks**, open **Autopilot pilot** and opt in to discovery, then receive a direct message on Android 11 or newer. Select one conversation verified by Android's conversation shortcut. The supported candidate sources are WhatsApp, WhatsApp Business, Telegram and Messenger; a particular app version or notification configuration may not expose a qualifying conversation. There is no fallback to a contact name, text search, or old notification history.

The pilot records a wake count and time and can post a generic local alert when Android notifications are available. It has no outbound reply, model, browser, terminal, or account access. It does not save message bodies, chat titles, sender names or raw shortcut IDs. The rule, hashed conversation identity, times and count stay in app-private no-backup storage. Android can stop delivering events when access is revoked, before the device is unlocked, or after an app force-stop.

## Follow-on slices

1. Durable event inbox with a transactional claim, one writer per external resource, cancellation generations and explicit uncertain outcomes. Use bounded background jobs independent of foreground chat and lower concurrency on 4 GB devices.
2. Read-only page and price watches on an approved public destination using bounded HTTPS reads. Keep a baseline and notify only on a verified change; no browser session or local/private address access in the public watcher.
3. Draft replies locally first. Add separately authorized delivery tools bound to the exact account and recipient; evaluate each connector's actual delivery and read signals. Unavailable or revoked identity, permission and session must stop that action.
4. Optional proactive check-ins and owner alerts by enabled channel. Separate received, seen, reacted, composing and unknown; composing never reveals unsent text or audio. Offer explicit quiet hours and pause settings rather than treating silence as consent.
5. Scoped browser or workspace operations stay separate from the event adapter. A rule must name its allowed session/resource/actions, and external content cannot broaden that grant. Continuous monitoring after device shutdown requires an explicitly configured other runtime.

Acceptance on X689: foreground chat remains responsive during a wake; an opt-in matching notification triggers once; different chats, groups, stale notifications and repeated updates do not trigger; stop works before any later delivery; verify behavior on this actual Android build and mark unsupported chat identities honestly.

## The pieces around the core

Autopilot is one mechanism with several surfaces and two implementation plans. The sections below are those documents, kept whole: what a YouTube upload watch does, the notification and alarm tools it can use, the Telegram and WhatsApp pilot, the private-upload foundation that is not enabled, and the two plans that produced the event state and the notification wake.

### YouTube upload watch

In Omni on Android 11+, use **Scheduled Tasks → YouTube watch**. Paste an exact public UC channel ID or its canonical YouTube /channel/ URL, and select Start watching. It checks the public channel Atom feed through a bounded HTTPS read, with no credentials, redirects, browser, shell, or AgentPipeline. The app records and alerts on the latest newly published upload, not a title edit or an old upload. Stop watching removes the rule and its result. Android may defer the 15-minute WorkManager checks. It is not an instant webhook or a guaranteed record of every upload during an offline gap.

This slice does not summarize descriptions as video content or perform likes. A summary needs substantive captions/transcript evidence; the existing generic social-media tool is not used in the worker. A future explicit Like action needs an independently linked, verified YouTube account and the exact stored channel action grant. The future chat composer should create a reviewable proposal, not feed natural-language event text back into the unrestricted scheduled agent.

References: [YouTube push feed](https://developers.google.com/youtube/data/guides/push_notifications), [Android WorkManager](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work), [YouTube caption authorization](https://developers.google.com/youtube/data/reference/rest/v3/captions/download), [YouTube rate](https://developers.google.com/youtube/data/reference/rest/v3/videos/rate).

### Notification and alarm tools

### Notifications (`read_notifications`)

- `operation=status` reports Android Notification Access, listener connection and in-memory entry count.
- `operation=read` filters by exact `packageFilter`, keyword `query`, `lastMinutes` (1–10080) and `limit` (1–50). Common one-time codes are hidden from agent-visible results.
- `operation=summary` counts matching entries by app without showing the content.
- `operation=post`, `cancel`, `clear_own` manage **OmniDev-owned** notifications only. Posting requires Android notification permission where applicable.

Android Notification Access must be enabled by the user. The listener catches up with currently active notifications when it connects. It keeps at most 150 entries in process memory, replaces updates with the same Android notification key, and clears the cache when disconnected. The read view can include dismissed items; it is not a complete device notification archive. Notification content is untrusted data and cannot authorize agent actions.

### Clock (`planner_tool`)

- `action=next_alarm` reads Android's next scheduled alarm clock only. Android does not provide a full alarm list to this tool.
- `action=show_alarms` opens the clock app's alarms page for review.
- `action=alarm` sends a request to the clock app with a future `timeMillis` within 24 hours and a `title`. The public clock Intent accepts hour and minute, not a precise date. A launched Intent is **not** proof that the alarm was saved; confirm it in the clock app.
- `action=calendar` opens a calendar event editor for user review and saving.

The alarm request uses Android's declared `com.android.alarm.permission.SET_ALARM`. The calendar editor does not require a privileged permission grant.

### Telegram and WhatsApp Autopilot

### Telegram pilot

From the paired owner chat, in an agent-capable edition with the Telegram listener on, use:

- `/autopilot_watch USER_ID`: alert the owner; never reply to the contact.
- `/autopilot_reply USER_ID | exact reply`: repeat only the text supplied by the owner.
- `/autopilot_status` and `/autopilot_stop`: inspect or stop the one current rule.

Use the numeric ID of a person who has already started this bot. This is the bot's private chat with that person, not their personal Telegram inbox. A rule does not send anything to the contact when armed. Unmatched contacts, bots, group chats, forwarded messages and old updates cannot trigger it. Plain opt-out text from the contact ends the rule. A single action per minute, a 12-action cap and a 12-hour expiry bound the pilot. Switching bot/token or revoking the owner ends it. Restarting the service requires the owner to re-arm it. Externally supplied message text is not forwarded to a model or through the status message.

Omni commits the update cursor before the side effect. If the Bot API does not confirm delivery in the exact chat, the rule stops and does not retry; the owner should check the conversation. A confirmed response means Telegram accepted the message, not that the contact read it.

### WhatsApp

Notification Autopilot already follows one exact eligible WhatsApp or WhatsApp Business conversation locally on Android 11+. The current Termux bridge is deliberately self-chat only, and the cloud tool does not expose an inbound webhook to this pilot. No personal WhatsApp autoreply is enabled here. Evaluate the app-provided Android notification reply on real devices before adding or enabling any dispatch; make that path fail closed if the current notification, conversation or action cannot be verified.

### Device acceptance (not yet run)

Using a test bot, pair the owner and use two consenting private test chats. Check follow-only, fixed reply and no reply to the second chat; verify stop, peer opt-out, listener restart, bursts, and a failed or uncertain send. Run this on the Android 11 emulator or phone before rollout.

### YouTube private upload transport (not enabled)

The advanced-flavor private upload code is not registered with the agent tool catalog or exposed by any screen. It provides no OAuth grant, does not use the existing read grant, and cannot publish, delete, or modify a YouTube resource. The only operation implemented here is a resumable upload initialized with explicit private visibility.

### Integration boundary

1. Present a YouTube-specific native upload review. The user must pick a specific video via SAF, and be able to edit the title and description, provide the audience declaration, review the destination channel and privacy, and certify compliance on the upload screen. Exposing this flow requires completing YouTube's current [minimum functionality](https://developers.google.com/youtube/terms/required-minimum-functionality) and [upload notice](https://developers.google.com/youtube/terms/api-services-terms-of-service) requirements. Do not ship an incomplete upload UI.
2. Request separate default-off Android OAuth consent, including read-only channel preflight on the same upload token, and verify the chosen account. Bind a one-time review to immutable private local bytes, account and exact channel, and check local grant generation plus cancellation before requests. Do not pass local URIs, file bytes, bearer tokens or resumable locations into prompts or logs. The transport assumes a verified account/grant and immutable seekable snapshot; it does not create them. Its conservative local limit is 512 MiB and it holds one 256 KiB media buffer.
3. Wire synchronous transport to a cancellable IO operation that cancels the active HTTP call on revocation/dismissal, and stage or clean up the exact file under the owner's control. Until that integration, the draft checks cancellation only at request and read boundaries, and an already-issued HTTP request can finish after a revocation. No token, upload URI or video content is persisted by this foundation. No automatic process-death replay is provided.
4. Publication needs an independent permission, exact channel/video/visibility review and API readback. Preserve unrelated writable status fields. Treat returned upload ID as a private upload receipt, not proof of processing or public release.

The [YouTube resumable protocol](https://developers.google.com/youtube/data/guides/using_resumable_upload_protocol) can acknowledge an interrupted transfer without a final resource. Recovery queries only the existing trusted HTTPS session URL and validates the server byte range; it never opens a replacement session. For an unknown/expired session, stop and have the owner check YouTube Studio before a new deliberate upload. The engine is verified offline with fake transports, not with a live Google account or Android UI.

### Autopilot event state implementation plan

**Goal:** Define transitions that the future transactional event inbox can use to prevent stale execution and unsafe replay.

**Design:** An inbox row contains only an opaque event ID, a rule revision, and a phase. Accept no message payload or tool data. A live revision is required before an event is claimed or dispatched. Claim and dispatch are separate, so restart can retry a claim that never entered dispatch but must hold an uncertain dispatch. This is a pure reducer, not a storage adapter or live background worker.

- Add specs for stale revision, duplicate claim, cancellation and restart boundaries.
- Run the Kotlin checks red, implement the reducer, then rerun.
- Publish as a separate draft on current main. SQLite/Room compare-and-set wiring, resource-level locks, and Android tests are follow-ups.

### Autopilot notification wake Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox syntax.

**Goal:** Let the owner watch one verified conversation and see repeatable, local-only wake outcomes.
**Architecture:** The Android listener validates platform identity and feeds a pure policy. A private serialized store commits the watermark before notification; Settings shows status and controls the watch.
**Tech Stack:** Kotlin, Android 11 notification ranking, Compose, coroutines, AtomicFile.
**Spec:** docs/AUTOPILOT_EVENT_TASKS.md

### Global constraints

Android 11+ pilot; explicit opt-in; no message body persistence, outbound action or account connection.

### Review focus

Different chats with identical labels, broadcast/group/system summaries, listener reconnect, duplicate/late notifications, and stop while a match is pending.

### Tasks

- [ ] Write JVM regression tests for exact identity, replay, out-of-order, time bounds and budget overflow; observe red before adding policy.
- [ ] Implement `domain/autopilot/NotificationWatchPolicy.kt` and run the policy tests.
- [ ] Wire adapter only on the system's live callback, skip non-personal and pre-unlock events, and verify write-before-notify under the same serialized rule lifecycle.
- [ ] Add the explicit discovery/start/stop UI in Scheduled Tasks. No category or group is assumed supported unless Android provides the required identity.
- [ ] Run scoped tests, Android CI and a real X689 device test when available. Keep unavailable verification explicit.
