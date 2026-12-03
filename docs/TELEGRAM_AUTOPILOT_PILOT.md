# Telegram and WhatsApp Autopilot

## Telegram pilot

From the paired owner chat, in an agent-capable edition with the Telegram listener on, use:

- `/autopilot_watch USER_ID` or `تابع رسائل USER_ID`: alert the owner; never reply to the contact.
- `/autopilot_reply USER_ID | exact reply` or `رد تلقائيًا على USER_ID | نص الرد`: repeat only the text supplied by the owner.
- `/autopilot_status` and `/autopilot_stop`: inspect or stop the one current rule.

Use the numeric ID of a person who has already started this bot. This is the bot's private chat with that person, not their personal Telegram inbox. A rule does not send anything to the contact when armed. Unmatched contacts, bots, group chats, forwarded messages and old updates cannot trigger it. Plain opt-out text from the contact ends the rule. A single action per minute, a 12-action cap and a 12-hour expiry bound the pilot. Switching bot/token or revoking the owner ends it. Restarting the service requires the owner to re-arm it. Externally supplied message text is not forwarded to a model or through the status message.

Omni commits the update cursor before the side effect. If the Bot API does not confirm delivery in the exact chat, the rule stops and does not retry; the owner should check the conversation. A confirmed response means Telegram accepted the message, not that the contact read it.

## WhatsApp

Notification Autopilot already follows one exact eligible WhatsApp or WhatsApp Business conversation locally on Android 11+. The current Termux bridge is deliberately self-chat only, and the cloud tool does not expose an inbound webhook to this pilot. No personal WhatsApp autoreply is enabled here. Evaluate the app-provided Android notification reply on real devices before adding or enabling any dispatch; make that path fail closed if the current notification, conversation or action cannot be verified.

## Device acceptance (not yet run)

Using a test bot, pair the owner and use two consenting private test chats. Check follow-only, fixed reply and no reply to the second chat; verify stop, peer opt-out, listener restart, bursts, and a failed or uncertain send. Run this on the Android 11 emulator or phone before rollout.
