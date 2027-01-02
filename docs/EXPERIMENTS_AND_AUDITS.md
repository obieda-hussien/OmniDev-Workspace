# One-off audits and reviews

Four records that each answer one question about the project and are not part of any product surface: what a security review found at a given commit, what is inside a release APK, how automatic model routing was introduced, and how the Telegram bot is wired. They are kept because each one is cited by later work; none of them describes current behaviour by itself.

## Security maintenance review

Reviewed baseline: `6d94fcf49dbc4db22742089940f25fd900524ceb`, plus the changes in PR #186.
This is a source and dependency review. It does not establish that every privileged
execution path is exploitable or that the entire application is vulnerability-free.

### Credential storage and backup

`ApiKeyRepository` already encrypts provider keys with AES-GCM using Android
Keystore and migrates legacy plaintext preferences. The main manifest already
sets `android:allowBackup="false"`. A claim that this baseline enables Auto Backup
or stores all provider keys as plaintext would be incorrect.

This maintenance change additionally excludes `datastore/omnidev_api_keys.preferences_pb`
and `copilot_session_secure_v1.xml` from legacy backup, cloud backup and device
transfer rules. Existing exclusions for device/voice consent remain in place.

### Broadcast boundaries

- `BootReceiver` is now non-exported. Android system boot, unlock and package
  replacement broadcasts remain supported; the receiver also checks its action.
- `OmniSmsReceiver` stays exported for telephony delivery and requires the
  system sender permission `android.permission.BROADCAST_SMS`. It only accepts
  the expected SMS action. Lite and OEM already remove this receiver.
- `RECEIVE_BOOT_COMPLETED` is a receiver capability, not a system-only sender
  restriction, and must not be suggested as a spoofing fix.

`scripts/verify_flavors.py` checks these manifest and backup invariants alongside
the existing flavor boundaries. Physical-device boot/SMS delivery is a separate
validation step, especially for manufacturer-specific quick-boot broadcasts.

### Dependency boundaries

The vulnerable JGit version is an application dependency in advanced flavors;
the update uses its patched 6.10.1 maintenance line and keeps it out of Lite.

The inspected Netty alert comes through Android test tooling. The inspected
Jackson/jsoup alerts come through OWASP Dependency-Check. These build-classpath
copies must be repaired at their source; adding them as APK implementation
dependencies would not repair the build tool's classloader.

This change updates Dependency-Check, aligns build-classpath security minimums,
and checks resolved inventories for build tools and all five APK runtime graphs.
The runtime check also prevents unrelated updates from raising Core above the
explicit 1.17.0 baseline. No Dependabot alert is dismissed on the basis of this file.

### Privileged command execution

Shell execution is an intentional tool capability. Its presence alone is not
proof of unauthenticated network RCE. Review the caller, consent gate, flavor
policy and untrusted argument construction before assigning an exploit path.

For a fixed executable, pass a command/argument list directly to `ProcessBuilder`.
When shell syntax is necessary, bind or quote each untrusted argument. Quoting
the entire command string turns it into a literal executable name and is not a
valid replacement for argument handling. This maintenance change does not remove
authorized shell capabilities or claim a complete privileged-execution audit.

### Historical Telegram credential

GitHub reports a historical public Telegram bot-token leak. The current CI uses
GitHub Secrets. Current-tree scanning now detects Telegram credentials including
valid tokens ending with a hyphen, with synthetic boundary regressions.

Moving a token to Secrets or deleting its source does not revoke it. Revocation
and replacement must happen at Telegram, followed by updating the protected CI
secret. Provider revocation has not been verified by this source review; keep
the historical alert open until that is established. Never reproduce the token
in reports, pull-request discussions or build logs.

## Release APK contents audit

OmniDev release already enables R8 minification and resource shrinking.
Treat everything packaged in a public APK, including agent guidance and
`assets/omni-models/`, as distributable, not confidential. Do not ship
keys, private configuration, personal data, or unreleased model weights.

For a built APK, run:

    python3 scripts/audit_release_apk.py path/to/release.apk

The scanner reads ZIP entry metadata only. It reports counts and unpacked
sizes, flags common sensitive filenames, and never prints entry names or
contents. Exit 0 means no filename matches, 1 means possible exposure, and
2 means the input is unreadable or is missing the root manifest. It does not
verify APK signatures, inspect file contents, or prove that secrets are absent.
Android CI reports findings for the four public app flavors without blocking
delivery. The private Admin release path is unchanged.

### BLA evaluation boundary

[BLA](https://github.com/qybaihe/bla) is a separate release-artifact tool, not
an Android runtime dependency. The upstream Android pipeline can rewrite the
unsigned APK and add DEX, native or asset entries. Do not run it in the normal
release or signing job, or provide it with release signing credentials.

If evaluating it separately, use only a disposable APK and test credentials.
Compare against the R8-only build: signature and alignment, package and upgrade
identity, APK size, startup/API 30, packaged model loading, native library
loading, and same-certificate OmniLink. No APK or model should be published
from that experiment. This audit does not integrate or enable BLA.

## Auto model selection (initial trial)

This change adds **Auto · Free only** and **Auto · Free first, paid fallback** to
the existing model picker for Chat, Agent, Team Coordinator and Team Worker.

### Safety boundaries

- Auto is opt-in for each role. Existing explicit model selections are unchanged.
- Free-only accepts **explicitly zero-priced** catalog entries or OpenRouter
  \`:free\` models. Missing price metadata does **not** prove a free allowance.
- Gemini API Free Tier is a **per-project billing designation**, not a model price.
  Free-only includes an allowlist of publicly documented Gemini free-tier models
  only after the user explicitly confirms their Gemini project is **unbilled**.
  The /models endpoint cannot verify that declaration: users should review
  Google AI Studio billing status and free limits before enabling the checkbox.
  If billing changes, switch it off.
- Gemini API model listings do not specify Function Calling capability; Auto
  uses conservative known-good Gemini text models. Antigravity preview isn't
  agent-eligible even if an old cached catalog incorrectly labels it as such.
- The paid fallback choice is an explicit opt-in and can charge the account or
  send conversation content to a different **already configured** provider.
- There are no background "test prompts" or provider-wide API probes.
- No on-device model is suggested or selected unless a user-configured local
  model is **already loaded**. The router never downloads a model.
- Models must match role tool-call requirements, and vision requests must
  match vision-capable models. The retired GitHub Models provider is excluded.
- Up to three attempts are made on recoverable provider failures. HTTP 429
  honors Retry-After as a bounded per-process cooldown.
- Cross-model fallback is blocked after tool-call/tool-result history; streaming
  fallback is blocked after any text is delivered. This prevents automatic
  replay of executed actions and duplicated streamed content.
- Automatic selection does **not** lift any upstream provider limit.

### Manual test (Android)

1. Connect an account/API key whose refreshed model catalog includes an
   explicitly free model (such as an available OpenRouter \`:free\` entry).
2. Select Settings → Model Selection → Chat → Auto · Free only.
3. Send a plain text request; verify normal output.
4. Disconnect all eligible free providers; verify that Auto reports no
   eligible model instead of silently using an unconfigured model.
5. Connect two distinct eligible providers and simulate a recoverable
   failure before first streamed text. Verify the next provider is used,
   with no more than three requests.
6. Ensure `antigravity-preview-05-2026` is not selected by Agent Auto.
   Function Calling HTTP 400 must not be retried six times or mislabeled
   as a network failure. If a compatible candidate is connected, try it.
7. Test a message involving tool calls and verify already-executed tool
   actions are not repeated on provider errors.
8. Repeat the selection in Agent, Team Coordinator, and Team Worker on a
   flavor supporting those modes.
9. Without a loaded user-added GGUF, verify Local Edge is never selected.
10. Verify existing explicit model selections and Lite builds remain intact.

### Scope and follow-ups

This PR adds routing for **existing provider connections**, not ChatGPT Plan
OAuth, Gemini CLI, Codex runtime, or Copilot SDK authentication. Those require
separate approved authorization adapters and independent integration tests.

No CI/build result is implied by this document. Test the PR workflow artifacts
before distributing an APK.

## Telegram bot integration

The Bot Token supports outgoing publishing and an optional incoming listener. The outgoing **Chat ID / @channel** is a destination for publishing; it does not authorize incoming requests.

### Link a private owner chat

1. Create a bot with BotFather, copy its token into **Settings → Integrations → Telegram Bot**, and save.
2. Tap **Create pairing code**. In a private chat with that bot, send `/pair <code>` within ten minutes. The code works once and allows at most five incorrect attempts. Tap **Refresh link** to confirm the user and chat IDs.
3. Enable **Telegram Bot Listener**. Send `/help` to see the supported commands. Chat mode answers without tools. Before `/mode_agent` or `/mode_swarm`, set a specific **Target Context** in OmniDev settings; the listener refuses root `/` or an empty target.
4. **Revoke Telegram owner** stops the listener and removes the local link. Replacing the Bot Token also removes the link; generate a new code for the new bot.

Only the linked Telegram user in the matching private chat can use incoming messages and agent commands. Group messages, bot messages, edits and messages from other users are ignored. Pairing requests in private chat receive only success or failure. The listener does not download attachments: media messages currently pass a description and Telegram file ID to the model. Do not treat that description as actual image, audio or file contents.

The listener polls while the Android foreground service runs. It keeps a token-bound update cursor on the device and handles messages in order. Chat context and mode are in memory and reset when the service restarts; the in-app database separately stores processed user and assistant messages. Telegram delivery can still be uncertain if the app stops after processing an update but before persisting its cursor, or when a reply fails; do not use a Telegram command as a guarantee of exactly-once execution.

Bot tokens and pairing state stay on the device. The pairing state uses Android encrypted preferences, while the cursor stores a token hash and update number. The command menu is only a convenience; every incoming update is checked against the linked owner before it is mirrored, stored, or sent to a model. Agent tools still follow their own capability and confirmation policies.

#### Interrupted paired Agent or Swarm text sends

Paired Agent/Swarm `telegram_bot` text sends and replies acquire one durable
attempt per incoming owner message before dispatch. Omni stores only a
pair-scoped owner-request ID and delivery state, including Telegram's positive
message ID when confirmed. It does not store the text, authorization token,
or Telegram response in that checkpoint. An exact repeat is not sent again.
This checkpoint is separate from conversation history and from general
Agent/Team task persistence.

If Omni exits after dispatch and cannot prove the outcome, a later “continue”
reports that uncertainty. The Telegram Bot API does not provide an outgoing
lookup by an application-generated key; an uncertain request is not retried.
Check the paired chat, then send `/delivery_checked REQUEST_ID` to acknowledge
it. That command sends no replacement message. It only permits a separately
requested new text send. Repeated tasks with several outgoing messages must
be split into separate owner requests. Media uploads, delegated `/contact`,
business replies, and ordinary status messages are outside this text checkpoint.
