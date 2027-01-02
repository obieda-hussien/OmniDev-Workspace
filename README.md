# OmniDev Workspace

**An AI agent that runs on your Android phone.** Talk to a model, or hand it a task and watch it work: it reads the screen, taps, types, runs shell commands through Termux and Shizuku, reads your local repositories, and has to show evidence for what it claims it did.

> **Status: alpha. One maintainer. No stable release.** Read [Maturity and limits](#maturity-and-limits) before you install it.

[![Security gate](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/security-gate.yml/badge.svg?branch=main)](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/security-gate.yml)

<!-- Screenshots: three images belong here, and they are the first thing anyone will look for.
     1. Chat with a reply in progress.
     2. An Agent run with the Agent Console open, showing steps and evidence.
     3. The floating assistant over another app.
     Add them under docs/screenshots/ and replace this line with a three-column image table. -->
Screenshots are coming: chat, an agent run with its evidence, and the assistant over another app.

## What it does

OmniDev is one app with three ways to work:

- **Chat** for a conversation with the model.
- **Agent** for a task that needs tools. Every step is listed in the Agent Console, with the tool, its input, its output and whether it succeeded.
- **Team** for work that splits into independent pieces. A coordinator plans, workers run, and they share one budget.

It talks to a model you configure: a cloud provider with your own key, or a GGUF model running on the phone in the Pro edition, which is the one that builds the native inference engine. Nothing is included and no subscription is sold.

## What it does that other phone agents do not

- **It cannot claim success the run cannot support.** The model proposes that it is finished; the runtime decides. A finish gate checks the proposal against a ledger of what the tools actually returned, and a rejected finish sends the model back with the reason. A postcondition on a tool call records what the call was supposed to produce, so "done" with no evidence does not pass.
- **The ledger survives compaction.** It is a deterministic record, never summarized by a model, so a long run that drops context still fact-checks its own final answer against real tool output, including file paths no tool ever returned.
- **Device control is a first-class tool surface.** Accessibility actions, screen reading, notification reading, an input method and a floating assistant, plus shell through Termux and Shizuku. Shell commands, privileged actions and deletions stop at an approval dialog that shows what will run; screen taps inside a task do not, so the task you give it is the control.
- **Autopilot: a standing task woken by an event.** You write the task once; a notification can wake the app while it is closed, run the task, and record the result. This is the feature the project is currently hardening.
- **Local where it can be local.** Room database, local repository indexing with file and line references, a custom wake phrase with Vosk recognition and offline Android TTS, keys in app-private storage.
- **Two extension paths.** MCP for external tool servers, and OmniLink, a signer-verified protocol for other apps on the same phone to offer capabilities.

## Install

### Download

The signed APKs are on the [latest release](https://github.com/obieda-hussien/OmniDev-Workspace/releases/latest): four files, one per edition, each name carrying its version and versionCode.

- `OmniDev-lite-0.1.2836-vc2836-signed.apk`
- `OmniDev-norm-0.1.2836-vc2836-signed.apk`
- `OmniDev-pro-0.1.2836-vc2836-signed.apk`
- `OmniDev-oem-0.1.2836-vc2836-signed.apk`

Lite if you just want to talk to it, Standard to let it operate other apps, Pro for Shizuku, root and the security tools, and OEM only for building it into a ROM. All four are signed with the project's release key and carry v2 and v3 signatures. That certificate's SHA-256 fingerprint is `76bc3e31e594557a9279e047b63993098690e8363123515cfa787bb7595b5d20`, and it stays the same across releases, so `apksigner verify --print-certs <file>` on a download can be checked against it.

### Build it yourself

You need JDK 17, the Android SDK for API 36, build tools 35.0.0, CMake 3.22.1 and NDK 27.0.12077973.

```sh
git clone --recurse-submodules https://github.com/obieda-hussien/OmniDev-Workspace.git
cd OmniDev-Workspace
sdkmanager "platform-tools" "platforms;android-36" "build-tools;35.0.0" "cmake;3.22.1" "ndk;27.0.12077973"
./gradlew :app:assembleNormDebug
```

The APK lands under `app/build/outputs/apk/norm/debug/`. Debug builds are signed with the local debug key, so they install, but they are not the release signer. For Pro or a native local model, use `assembleProDebug` with the native toolchain ready. A release build is unsigned unless you supply your own signing properties, which is deliberate: see [Build from source](docs/DEVELOPMENT.md).

## What it needs on your phone

| Requirement | Why | What happens without it |
|---|---|---|
| Android 7.0 (API 24) or newer | Minimum supported version | Will not install |
| A model provider key, or a local GGUF model in Pro | Every reply comes from a model you choose. Standard does not build the native inference engine, so it needs a provider | Chat does nothing |
| Accessibility service | Reading the screen and tapping for you | Chat and repository work only |
| Termux and Shizuku | Shell commands without root | No shell tools |
| Notification access | Autopilot waking on a notification | No event-driven runs |
| Microphone, if you want the wake phrase | "Hi Omni" and voice commands | Voice stays off |
| Overlay permission, for the floating assistant | The assistant over other apps | In-app use only |

The app asks for broad access because its job is to act on the phone. Every action goes through a preview and an approval gate, and the edition you install decides what is available at all.

## Editions

| Edition | Application ID | What it is |
|---|---|---|
| Lite | `com.omnidev.workspace` | Conversation, retrieval, media. No Agent, no accessibility, no shell. |
| Standard | `com.omnidev.workspace.norm` | Lite plus Agent, accessibility and terminal tooling. Start here. |
| Pro | `com.omnidev.workspace.pro` | Standard plus privileged tooling and local inference. |
| OEM | `com.omnidev.workspace.oem` | For a provisioned system image. Sideloading does not grant the privileges. |
| Admin | `com.omnidev.workspace.admin` | Internal testing build. Not distributed. |

## Maturity and limits

Written to be true rather than flattering:

- **Alpha, and one person.** Developed and tested mainly on a single physical phone. Features land continuously; there is no stable release and no promise that a build will not break something. What it does have is 563 merged pull requests, about 2,700 test methods and six CI workflows, because the execution engine is where the bugs were worth catching.
- **CI is not all green, and the red is not the build.** Every pull request runs unit tests, lint, an API 30 emulator UI pass, a release build and a notification wake proof. The wake proof fails intermittently in instrumentation teardown, after the test itself has run, so the run reports no result and the workflow goes red. That is a harness problem being fixed, not a failing build, and it is why there is no CI badge at the top of this page.
- **Coverage is uneven.** The parts with heavy test coverage are the execution engine, the tool contracts, the evidence gate and the database migrations. The parts that need a real phone (voice, lock screen, OEM behaviour, media generation, messaging bridges) are verified by hand, by me, on one device.
- **Screen actions are not confirmed one by one.** Shell commands, privileged tools and deletions ask first; a tap or a type inside a running task does not. If you want to approve each step, use Chat for advice and give Agent mode a narrow, specific task.
- **Your provider is your provider.** Model availability, price, quota and capability belong to the account you connect. A configured key does not prove a listed model works.
- **Some subsystems are experiments.** Neural rerankers and support models are in the repository and off in the normal APK. The local wake phrase is acoustic matching, not voice authentication, and no accuracy figure is claimed.
- **Not everything is exactly-once.** A send, a payment or an accepted provider job can happen twice if a run is retried, and external side effects do not roll back.
- **Background work depends on Android.** Aggressive battery managers will stop long runs. Autopilot needs notification access and survives only as well as the OEM allows.

## Your data

Conversations, memory, learned tasks, indexed repository text and keys stay on the phone. A request sends the context it needs to the provider you configured; that provider's terms apply to it. Keys are stored in app-private storage, not in the source tree and not in a cloud account of mine. See [Privacy](PRIVACY.md).

## Documentation

Five documents cover most of it: [Architecture](PROJECT_ARCHITECTURE.md) for the request lifecycle, [Device access](DEVICE_ACCESS.md) for permissions, [Autopilot](docs/AUTOPILOT_EVENT_TASKS.md) for background runs, [Tool contracts](docs/TOOL_EXECUTION_CONTRACT.md) for how a tool result is judged, and [Development](docs/DEVELOPMENT.md) for building. The rest are indexed in [Project files](docs/PROJECT_FILES.md) and in `docs/`.

## License

[Apache License 2.0](LICENSE). You can use, modify and redistribute this project, including commercially, provided you keep the copyright notice and the [NOTICE](NOTICE) file. The license grants no rights to the project's name or logo, and it comes with no warranty.

Third-party components keep their own licenses: see [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) and [ATTRIBUTION.md](ATTRIBUTION.md).

## Contributing, support and security

Issues are open: if something breaks, use the bug report form and include your phone model, Android version, what you did and what happened. Pull requests are not open to outside contributions yet; if you want to fix something, open an issue first so the shape of the change can be agreed. Read [CONTRIBUTING.md](CONTRIBUTING.md) before you propose one. Security reports go through the private route in [SECURITY.md](SECURITY.md), not a public issue.

Built by [Abdelrahman Hussein](https://github.com/obieda-hussien). Much of the code was written with AI assistance: early work with Claude, Gemini, Jules and GitHub Copilot, later work with ChatGPT and OpenAI Codex, all under my review and merged through CI.
