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
