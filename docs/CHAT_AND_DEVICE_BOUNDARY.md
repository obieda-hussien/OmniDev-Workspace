# Chat talks and reads; Agent acts on the device

Product decision, confirmed by the owner on 2026-12-12. This is the intended shape of the product,
not a temporary limit or a missing feature.

## The boundary

Chat is for talking and for simple, fast, read-only tools: search, the web, the browser, files and
memory. Device control stays out of it. A request that needs the phone itself - open an app, play a
video, tap a screen, read the notification shade - is handed to Agent mode, which owns the device
tools.

The hand-off is a normal next step, not an error. The answer says what is about to happen and offers
the switch. On a build without Agent mode the answer states plainly that this build cannot do it from
chat, rather than promising an action it cannot perform.

## Why

A chat surface that can drive the phone is a different product: every conversation would carry
device-control authority, and a misread sentence would become a tap. Keeping Chat read-only means a
wrong answer in chat costs an answer, not a phone state. The capability still exists; it lives in
Agent mode, where the run has an explicit objective, its own tools and its own record.

## How it is implemented

- `ChatDeviceIntent` recognises a request that needs the device and answers it before any model call.
  Nothing is executed on the device from Chat.
- The hand-off returns an `ExecutionModeRequest` with trigger `CHAT_CAPABILITY_GAP`, so the UI offers
  the switch.
- `ChatActionClaimGuard` refuses to publish an action promise or a success claim from a run that made
  no successful tool call. A run that did nothing says it did nothing.
- `ChatToolLoop.CHAT_TOOLS` gains no device tool. Adding one would cross this boundary and needs the
  owner's decision, not a code change.

## Related

- `docs/AGENT_EXECUTION_RECOVERY.md` - what happens when an execution run fails.
- `docs/DOT_CAPABILITY_GAPS.md` - how a missing capability is detected and routed.
