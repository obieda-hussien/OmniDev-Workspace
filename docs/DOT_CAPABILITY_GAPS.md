# Dot-inspired capabilities for OmniDev Workspace

Build alongside Autopilot, not inside an unrestricted event executor. Reuse the existing Kotlin/Compose and local stores. Keep API 30 and a 4 GB phone in the acceptance matrix. A source-level match is not evidence that a connector or a physical device is configured.

| User-facing idea | What Omni already has | Next useful addition |
| --- | --- | --- |
| Activity outside chat | A [durable background chat registry](../app/src/main/java/com/omnidev/workspace/data/background/BackgroundChatTaskStore.kt), Scheduled Tasks and in-chat execution evidence | **First slice:** Scheduled Tasks → Work activity, showing aggregate recorded run states on demand. Next: a list with one row per run and a safe jump to its originating conversation. |
| File and artifact delivery | Project files, attachments and [durable generated media](CHAT_MEDIA_AND_UNLOCK_RECOVERY.md) | One artifact list with provenance, clear export preview and native Android sharing only when explicitly chosen. |
| Browser collaboration | [Headless browser sessions](../app/src/main/java/com/omnidev/workspace/data/tools/HeadlessBrowserManager.kt) and a visible browser viewer | Hand the exact current session to the owner for a login or decision; continue only once control is explicitly returned. No copying credentials between sessions. |
| Connected apps | A [tool and skill catalog](TOOL_AND_SKILL_CATALOG.md) and [Google connection roadmap](GOOGLE_CONNECTIONS_ROADMAP.md) | Report Not linked / Ready / Needs permission per operation using real runtime state. Registration alone is not readiness. |
| Voice and companion | [Local wake phrase](HI_OMNI_LOCAL_WAKE.md) and [virtual companion](virtual-companion.md) | Improve visual state feedback for listening, thinking and waiting before introducing another wake path. |
| Concurrent background work and event watches | [Live steering](LIVE_AGENT_STEERING.md), scheduled jobs and [notify-only Autopilot](AUTOPILOT_EVENT_TASKS.md) | Keep this separate: bounded, durable event execution with explicit stop/restart behavior. |

## Work activity first-slice acceptance

- The panel opens next to Notification Autopilot. It is read-only, takes a snapshot when opened or refreshed, and does not start or reschedule work.
- It reports only known persisted states plus Unknown. It does not read chat bodies, export workspace paths or errors, display session IDs, or claim a remote delivery succeeded.
- On Android 11, start a chat run, open the panel and check the running count; let it finish and refresh; check that it moves to the matching terminal count. Also check an empty installation and large font sizes. This is a manual acceptance procedure, not a completed device test.
