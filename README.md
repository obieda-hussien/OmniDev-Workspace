# OmniDev Workspace

**An Android workspace for chat, coding, device tasks and connected apps**

[![Android CI](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/android-ci.yml/badge.svg?branch=main)](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/android-ci.yml)
[![Public repository security gate](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/security-gate.yml/badge.svg?branch=main)](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/security-gate.yml)

OmniDev Workspace lets you ask questions, inspect a project and run approved tasks from an Android phone. Choose **Chat** for a conversation, **Agent** for work that needs tools, or **Team** for independent investigations. Start with a read-only task and inspect its evidence in the Agent Console.

| I want to… | Start here |
|---|---|
| Try Omni on a phone | [Choose an edition](#editions-and-capability-policy) · [Set up a provider](#quick-start) |
| Work on a codebase | [Select a project](#repository-context-and-developer-tools) · [Connect GitHub](#local-git-and-github-access) |
| Keep work local | [Local inference](#local-inference) · [Voice](#hi-omni-and-local-voice) · [Data boundaries](#data-privacy-and-trust-boundaries) |
| Connect a service | [Google and browser access](#accounts-browser-and-omnivault) · [Messaging](#messaging-and-service-integrations) · [Autopilot](#autopilot-and-background-work) |
| Develop or evaluate a build | [Build](#build-from-source) · [Tests](#testing-and-validation) · [Experimental routing](#experimental-intent-routing) |

**Android 7.0+ (API 24)** · **5 editions** · **165 declared tool names** · **7 bundled skills**. Available tools depend on the edition, chat settings, linked services and permissions. A remote provider can receive the context included in a request.

**Developer and maintainer:** [Abdelrahman Hussein / Obieda](https://github.com/obieda-hussien). Original authors of dependencies, connected applications and inherited components retain their credits and rights. See [Attribution](ATTRIBUTION.md), [Third-party notices](THIRD_PARTY_NOTICES.md) and [Licensing status](LICENSE.md).

**Development collaboration:** early work was assisted by Claude, Gemini, Jules and GitHub Copilot; continued development with ChatGPT / OpenAI Codex brought extensive debugging, interface redesign and code/logic revision. See [Contributors and development history](CONTRIBUTORS.md).

**Start here:** [Quick start](#quick-start) · [Choose an edition](#editions-and-capability-policy) · [Build from source](#build-from-source) · [Documentation map](#documentation-map) · [Authorized development](CONTRIBUTING.md) · [Get help](SUPPORT.md) · [Report a vulnerability](SECURITY.md)

> Source review, 12 December 2026 · [main at 763d2cdd](https://github.com/obieda-hussien/OmniDev-Workspace/commit/763d2cdde7e81bea597fc614b0c19b63a5bbe8ce). This guide describes the checked-in implementation. Device behavior also depends on the installed build, signer, Android version and account. [Licensing terms](LICENSE.md) reserve the original project rights. Public source visibility does not grant redistribution rights.

## Contents

- **Getting started** · [Features](#what-omnidev-workspace-does) · [Quick start](#quick-start) · [Editions](#editions-and-capability-policy) · [Modes](#conversation-and-execution-modes) · [Providers](#model-providers-and-configuration)
- **Daily use** · [Conversations](#conversation-experience) · [History](#chat-titles-topics-and-source-filters) · [Tools and skills](#tool-and-skill-mentions) · [Profile](#profile-and-reference-photos) · [Companion](#virtual-companion) · [Follow-ups](#live-agent-follow-ups) · [Media](#images-video-music-and-attachments)
- **On the phone** · [Assistant](#on-screen-assistant) · [Voice](#hi-omni-and-local-voice) · [Device access](#device-access-and-lock-screen-behavior) · [Learned tasks](#learned-tasks-and-reusable-skills) · [Scheduling](#android-tools-and-scheduling) · [Performance](#interface-motion-and-device-performance)
- **Execution** · [Architecture](#architecture-and-request-lifecycle) · [Tool contracts](#tool-discovery-and-execution-contracts) · [Teams](#team-planning-and-concurrency) · [Repository context](#repository-context-and-developer-tools) · [Git](#local-git-and-github-access) · [Memory](#memory-history-and-local-learning)
- **Connections** · [OmniLink](#omnilink-and-connected-applications) · [Launcher](#launcher-discovery-and-home-control) · [MCP](#mcp-and-external-tools) · [Accounts and vault](#accounts-browser-and-omnivault) · [Messaging](#messaging-and-service-integrations) · [Autopilot](#autopilot-and-background-work) · [Privacy](#data-privacy-and-trust-boundaries)
- **Engineering** · [Milestones](#current-runtime-milestones) · [Bundled models](#bundled-auto-decision-models) · [Research](#product-support-knowledge-and-future-training) · [Statistics](#repository-size-and-source-statistics) · [Maintenance](#recent-maintenance) · [Build](#build-from-source) · [Validation](#testing-and-validation) · [CI](#ci-artifacts-and-signing)
- **Reference** · [Troubleshooting](#troubleshooting) · [Source map](#project-layout-and-source-navigation) · [Documentation](#documentation-map) · [Limits](#current-limits-and-development-directions) · [Contributing](#contributing-support-and-repository-maintenance) · [License](#ownership-licensing-and-acknowledgments)

## What OmniDev Workspace does

OmniDev is organized around a shared conversation and execution environment. The main workspace, floating assistant and connected-app entry points reuse application services while retaining their own session and authorization boundaries.

| Area | Current implementation | What you need |
|---|---|---|
| Conversation | Configurable text models, streaming replies, saved sessions, local titles/topics, source filters, reply context and attachments | A configured remote provider or a supported local model |
| Single-agent work | A bounded planning/tool/observation loop with runtime validation and visible activity | An edition and task scope that permit the requested tools |
| Agent teams | Coordinator planning, worker execution, shared budgets and evidence-based handoff | Independent work suitable for delegation and configured model assignments |
| Code context | Local repository indexing, symbol lookup and ranked excerpts with file/line references | A readable local project and a selected scope |
| Conversation recall | Search and paging over original locally saved messages | Existing records in the device database |
| Persistent knowledge | Knowledge snippets, execution history, episodic records and lessons | Local storage; configured model access when interpretation is required |
| Learned tasks | Reviewed, versioned recipes with local replay and decision checkpoints | User approval, reliable selectors and current tool/device permissions |
| Screen assistant | Native Android assistant panel, optional restoration bubble and shared agent runtime | Assistant role; additional access for live screen actions |
| Local voice | Custom wake phrase, few-shot acoustic enrollment, Vosk recognition and offline Android TTS | Compatible edition, microphone access and explicitly installed speech/voice assets |
| Media generation | Independently configured image, video and music jobs with persistent cards | A selected supported media provider/model and account access |
| Profile personalization | Name/background, reply style, warmth, enthusiasm, formatting, emoji and an opt-out switch | Save preferences in Settings → Your profile |
| Reference photos | A local face photo and full-body photo, preview/replace/remove, reference-aware image generation | Enable reference use and select a supported Gemini image or OpenAI GPT Image model |
| Virtual companion | Little Omni motion, expressions, local neural learning and persistent habits | Enable the companion in Settings; no remote model or extra overlay permission |
| Capability mentions | Search tools/installed skills from `@` in the editor and prioritize them for the current turn | Enabled capabilities and installed skills; existing authorization still applies |
| App interoperability | OmniLink capability discovery, receiver-enforced trust and bounded context exchange | Compatible apps, verified identity and the required local consent |
| Accounts and vault | Google service grants, browser sign-in and local secure records | Supported build, matching OAuth identity and required authentication |
| Background events | Notification rules, scheduled checks and public channel watches | Owner-approved scope, required access and Android scheduling |
| External tools | MCP clients and configured service integrations | A reachable server/account and applicable tool permissions |
| Device operations | Supported Accessibility, intents, notifications, terminal and privileged backends | Edition eligibility plus actual Android/backend authorization |

### Example workflows

**Understand a project:** select a local repository as Target Context, index it, ask where a behavior is implemented, inspect the retrieved file references and request a scoped change in Agent mode. Source retrieval reduces how much unrelated code must be sent to the model; it does not replace reading the implementation or running checks.

**Investigate several independent problems:** use Team mode when separate components can be examined independently. Read workers can run concurrently. Mutations and tools whose effects are unknown are serialized under the runtime's policy.

**Continue a task while it runs:** send a follow-up such as “Use Kotlin instead” or “Also verify the Arabic layout.” The existing task retains completed work and execution evidence while the remaining plan is revised.

**Reuse a demonstrated action:** teach or capture a task, review its selectors and expected outcomes, approve the recipe, then run it by its exact trigger or the local Run control. Fully supported recipe steps need no language-model request. Uncertain steps pause for help.

**Generate media:** enable the desired media type in Model Selection and request it from Chat, Agent or Team. The generated file belongs to the originating conversation, with an explicit job state rather than a simulated completed output.

**Ask from another app:** invoke Omni through Android's assistant gesture or a launcher question handoff. Public launcher input becomes a draft; privileged connected-app operations use a separate authenticated capability path.

## Quick start

### 1. Obtain a suitable build

Use APK artifacts from a completed [Android CI run](https://github.com/obieda-hussien/OmniDev-Workspace/actions/workflows/android-ci.yml), or [build your selected edition](#build-from-source). Check the revision, edition and signing identity before installing. CI artifacts and a published release are different distribution surfaces; this README does not promise a store listing or a continuously available packaged release.

The minimum declared Android version is **Android 7.0 / API 24**. The current compile and target SDK are **36**. Features introduced by newer Android versions remain conditional. Lite and Standard target `arm64-v8a`; native-enabled editions also include `x86_64` in the build configuration. Consult [the edition matrix](#editions-and-capability-policy) before choosing an APK.

Admin is an internal developer testing identity and is excluded from public APK artifact delivery. OEM is intended for properly provisioned system integration; sideloading an OEM APK does not grant system privileges.

### 2. Configure a text provider

Open the **Providers** screen, configure the relevant API key or supported account connection, refresh its catalog when appropriate and choose text models in **Model Selection**. Custom OpenAI-compatible servers need an explicit base URL. GitHub Copilot/Models credentials and **GitHub Agent Access** serve separate purposes.

A configured key does not prove that every listed model is accessible. Check the provider/account, selected model, quota and capability metadata if a request fails. Remote model usage is billed and governed by that provider; the application does not include an API subscription.

### 3. Start with a small task

Use Chat for an explanation. For a file or device task, select Agent and establish a concrete Target Context where applicable. Enable the tools required for the task and inspect any action preview before approval. Team is useful for independent work rather than automatically preferable for every request.

A useful initial repository question is:

```text
Inspect this project and explain its entry points. Cite the files you actually read.
Do not modify anything yet.
```

After reviewing the evidence, request a specific change and the relevant verification. Avoid interpreting a fluent answer or a green tool-discovery result as proof that a mutation succeeded.

### 4. Enable optional capabilities deliberately

| Goal | Setup surface | First check |
|---|---|---|
| Generate images/video/music | Settings → Model Selection → Media generation | The individual type is enabled and its selected account/model is usable |
| Use Omni over another app | AI Settings → Omni on your screen | Omni is selected as the default Android digital assistant |
| Read/control the visible UI | Device access | Supported edition and connected Accessibility service |
| Use a restoration bubble | Screen-assistant/device access settings | Overlay access and successful bubble attachment |
| Use a local wake phrase | Voice activation | Enrollment completes, microphone access is present and listening is explicitly started |
| Speak and hear local commands | Voice activation | A local recognition model and offline Android TTS voice are installed |
| Replay a learned task | Settings → Agent Skills → Learned tasks | Recipe reviewed, approved and enabled |
| Access GitHub repositories | Integrations & Linked Accounts → GitHub Agent Access | Separate repository credentials and the intended read/write mode |
| Connect an Omni app | OmniLink integration/settings | Compatible app, verified signer and receiver consent |
| Receive Telegram requests | Telegram integration | A paired private owner chat and foreground listener |
| Run a local WhatsApp bridge | WhatsApp Bridge integration | Same-phone loopback bridge, bearer key and linked own-account chat |

The exact wording of navigation labels may evolve. The linked feature guides explain prerequisites and implementation boundaries in greater detail.

## Editions and capability policy

[Gradle settings](settings.gradle.kts) include five modules by default. The five editions are product flavors within `:app`. The other modules are the JVM experiment `:neural-core`, the notification test app `:whatsapp-stand-in`, the AIDL library `:oem-system-contract` and the separate broker `:oem-system`. The optional `:neural-android` test APK requires `-PincludeNeuralAndroidTests=true`.

| Flavor | Display name | Application ID | Intended use |
|---|---|---|---|
| `lite` | OmniDev Lite | `com.omnidev.workspace` | Reduced device access, conversation, retrieval and supported knowledge/media tools |
| `norm` | OmniDev Standard | `com.omnidev.workspace.norm` | Ordinary device assistance with Accessibility and terminal tooling |
| `pro` | OmniDev Pro | `com.omnidev.workspace.pro` | Privileged tooling, local inference and advanced authorized workflows |
| `oem` | OmniDev OEM | `com.omnidev.workspace.oem` | Provisioned OEM/system integration |
| `admin` | OmniDev Admin | `com.omnidev.workspace.admin` | Internal broad-capability developer testing |

Separate application IDs mean separate installations and app data. Installing another edition does not automatically transfer conversations, credentials or learned recipes. In particular, older Admin builds using the base package are not silently migrated into `.admin`.

### Compile-time capability flags

This table reflects `app/build.gradle.kts` and the `TierPolicy` contract. A **Yes** enables the application path; it does not supply the corresponding Android permission, root session, backend, entitlement or connected-app grant.

| Capability | Lite | Standard | Pro | OEM | Admin |
|---|---|---|---|---|---|
| Agent execution | No | Yes | Yes | Yes | Yes |
| Team execution | No | No | Yes | Yes | Yes |
| Root backend eligibility | No | No | Yes | No | Yes |
| Shizuku backend eligibility | No | No | Yes | No | Yes |
| Accessibility eligibility | No | Yes | Yes | No | Yes |
| Deep-security tooling flag | No | No | Yes | No | Yes |
| Device-admin wipe flag | No | No | Yes | No | Yes |
| Local llama.cpp inference | Yes | No | Yes | Yes | Yes |
| System-integration flag | No | No | No | Yes | Yes |
| Automatic application confirmation by default | No | No | No | No | No |
| Continuous local wake/enrollment | Yes | Yes | Yes | Yes | Yes |
| Configured native ABI set | arm64 | arm64 | arm64 + x86_64 | arm64 + x86_64 | arm64 + x86_64 |

Tools are additionally filtered by `TierToolGate`, chat capability preferences, assistant policy and backend checks. A family appearing in this table is not an exhaustive per-tool availability list. For example, a tool catalog can expose a definition while its own backend still refuses a disallowed or unsupported operation.

Lite uses an explicit tool allowlist. Standard removes the Pro-only tool group. OEM excludes Shizuku-dependent operations and relies on properly provisioned system paths. Calls are checked again at dispatch; hiding a tool in the UI is not the only boundary.

All five Gradle flavors set `AUTO_APPROVE_CONFIRMATIONS=false`, including Admin. The system integration flag still requires a provisioned broker and matching authorization. [Scoped automatic approvals](docs/SCOPED_AUTOMATIC_APPROVALS.md) have their own review, resource and expiry checks.

Shared flavor sources include `liteNorm/`, `proOem/` and `proOemAdmin/`; manifests can remove or override components for individual editions. Shizuku dependencies and implementations are restricted to Pro/Admin; JGit and the Agent pipeline are excluded from Lite. Unused CameraX, ML Kit, Retrofit and Window SDKs are removed from all flavors. CI verifies the resolved Lite runtime dependency graph, including transitive dependencies. See [runtime stability and assistant permissions](docs/RUNTIME_STABILITY.md).

## Conversation and execution modes

Lite exposes Chat without Agent/Team execution; Standard adds Agent, while Pro/OEM/Admin also enable Team. The UI can refer to a coordinated team as **Team**; the corresponding internal execution mode is `SWARM`.

| Mode | Behavior | Suitable requests |
|---|---|---|
| `AUTO` | Classifies the request and chooses an execution route under switching policy | Mixed workloads where a preliminary routing choice is useful |
| `CHAT` | Direct conversational completion, with explicitly supported and permitted auxiliary paths | Questions, explanations and ordinary discussion |
| `AGENT` | One agent performs a bounded sequence of tool proposals and observations | Interdependent tasks, repository changes and supported device operations |
| `SWARM` / Team | A coordinator distributes a plan and combines worker evidence | Several independent components or investigations |

Chat is not the full agent loop, but it can use supported web/media paths when enabled. An Agent run is not guaranteed to call a tool on every iteration. Team adds planning and coordination overhead; more workers do not automatically improve a task that is fundamentally sequential.

### Adaptive routing and local outcome learning

`IntentClassifier` extracts execution, modification, verification, breadth, parallelism and domain signals. `AdaptiveModeRouter` considers these signals together with run state and practical team structure. `ModeSwitchPermissionStore` separates a recommendation from permission to switch. Explicit user selection remains important.

`ModeDecisionModel` is a small local model with twelve numeric features and bounded incremental updates. `ModeOutcomeLearner` records outcomes and available latency, repetition and token evidence in local preferences. The stored decision history is not a raw prompt archive. Outcome learning influences recommendations within defined bounds rather than changing the permissions of a task.

An infrastructure failure, denied access or a task requiring user input is not resolved simply by adding more agents. Sparse samples and unverified success reports are weak training evidence. This mechanism is local outcome-guided adaptation, not chat-model fine-tuning or a benchmarked guarantee of the best mode.

See [Decision engine](DECISION_ENGINE.md) for feature signals, safeguards, learning boundaries and evaluation considerations.

## Model providers and configuration

### Automatic model selection

Choose a model independently for Chat, Agent, Team coordinator or Team worker. **Auto · Free only** considers explicitly free catalog entries and eligible loaded local models. Gemini free-tier selection requires an explicit unbilled-project declaration. Unknown pricing alone is insufficient. **Free first, paid fallback** can incur charges and send context to another configured provider.

The router checks role and input capabilities and excludes the legacy GitHub Models entry. It can retain a model for a conversation or worker scope. Recovery is limited after streaming starts or tool history exists. See [routing and fallback rules](docs/AUTO_MODEL_ROUTING.md).

### Text-completion paths

`CompletionService` implements an Anthropic-specific message path, OpenAI-compatible completion paths, streaming handling and local execution routing. The code contains provider configurations for OpenAI, Anthropic, Gemini, xAI, DeepSeek, Mistral, Groq, Cerebras, Cohere, Together, Fireworks, Perplexity, NVIDIA, MiniMax, Vercel AI Gateway, Hugging Face, GitHub Copilot, OpenRouter, ZenMux, Z.AI and a custom OpenAI-compatible endpoint, plus Local Edge.

These are implemented adapter/configuration entries, not a promise of identical features or current account availability across every provider. Catalog IDs, account permissions, native tool support, vision support, reasoning controls and billing can differ. The selected provider's actual response and capability metadata govern a request.

| Configuration | Purpose | Practical distinction |
|---|---|---|
| Provider connection | Store an API key or supported account identity | A saved credential is separate from a successful authenticated request |
| Model catalog | Enumerate built-in or provider-returned model entries | An entry is not proof of entitlement or quota |
| Text-model assignment | Choose conversation, agent and team-role models | Team configuration can add planner/worker costs |
| Custom endpoint | Point an OpenAI-compatible provider at a configured base URL | Server compatibility and data handling remain the server operator's responsibility |
| Media-model assignment | Choose independent image/video/music providers | Text/vision input support does not establish generation support |
| Local Edge | Use the native local inference path in eligible editions | Requires a real native build, a usable model file and adequate memory |

See the [October 2026 on-device voice research and experiment plan](docs/VOICE_RESEARCH_2026_10.md) for current ASR, custom wake and TTS evidence. The proposed new backends have not been integrated or measured on the target phone.

### Local inference

The application integrates C++/JNI with a configured `llama.cpp` source checkout. Standard disables the native inference build path. Lite, Pro, OEM and Admin enable local SLM eligibility and native ABIs, but still need a valid model and a successfully built native implementation.

The Gradle setup attempts to initialize the submodule before a native build. When the source tree is not populated, CMake downloads the pinned llama.cpp release (tag `b8233`) instead and the build fails if that is impossible; there is no stub fallback. A loaded native library or an enabled flag is still not proof that on-device inference works on a given device. This snapshot has a `.gitmodules` declaration but no tracked gitlink at `app/src/main/cpp/llama.cpp`; recursive cloning alone does not establish a pinned native checkout. Provision the required sources for a real native build, and check the produced APK and runtime.

Local inference performance depends on model size, quantization, context length, ABI, CPU and available memory. This repository does not publish verified latency, memory or quality numbers for every model/device combination. Local inference and local voice are independent features: installing a Vosk speech model does not install a chat model.

### Cost and credentials

The application records token/cost evidence when available and exposes analytics. Providers may omit usage metadata, use different accounting, or continue billing an accepted request after local cancellation. Estimates should be distinguished from a provider invoice.

GitHub Copilot/Models access is for model completion; GitHub Agent Access is for repository operations. A provider API key is not a repository permission, and a repository token is not automatically a model subscription. Changing an application preference does not enlarge a credential's service-side authorization.

For a storage-focused description, read [Privacy](PRIVACY.md). Provider API keys currently use a dedicated app-private Preferences DataStore; this is **not** a blanket claim that every credential store is Keystore-encrypted.

## Conversation experience

### Saved sessions and evidence

Conversations and messages are persisted in the local Room database. Sessions can carry source context for in-app, connected-app and messaging workflows. Message references and original text support later retrieval; a saved assistant assertion is still an assertion that should be checked against current tool or repository state.

The main chat and floating assistant use separate controllers backed by shared repositories. Starting a floating conversation does not overwrite the main chat's next-message draft. A fresh assistant invocation starts a new conversation, while minimization and activity-result handoffs preserve the current invocation.

### Editing and regeneration

Use **Edit last message → Save & regenerate** for the latest user turn, or **Regenerate last response** for the latest answer. The replacement applies within the same saved conversation across Chat, Agent, Team and the assistant.

- The current selected mode and Target Context govern the replacement execution.
- Attachments and reply context belonging to the edited turn are retained.
- The prior turn's responses, console activity and media outputs are replaced together.
- A draft prepared for the next request is retained.
- Editing is disabled while an execution or file import is active; cancelling the edit leaves the stored turn unchanged.
- Failed generation remains an explicit failure rather than an indefinitely active replacement.

Turn replacement updates the database transactionally. Late media from a superseded turn revision cannot overwrite the replacement, while unrelated earlier media jobs keep their own identity. Regeneration launches a new execution; completed file/device/service side effects do not automatically roll back and can occur again if requested again.

### Continuous Chat and history

All flavors remove application-imposed Chat token, tool-call and round ceilings. Long loaded history is compacted off Main while original saved messages remain available. A provider response stopped by `length`/`max_tokens` can continue in the same answer; Stop and repeated-output protection still apply. Provider quotas, context windows, timeouts and physical device memory remain constraints. Agent and Team retain their own execution policies. See [Long Chat turns](docs/RUNTIME_STABILITY.md#long-chat-turns).

### Reading long replies

The chat follows the latest content while the user remains at the bottom. Dragging into history pauses automatic following; the jump-to-latest control resumes it. The composer accounts for keyboard insets, and saved console panels can be reopened with historical messages.

Markdown, code rendering and reply lookup reuse work when their inputs have not changed. Streaming still changes text and therefore still requires rendering updates. Very large messages should be profiled on real devices rather than assumed to be free because caching exists.

## Chat titles, topics and source filters

New in-app conversations start with a short extractive title. A fitted local classifier (5,368 coefficients) can refine an underspecified first request using its first finalized reply in Chat, Agent or Team. It reads up to 24,000 UTF-16 units of the opening reply and supports ten localized title topics, including Room migrations, Compose state, APK signing, Android battery drain and Wi-Fi connections. An explicit conclusion or diagnosis in the reply takes priority over examples earlier in the reply. It keeps the extractive title for other topics and uncertain predictions. Only newly marked completed replies participate. A separate local topic classifier weighs up to twelve user messages (first three and latest nine, 3,072 UTF-16 units each) and gives recent evidence more weight. Uncertain classifications fall back to the word-based rules. Service tags still use user inputs and verified conversation origin. No user conversations are collected for training. Greetings can keep a generic title until a substantive request arrives. Common token assignments, bearer values, URLs and contact identifiers are removed from automatic titles; this is not a universal secret detector.

Open **conversation history → Topics** to filter Development, Device, Research, Omni help, Messaging, Connected apps, Writing, Personal, General or Uncategorized. Use **Apps mentioned** for WhatsApp, Telegram, Discord, GitHub, Slack, Gmail, Notion, MCP, OmniLink, AndroidIDE and connected-app tags. Search matches saved titles, topics, source labels and mentioned-app aliases, including Arabic normalization.

**Sources** remains an independent filter for the stored entry channel: App, Telegram, Discord, WhatsApp bridge or Connected apps. A conversation about WhatsApp inside App remains App-originated. A label never enables a service, grants a permission or authorizes external sending. Source, topic, mentioned-app and search filters can be combined.

A conversation row's **Category** action sets a persistent manual label or returns to Automatic. **Rename** protects the chosen title from automatic updates. Existing/provided and external contact titles are retained; **Use local suggested title** lets the user explicitly adopt a generated suggestion. Opening history backfills older labels in cancellable batches of 20 sessions, using at most twelve bounded USER inputs per session. Assistant/tool output does not categorize chats. Deletion cascades to the derived metadata, while existing transcripts, pins, source identity and agent evidence remain intact.

The migration to schema 21 added one `chat_history_metadata` table without replacing session/message rows. Label generation, manual overrides and status-title updates use short local transactions; no provider or tool runs in those transactions. Editing a user message invalidates its labels, and interrupted updates can be reconstructed from saved user rows. Heavier future learned inference must run outside transactions with revision checks. See [implementation and validation](docs/CHAT_HISTORY_METADATA.md).

## Tool and skill mentions

Type `@` in the message editor and select tools or installed skills from the searchable suggestions. A message can combine up to 12 tools and 4 skills, with removable selection chips:

```text
@tool:github_manager @skill:omnidev-quality-gate Review the failed build.
```

Mentions load the selected schemas/guidance early and prioritize them for that turn. **They are priority hints:** the model can discover supporting tools when the task needs them. Disabled tools, edition policy and approval requirements still apply. Chat keeps its existing web/media tool boundary. Selection survives history, editing and regeneration; the next message has its own selection. The main chat and floating assistant share the composer. See [Tool and skill mentions](docs/chat-mentions.md).

## Profile and reference photos

Settings → **Your profile** saves your nickname, background/custom preferences and reply style. Choose Default, Friendly, Professional, Direct or Detailed, then tune warmth, enthusiasm, headings/lists and emoji. **Personalize replies** controls whether these saved fields enter new Chat, Agent and Team prompts. Save changes applies these text settings; turning personalization off retains your saved values. It does not clear conversation history or existing memories.

Add a clear front-facing **Face photo** and a **Full-body photo** with your head and feet visible. Each slot supports a preview, replacement and removal; changes to photos save immediately. The app creates a bounded, orientation-correct JPEG with the original metadata removed in private, backup-excluded storage. It uses the system picker and does not require a new permission to scan your gallery.

**Use for images of me** starts off. Enable it, select a supported image model in Model Selection, and request your likeness, for example “Create a professional portrait of me using my reference photos” or “Make a full-body image of me in a new outfit.” The media tool includes the selected face/body files only for reference-enabled requests. Gemini receives image parts; OpenAI GPT Image uses image editing with multipart inputs. Ordinary text prompts contain no reference photo bytes or paths. This is appearance conditioning, not face recognition or training a personal model; likeness depends on the provider.

Reference generation currently supports **images with Gemini image and OpenAI GPT Image**. Video, music, xAI and OpenRouter reference requests return a clear unsupported message without silently dropping references or switching providers. Consent and file selection are rechecked before submission: disabling use, removing or replacing a photo blocks queued jobs with the old selection. An upload already sent to a provider cannot be recalled by removing the local photo. See [Profile personalization and reference photos](docs/PROFILE_PERSONALIZATION.md).

### Extended personalization controls

Your profile includes occupation, custom response instructions, quick answers, local suggested prompts, Markdown/plain-text replies, saved-memory use and independent automatic chat-history recall. Behavior controls apply to the shared chat/screen-assistant transcript; profile instructions reach Chat, Agent and Team. Memory opt-out blocks canonical fact tools and legacy vector aliases without deleting saved entries or disabling explicitly selected skills. Memory summary and management provides category counts, preference excerpts and source editing/deletion. See [Profile personalization](docs/PROFILE_PERSONALIZATION.md).

## Virtual companion

**Little Omni** is the lilac native companion shared by the main chat and floating assistant. It hops between safe composer/message/console surfaces, follows the caret and touches with its eyes, reacts to run events, and supports petting, dragging, flinging, temporary hiding and rescue before departure. Layout accounts for physical RTL/LTR coordinates, small windows, lifecycle and reduced motion.

Its local learning combines two small trainable neural networks inspired by EE-Net, bounded experience replay, contextual priors, novelty and decaying moods. Explicit More/Less feedback and gentle placement teach habits; ordinary taps and missing feedback are not reward labels. Weights, familiarity and learned preferences persist across chats and app restarts in backup-excluded storage. Settings control visibility, roaming, learning, moods, personality and resting corner; reset clears learned memory. It does not call a remote model, read conversation text or claim consciousness. See [Virtual companion](docs/virtual-companion.md) for the implementation, artwork and validation scope.

## Live agent follow-ups

A running Agent, Team or floating-assistant task accepts text corrections through **Send follow-up**. **Stop** remains a separate cancellation control.

```text
Use the existing settings design.
Also test portrait and landscape with the phone language set to Arabic.
Keep the database schema unchanged.
```

The follow-up joins the current task and is saved as another user message. Received/applied indicators describe its progress. Ordered updates retain the original objective; a later correction overrides an earlier conflicting requirement.

At the runtime boundary, a follow-up interrupts model generation and retry waits. Actions from an obsolete revision that have not started are skipped. Already-running tools settle under their existing timeouts; the application cannot promise to undo an external operation already accepted by a backend.

Team workers share the revised instruction generation. The coordinator waits for the previous wave, retains completed-task and public tool evidence, then replans remaining work within the same logical budget. Private reasoning and partial model drafts are not carried as verified execution evidence.

Current follow-ups are text-only, with per-message and per-run bounds. Remove pending attachments before sending a live correction. Local learned routines retain their own pause/resume boundary; a correction during routine execution requests a pause between steps before model continuation.

See [Live agent steering](docs/LIVE_AGENT_STEERING.md) for revision sealing, persistence order, concurrency barriers and limits.

## Images, video, music and attachments

### Configure each generation type separately

Open **Settings → Model Selection → Media generation**. Image, video and music/song generation each start **Off**. A type must be explicitly configured and enabled before its tool/worker can generate output.

| Type | Implemented generation families in the current source | Controls and qualifications |
|---|---|---|
| Image | Gemini, OpenAI, xAI and OpenRouter models declaring image output | Supported aspect ratio, resolution, quality, format and provider-specific output options |
| Video | Gemini Veo and xAI Grok Imagine | Supported duration/resolution/aspect ratio; audio where supported |
| Music/song | Gemini Lyria and the MiniMax music account path | Vocals/instrumental, lyrics, language, style and supported format; timing/tempo can be prompt guidance |

The detailed feature guide records the currently implemented model families and contracts. Catalog suggestions do not guarantee provider access, and the application does not claim every model accepting image/video input can create images/video. Provider availability and billing must be checked for the actual configured account.

Each media type stores defaults, creative direction, content to avoid, permitted chat overrides, readiness announcement preferences and optional device saving. Jobs snapshot settings at creation; later configuration changes affect new jobs. The agent cannot silently enable a disabled type or switch to another selected account.

Disabling a type cancels pending local jobs for that type. Removing a provider key does not authorize fallback to another provider. A remote job already accepted by a service can still consume quota after local cancellation.

### Persistent job lifecycle

```mermaid
stateDiagram-v2
    [*] --> Queued
    Queued --> Generating: Worker claims request
    Queued --> Failed: Queue expires
    Generating --> Waiting: Remote operation accepted
    Waiting --> Downloading: Output available
    Generating --> Downloading: Immediate output
    Downloading --> Completed: File committed
    Generating --> Failed: Request fails
    Waiting --> Failed: Polling cannot continue
    Downloading --> Failed: Transfer fails
    Queued --> Cancelled
    Generating --> Cancelled
    Waiting --> Cancelled
    Downloading --> Cancelled
    Completed --> [*]
    Cancelled --> [*]
    Failed --> [*]
```

A persistent job and its conversation card are created together with a usable request identity. WorkManager submits, polls where applicable, downloads within bounds and commits a complete file before the card becomes playable. A readiness or terminal-failure message is inserted once into the originating conversation. Deleted conversations are not recreated by late delivery.

Provider operation IDs are persisted for supported video jobs so status checks can resume without a second creation request. **Check existing job** checks a known remote operation. It is different from submitting a new billable request.

Unexpected exceptions, access/quota problems, invalid responses, worker interruption, missing files and stale scheduling are represented by curated terminal or recoverable job states. Raw provider response bodies and arbitrary exception strings are not presented as user diagnostics.

Interactive scheduling uses expedited work with a quota fallback. A visible request that has remained unstarted for more than five minutes can enter `QUEUE_TIMEOUT`; **Start now** restarts the local queued request under its retained identity. Requests with an uncertain already-submitted outcome are not automatically recreated through that action.

### Live presentation and playback

Active cards use type-specific decorative motion: image sheets, a moving video film strip, or a music equalizer and rings. The animation communicates activity; it is not generated preview content or an invented percentage. Reduced-motion settings freeze the scene, and compact devices use fewer primitives and a lower animation rate. Frame updates stop with the foreground lifecycle.

Cards appear beneath the current or saved run console. Images use sampled previews and a full-screen zoom/pan viewer. Videos open with explicit platform playback controls and visible codec errors. Audio supports play/pause, seeking, duration and stop, with a shared playback owner preventing overlapping chat audio.

### Import, save and share

Imported attachment files are copied into app storage so a temporary picker grant does not become the sole long-term file reference. A stored or previewable video does not establish that the selected text model can understand it. Model-bound image payloads are limited independently from file storage and display.

Supported readable file references include shared storage and the app's designated media/assistant attachment directories. Private credential data is excluded from automatic rendering/export. Public HTTPS media retrieval has bounded sizes and redirects, private-network checks and separate credential-free download handling.

On Android 10 and later, device saving uses pending MediaStore entries that are published only after a complete copy. Older Android uses a document picker. Sharing uses scoped FileProvider paths and temporary read grants. Optional generated-file saving targets Pictures/Omni, Movies/Omni and Music/Omni; a save failure preserves the conversation file for manual retry.

Read [Chat media and unlock recovery](docs/CHAT_MEDIA_AND_UNLOCK_RECOVERY.md) for provider controls, recovery semantics, output delivery and device acceptance checks.

## On-screen assistant

### Invocation and sessions

Select Omni as Android's default digital assistant and invoke the supported Home/assistant gesture. The native `VoiceInteractionSession` hosts a floating card above the current application. A supported optional bubble can minimize and restore the current session when overlay access is available.

The assistant shares the conversation renderer and agent execution stack, while using an app-private default file scope and assistant-specific policy. It receives a current access snapshot so missing prerequisites can be surfaced without guessing.

| Interaction | Behavior |
|---|---|
| New Home/assistant invocation | Start a new assistant conversation |
| Minimize to bubble and restore | Continue the same assistant invocation |
| File, voice or permission activity handoff | Retain session state and reject results belonging to an older invocation |
| Open a setup page | Preserve the running session while Android handles the user action |
| Submit a live correction | Continue the active task through the same steering path |
| Close explicitly | Cancel/close the current interaction under its normal lifecycle |

### Screen context and action approval

Screenshots, selected images, files and semantic Accessibility observations can provide evidence. They do not grant authority to perform unrelated actions. Android or another application's protected-window policy can prevent captures or hide overlays.

The action guard combines the current request, edition policy, tool settings, visible window state and action approval. Lite provides attached-context assistance and the optional restoration bubble without Accessibility or live UI control. Standard allows ordinary Accessibility assistance; Pro adds permitted privileged backends. Admin uses its existing audited automatic application gates; OEM uses its typed, signed system broker with approval checks when the underlying capability is actually available.

The native assistant window is service-hosted. Attachment choices and action confirmation therefore render in its existing panel, avoiding assumptions about an Activity dialog token. A proposed file patch can expose its diff before approval. A successful request to start a bubble service does not itself prove that a bubble attached; execution waits for the attachment acknowledgment and checks the visible restoration path.

### Assistant lifecycle boundaries

The assistant looks through its own window to observe the target application rather than treating its own composer as the target. Activity-result bridges carry the current conversation generation. Missing handlers, rejected windows and failed bubble startup produce actionable results instead of silently authorizing actions.

Normal assistant conversation captures and private credential entry have different visibility rules. While locked, the private panel does not expose prior messages, attachments or console history. See [Screen assistant](docs/SCREEN_ASSISTANT.md) and [Floating assistant design](docs/floating-assistant-design.md).

## Hi Omni and local voice

### Enrollment and listening

Available in Lite, Standard, Pro, OEM and Admin. Wake listening is opt-in and requires microphone permission and selecting Omni as the default assistant. Lite includes local wake/enrollment and local voice but excludes private credential entry and Accessibility.

1. Open **Voice activation** under the screen-assistant settings.
2. Select Omni as the Android digital assistant and grant microphone access. Enable notification visibility for listening controls.
3. Keep **Hi Omni** or save a short custom phrase.
4. Record five positive examples of that phrase and two different short negative phrases.
5. Complete a fresh held-out validation recording. A successful flow ends at **Wake phrase ready**.
6. Start listening explicitly from the foreground settings page. Stop through settings or the persistent notification.
7. If wanted, enable local voice conversation, install the recognition language model and select an installed offline Android TTS voice.

Contrast recordings are not additional wake tests; they must differ from the selected phrase. Separation errors identify a recording to replace while retaining other examples. Bounded validation failures pause with explicit retry/retraining choices rather than demanding endless recordings. A saved profile remains available during retraining until its replacement passes.

Changing the phrase stops listening and replaces its acoustic profile. **Test saved wake phrase** evaluates a fresh sample without launching a conversation or retaining raw audio. Android permission grants alone neither enroll the phrase nor start listening.

### What the wake engine learns

The wake engine uses local 16 kHz mono PCM capture, energy-based segmentation, MFCC/delta features and bounded time-warp template matching. Five positives and two contrasts calibrate phrase separation; a separate coarse acoustic voice profile can influence matching. The validation sample is excluded from training.

It is an experimental few-shot acoustic classifier. It does not fine-tune a large speech model, verify that the recording literally contains the typed words, or supply a secure voice biometric. Similar voices, recordings, changed microphone distance and noise can produce failures or false matches. No measured false-accept rate or battery claim is published here.

Profiles are versioned, bounded and encrypted with device-local AndroidKeyStore keys under credential-encrypted `noBackupFilesDir`. Enrollment is user-operated on an unlocked protected Activity. Raw wake recordings stay transient and are cleared after extraction/cancellation. The agent has no tool to export a profile or silently enroll/start listening.

### Recognition and speech output

Command and private credential recognition use **Vosk** with direct `AudioRecord` PCM. The local path does not invoke Google's recognizer startup tones. Offline Android TTS voices speak prompts and responses; a missing or network-only voice is not silently accepted as offline output.

Recognition and speech alternate rather than recording over the assistant's own response. Wake capture pauses while a conversation is active and around calls, playback, consent changes and cooldowns. Ordinary unlocked dictation can still use a separately selected system voice input picker.

| Recognition model configured by the application | Language | Resource considerations |
|---|---|---|
| `vosk-model-small-en-us-0.15` | English | Approximately 40 MB download / 71 MB installed; preferable for constrained RAM |
| `vosk-model-ar-mgb2-0.4` | Arabic | Approximately 318 MB download / 665 MiB installed; substantially heavier |

These are source-configured downloads, not weights bundled into the repository or APK. Downloading is explicit, HTTPS-only, size-bounded and SHA-256 verified. Each language has a separate durable install. Staged replacement and resumable transfer preserve the prior valid installation. Arabic dialect and spelling quality still require device-specific evaluation.

### Android lifecycle

Listening uses a microphone foreground service with visible Stop controls. It is non-sticky: a reboot, force-stop or terminated service does not trigger a hidden automatic restart. Start it again from settings after unlock. Continuous software listening consumes battery and is not a hardware DSP hotword implementation.

Microphone privacy switches, while-in-use restrictions, assistant-role changes and OEM battery management can block capture or invocation. A native assistant invocation is preferred; a detected-phrase notification offers the supported fallback when the service is unavailable.

The chosen chat model remains separate from recognition. An ordinary spoken request can reach a remote completion provider after unlock if that is the selected model; “local voice” does not mean the entire assistant request is always offline.

See [Hi Omni local wake](docs/HI_OMNI_LOCAL_WAKE.md) for enrollment algorithms, model integrity checks, exact lifecycle limits and physical-device verification.

## Device access and lock-screen behavior

### Device access center

The access center discovers declarations in the installed merged manifest, reads actual grant state and exposes ordinary permissions, special access and available execution backends. Its bulk setup route coordinates applicable requests rather than assuming a fixed number of permissions can be granted on every Android device.

| Access class | Typical setup | Why it is separate |
|---|---|---|
| Runtime permission | Foreground Android permission dialog | Depends on OS version, declaration and current grant state |
| Special app access | Dedicated Android settings page | Overlay, all-files, notification, DND or similar access is not a normal permission batch |
| Accessibility | User enables the exact service | Required for eligible semantic UI operations |
| Input method | User selects/enables the application input path | An app cannot treat registration as activation |
| Shizuku | Running Shizuku and approved application access | Shell-identity backend, independent from root |
| Root | Available and authorized `su` backend | Root is not obtained by selecting Pro/Admin |
| System entitlement | Correct provisioning/signing/installation | An OEM package name does not create platform authority |
| Device/Profile Owner | Android-managed provisioning | Device administrator and owner roles have different privileges |
| Sensitive lock-screen scope | Explanation plus Android identity confirmation | Separately authenticated consent, disabled by default |

`PermissionRequestPlan` handles version-aware batching and background prerequisites. `DeviceAccessCatalog` examines installed components and service matches. Allowlisted own-app AppOps and privileged grants are read back after changes; an attempted command is not evidence that a grant succeeded.

A large manifest includes optional, privileged and API-specific declarations. Their presence does not establish implemented data collection or permit Android to grant signature permissions to an ordinary app. For example, the access center does not itself implement a Health Connect record reader or companion-device pairing merely because related access can be described.

### Separate lock-screen scopes

Lock-screen/sensitive scopes start disabled. Enable them through Device access with local explanation and Android identity confirmation. Revocation takes effect immediately; revoking all also deletes the locally saved PIN.

| Scope | Supported purpose | Important boundary |
|---|---|---|
| Wake the screen | Ask Android to turn on the display and verify interactive state | Display wake does not authenticate the user |
| Request Android unlock | Present native authentication and verify keyguard state | Android remains the credential authority |
| Assistant on lock screen | Show the private native/translucent assistant host | Existing conversation content stays hidden |
| Inspect lock screen | Observe permitted semantic controls | Raw dumps, screenshots and general credential readers are blocked while locked |
| Operate sensitive Settings | Supported observations/interactions with Android Settings | Protected-window and credential restrictions remain |
| Use a saved local PIN | Admin-only encrypted local vault and explicitly selected permit | Supported genuine SystemUI PIN controls; no guessing or arbitrary shell input |
| Enter spoken code locally | Offline PIN, spelled password or numbered pattern with explicit confirmation | One supported native submission; no transcript or cloud credential fallback |

### Unlock routing and authorization duration

`device_admin(action=request_unlock)` chooses one authentication route: an authorized saved PIN, a configured private voice session, private local code entry where permitted, or Android's native prompt. A failed selected credential attempt does not cascade into another credential attempt.

The saved-PIN vault supports a **15-minute one-shot permit** or **remembered authorization until revoked**. Failed or interrupted remembered input pauses further attempts until the user resumes authorization. Remembered authorization is tied to the installation and device-local encrypted storage; removing the PIN, clearing app data or uninstalling revokes that local state.

Private voice/local entry keeps codes out of chat, model arguments, tool output, clipboard and learned tasks. A spoken PIN is not voice biometric authentication; anyone hearing or replaying it can possess the credential. Unsupported keypads or low-confidence recognition require user handoff. Android's actual unlocked state establishes success, even when native callbacks arrive in a different order.

### Screen wake and platform limits

With the relevant consent, a lock-screen assistant/authentication session holds the display for up to **120 seconds** using a monotonic lease. Host changes and recreation preserve the original deadline. Explicit screen-off, unlock, close or revoked grants release it.

Root, Shizuku, Device Admin and a matching application signer do not invent a missing lock credential. First unlock after reboot is controlled by Android; credential-encrypted application data is unavailable beforehand. Protected system pages can hide overlays, and OEM keypads can differ from supported native controls. Physical keyguard testing is still required for the intended phone.

Read [Device access](DEVICE_ACCESS.md), [Device lock access](docs/DEVICE_LOCK_ACCESS.md) and [Private unlock recovery](docs/CHAT_MEDIA_AND_UNLOCK_RECOVERY.md).

## Learned tasks and reusable skills

### Three distinct mechanisms

| Mechanism | What it stores | Model use |
|---|---|---|
| Prompt skill / `SKILL.md` | Guidance for a model's task behavior | Usually interpreted by a model |
| Task manager/todo item | A tracked task description/state | Not itself an executable recipe |
| Learned task | Reviewed, versioned actions/selectors and decision checkpoints | Local replay needs no model; interpretation/help can use a model |

Learning compiles a reusable recipe rather than changing model weights. Old process-local coordinate macros are different from durable learned tasks.

### Teach, review and approve

When `remember_fact` receives an agent skill, it stages a validated draft. Review the exact draft in **Settings → Agent skills** before enabling it. Chat access is a separate choice.

Open **Settings → Agent Skills → Learned tasks**. Drafts can originate from completed agent activity, a live demonstration or sampled video evidence. Agent capture can be disabled. New drafts do not enable themselves; a final assistant answer is not sufficient proof that every captured step succeeded.

Live teaching records semantic UI identities in the target application, with explicit notification/assistant controls to save, discard or insert a decision. Captured editable content becomes a runtime parameter. Credential, OTP and payment-like fields require user handoff rather than copying private values into a recipe.

Video import samples eight frames from a clip of up to five minutes. Local import, editing and sampling do not call a model. **Interpret samples with Omni** explicitly sends selected samples to the chosen vision-capable model and can incur usage. Video pixels alone do not prove every intermediate action or stable view ID, so imported steps begin as decision checkpoints.

Review allows editing trigger phrases, action kinds, target package, text/accessibility label/view ID, runtime inputs and expected-result identity. Approve and enable only after the recipe describes what should actually happen.

### Exact triggers and local replay

A trigger such as `Search for {{query}}` can bind a variable, provided the recipe's input step uses the same parameter. Ambiguous or unmatched wording goes through ordinary routing rather than selecting a guessed recipe.

The local fast path runs before provider resolution, API-key loading, memory retrieval and prompt compilation. Explicit local Run also bypasses the completion provider. **A fully local approved replay makes zero language-model requests and uses zero model tokens.** Tool/backend network traffic and external service usage can still occur; this is not a promise that every operation is offline or free.

Every action freshly resolves package-scoped selectors. Multiple matches are ambiguous; transient node IDs and raw coordinates are not durable targets. A moved semantic control can remain addressable, while inaccessible canvas UI or an application redesign can invalidate the recipe.

Supported replay includes conservative semantic actions/observations, app launch and explicitly pinned OmniLink capabilities. Arbitrary scripts, destructive app management, browser mutations and unsupported tools remain decisions. Current edition, device permission and connected-app grants are checked again during replay.

### Pause, verify and resume

A checkpoint is saved before a mutation. Process interruption restores unfinished work as paused; uncertain effects are not blindly repeated. Parameter values remain transient and must be re-entered after process restart. Recipe revision changes invalidate old cursors.

Missing/ambiguous targets, unknown outcomes and failed steps preserve a checkpoint. **Help with step / Ask Omni** supplies that cursor and current instructions so the model can inspect state instead of restarting the entire task. Expected results must be observed before agent-assisted progression; explicit user takeover is a separate reviewed action.

Only one local runner controls the screen at a time. Recipe deletion removes related checkpoints/video evidence. A demonstration not yet saved remains process-local and must be repeated if interrupted.

See [Learned tasks](docs/LEARNED_TASKS.md) and the `data/routines/` implementation for storage, matching, replay boundaries and teaching controls.

## Architecture and request lifecycle

### Current application structure

```mermaid
flowchart TD
    UI["Compose surfaces and ChatViewModel"] --> Runtime["WorkspaceChatRuntime"]
    Runtime --> Route["Mode selection and context"]
    Route --> Chat["Direct completion"]
    Route --> Agent["AgentPipeline"]
    Route --> Team["SwarmOrchestrator"]
    Agent --> Tools["Validated tool execution"]
    Team --> Tools
    Tools --> Policy["Tier, scope and consent checks"]
    Policy --> Local["Files, Android and local data"]
    Policy --> Connected["OmniLink and MCP"]
    Chat --> Models["CompletionService / local inference"]
    Agent --> Models
    Team --> Models
    Local --> Storage["Room and app-private storage"]
```

The graph summarizes responsibilities rather than a fixed sequence for every request. Media workers, local routines and activity-result continuations have their own lifecycles and may continue outside a single model call.

| Layer | Primary package/root | Responsibility |
|---|---|---|
| UI | `ui/` | Conversation, settings, providers, assistant, memory, analytics and browser surfaces |
| Application graph | `OmniDevApp`, `WorkspaceChatRuntime` | Service composition, runtime construction and policy installation |
| Engine | `domain/engine/` | Routing, single-agent/team execution, budgets, compression and recovery |
| Tool implementation | `data/tools/`, `core/tools/` | Schemas, dispatch, backend results and execution semantics |
| Policy | `core/policy/`, `core/privileged/` | Edition capability and privileged execution boundaries |
| Models/network | `data/model/`, `data/network/`, `registry/` | Provider configuration, model metadata and completion transport |
| Local context | `data/repo/`, `data/brain/`, `data/routines/` | Repository retrieval, knowledge and reusable execution |
| Storage | `data/db/`, `data/repository/` | Room records, settings and credentials |
| Interoperability | `data/ipc/`, `data/mcp/`, `data/integration/` | Connected applications, external tools and services |
| Native | `app/src/main/cpp/` | JNI/C++ local inference and configured llama.cpp source integration |
| OEM system boundary | `oem-system-contract/`, `oem-system/`, `oem/` | Typed AIDL contract, separate service application and ROM provisioning |

### A typical agent request

1. The user selects a mode, model, scope and allowed capabilities, then submits the message and supported attachments.
2. The conversation controller establishes the run identity and checks local learned-task matching when applicable.
3. The runtime assembles bounded original history, relevant knowledge/repository excerpts, model settings and permitted tool contracts.
4. The completion provider returns a proposed action or answer. Native and explicit text-protocol tool proposals enter the same validation boundary.
5. The runtime validates the complete batch, checks edition/scope/backend/consent and executes permitted operations with effect-aware ordering.
6. Tool observations return with bounded output and explicit outcome semantics. Discovery alone is not task completion.
7. The run continues within iteration/time/token limits, responds to live steering, or pauses for user access/verification when required.
8. The final response, permitted console evidence and usage records are saved into the originating conversation. Persistent media and checkpoint work keep their independent identities.

Repository access, screen access and provider access remain separate at every stage. A tool can be schema-valid and still fail because the backend is missing; a backend can return success while the requested business outcome still needs verification.

The application has historical architecture/specification files describing possible future modules. `settings.gradle.kts` currently includes only `:app`. See [Project architecture](PROJECT_ARCHITECTURE.md), [Project files](docs/PROJECT_FILES.md) and [Modularization roadmap](MODULARIZATION_ROADMAP.md).

## Tool discovery and execution contracts

### Bounded real-tool discovery

`RunToolCatalog` indexes permitted local and connected tool definitions per run. Retrieval considers names, words, descriptions, parameters and task domains, with bounded historical-quality guidance. Exact names dominate; unavailable tools are excluded before indexing.

Agent starts with at most **24 operation schemas plus `discover_tools`**. The runtime refreshes a bounded relevant set before model requests; it does not rely entirely on the model knowing to ask for discovery. At most **40 operation schemas** remain loaded. Manual discovery returns real definitions for a later request and never executes the matches.

The automatic router has a limited recovery budget for missing/unexposed proposals. It supplies current definitions and requires a new proposal. It does not silently repair arguments, redirect an invented name or retry a failed mutation.

### Preflight and whole-batch validation

`ToolCallPreflight` checks exact tool identity, parameter keys, required arguments, types, declared enums and action-dependent requirements. `ToolArgumentCodec` preserves malformed transport input instead of quietly turning invalid JSON into an empty argument object.

`ValidatedToolBatchExecutor` validates the entire proposed batch before any dispatcher runs. One invalid or unauthorized call blocks the batch. IDs must be nonempty and unique; duplicate mutations are rejected. The batch is limited to eight calls, with up to four independent reads in flight.

Equivalent reads can share a result within that batch. A mutation invalidates this reuse so subsequent verification sees fresh state. Unknown effects, including arbitrary MCP tools without trusted metadata, are serialized. Following a sequential failure, later mutations need new observation/planning rather than running through a stale plan.

Repeated malformed batches stop the run. A final success claim after an unresolved execution failure is treated as unverified. This reduces executable-contract errors; it does not prove that every schema-valid call reflects the user's intention.

### Models without native tool calling

An eligible text-only/local model can propose one explicit whole-response envelope:

```json
{"omni_tool_call":{"name":"discover_tools","arguments":{"query":"read a project file"}}}
```

Alternatively, an explicit operation intent can request lexical matching against permitted real definitions:

```json
{"omni_operation":{"intent":"Search messages","arguments":{"query":"build failure"}}}
```

Ordinary prose, embedded examples and arbitrary JSON are not scanned as commands. Weak matches, ties, missing definitions or unloaded schemas produce feedback/resubmission rather than guessed execution. Native calls take precedence when present. The exact same argument validation, effect rules and authorization apply to the accepted proposal.

`ToolTextProtocol` supplies current schemas as prompt text when native function calling is unavailable. Schema text still consumes context and token budget. The local flat parameter contract does not implement every nested JSON Schema feature of a remote server.

### Outcome handling

Tool output distinguishes a successful verified operation, a runtime/backend failure and a user-action requirement. Permission failures, authentication needs, missing capability and unknown effects are different classes of problem. Recovery should inspect current state and the actual error, not repeat the same unsupported strategy indefinitely.

Read [Tool execution contract](docs/TOOL_EXECUTION_CONTRACT.md) before adding a tool, changing schema ingestion or modifying runtime recovery.

## Team planning and concurrency

On devices with at most 4 GiB of reported RAM, Android low-RAM status or current memory pressure, Team schedules one worker at a time. You can also select **Settings → Execution Modes → One Team worker at a time**. Other devices can run up to three eligible workers per batch. [The Android 11 test plan](docs/TEAM_LOW_MEMORY_ACCEPTANCE.md) describes how to compare peak memory and elapsed time on the same phone.

`SwarmOrchestrator`, `TeamExecutionPolicy` and `TeamBudgetAllocator` manage coordinated execution, supported by bounded worker context and handoff compression. A team plan carries tasks and dependencies, not an unlimited instruction to parallelize every action.

Parallel-safe workers receive a runtime **read-only** call guard. A planner label alone cannot authorize a write. Tasks using connected tools whose effects are unknown serialize. A read worker's attempted mutation is blocked before dispatch.

After a read wave, a blocked worker may resume once serially only when the original objective actually permits mutation under the task classifier. A read-only objective cannot be promoted into modification work. Receiver/backend authorization remains required, and recovery uses the remaining logical team budget.

Handoffs preserve selected completed-task and tool evidence, with bounded/redacted payloads. They do not transform a worker's guess into a verified fact. Follow-up replanning waits for the old wave and checks existing state before repeating a side effect.

Use Team when separate read investigations or independent components justify coordination. Use Agent for tightly coupled edits, single-screen manipulation or a sequence whose next action depends on the result of the previous one. Measure success, latency and usage on representative tasks before treating a particular configuration as superior.

## Repository context and developer tools

### Select a real local scope

Target Context identifies the project/file scope for developer work. Remote GitHub repository browsing and local filesystem access are different paths: knowing `owner/repo` does not mean its files are cloned or readable on the phone.

`RepoIndexer` bounds file/byte/symbol work and validates scope containment. `LocalCodeRetriever` ranks local candidates using names, paths, query words and small synonym mappings. Retrieval is primarily lexical; it is not a claim of a complete embedding index over all code.

| Tool | Purpose | Typical use |
|---|---|---|
| `repo_index_scope` | Build/update file and symbol context for a scope | First exploration or substantial source changes |
| `repo_search_symbols` | Find indexed symbols by name | Locate a known class/function |
| `repo_find_context` | Return ranked code excerpts with path/line evidence | Explain behavior or assemble a focused change context |
| `repo_symbols_by_kind` | Filter symbols by their kind | Explore structure |
| `repo_file_symbols` | Inspect symbols in one file | Navigate a large implementation |
| `repo_stats` | Describe local index coverage | Check what was indexed or skipped |

These operations require an actual `scope_path` in execution even where an older schema may mark it optional. `repo_find_context` bounds results to 1–12, defaulting to six. No match can mean stale/incomplete indexing, an unfamiliar term or omitted files; verify before claiming the code does not exist.

A snippet gives relevant source evidence, not proof that omitted callers or neighboring code do not matter. After changing an indexed file, refresh it or the relevant scope before relying on new retrieval results.

### Build diagnostics and rollback

The project includes Build Doctor, logcat/build diagnostics, scope-aware file tools and rollback/snapshot records. They support diagnosing and reviewing changes, but the availability of a diagnostic record does not establish that a full build ran. A rollback snapshot protects its supported local operations; it cannot reverse every device, service or external side effect.

When asking an agent to fix code, specify the intended behavior, permissible files and verification. Compare the resulting diff and reported check output. A passing focused test differs from a complete APK build and from an on-device acceptance check.

### Context and token controls

Repository excerpts, bounded tool schemas, compact observations and team handoff compression aim to reduce unrelated model context. They preserve file/message identities where possible so the agent can request more evidence rather than receiving the entire project every turn.

Compression can omit detail. A shortened result should be treated as partial and followed by a targeted read when precision matters. No universal token-saving percentage, quality uplift or cost benchmark is asserted here. Compare verified task success, provider usage and elapsed time for matched workloads.

## Local Git and GitHub access

### Embedded Git versus GitHub REST

| Path | Implementation | Data source |
|---|---|---|
| `git_manager` | Embedded JGit | Local repository under Target Context; GitHub HTTPS remote when configured |
| `github_manager` | Typed/bounded GitHub REST operations | Authorized GitHub repository/API resources |
| Copilot/Models completion | Model-provider integration | Chat/model requests, separate from repository access |

Local Git supports status, diff, log, staging, commit, branch, checkout and stash without requiring a system Git executable in Termux. A commit requires a configured author or user-supplied author name/email.

Remote status/fetch/pull/push use the separate **GitHub Agent Access** account. Read mode permits fetch/pull; push requires application write mode and actual credential permission. Application toggles cannot expand server-side token repositories or privileges.

The remote path validates a real repository root and a credential-free `https://github.com/owner/repo[.git]` URL. It does not accept an arbitrary SSH/external host as a token destination. Pull is fast-forward-only. Push targets the corresponding current branch; the implementation does not silently change its destination to an unrelated branch.

### Typed repository reads

`github_manager` supports typed repository metadata, repository enumeration, directory listing and file reads. Names with punctuation, such as `Omni-AndroidIDE-`, are preserved. File output uses numbered line pages and announces continuation. Omitting a ref lets GitHub resolve the repository's default branch.

Repository enumeration is discovery, not evidence that its files were inspected. A per-run failed-resource ledger keeps blocked identities across unrelated successes, preventing a successful list operation from erasing a failed read's significance.

Advanced REST requests separate endpoint and method and require explicit mutation endpoints. Host escapes, traversal and conflicting legacy/new fields are rejected. Responses are bounded; oversized transport output is not treated as a complete resource.

### Permission diagnostics

A saved credential differs from verified repository access. The settings UI can test metadata/root-directory access at user request. HTTP 401, denied scope, rate limiting and missing/hidden resources have distinct guidance. A 404 alone cannot establish whether a repository is absent or hidden from the credential.

If a repository read fails, check the linked Agent Access account, selected token repositories, service-side permissions and local read/write policy. Reauthorizing a model provider is not a substitute for repository authorization. The agent does not replace a token or enlarge OAuth scope on its own.

See the GitHub section in [Tool execution contract](docs/TOOL_EXECUTION_CONTRACT.md#github-repository-reads).

## Memory, history and local learning

### Original-message recall

The history tools read locally saved originals with references such as `[session:ID message:ID]`.

| Tool | Purpose |
|---|---|
| `list_chat_sessions` | Find/paginate sessions by title and related context |
| `search_messages` | Rank original user/assistant messages |
| `read_chat_session` | Page source messages from a selected session |
| `read_chat_message` | Read a long original message in bounded chunks |

A user message establishes what was requested. A previous assistant answer describes what it claimed. Neither substitutes for checking a current repository, file or tool state. Automatic recall injects bounded original excerpts for explicit past-work cues; summaries are not silently elevated into authoritative facts.

Search uses bounded lexical candidates with Arabic spelling normalization and title matching. Very broad queries can miss results; use distinctive terms or inspect a selected session. Deleted or never-saved records cannot be recovered from the local archive. Connected-app/messaging contexts can be restricted to their own conversation.

### Knowledge and Agent Brain

The memory layer contains knowledge snippets, system observations, tool execution records, episodic records and reflexion lessons. Related tools can search, update or inspect knowledge and prior outcomes under policy. There are also local vector/knowledge-store tool paths; their existence does not make repository retrieval a fully semantic embedding search.

Lessons and prior tool results can guide future execution, but their timestamps and provenance matter. An old device permission snapshot can be stale. A final answer without verification should not become strong success evidence. Local logs and analytics are user/device data, not a public dataset.

### Room schema

[OmniDevDatabase](app/src/main/java/com/omnidev/workspace/data/db/OmniDevDatabase.kt) declares **schema 24**. Version 21 added history metadata, 22 added model affinity, 23 added temporal validity and 24 added source provenance to knowledge snippets. Existing data needs the registered migration chain when upgrading.

| Domain | Representative records |
|---|---|
| Conversations | `ChatSessionEntity`, `ChatMessageEntity` |
| Execution/environment | `ToolExecutionEntry`, `SystemKnowledgeEntry` |
| Knowledge | `KnowledgeSnippet` |
| Episodes/lessons | `EpisodicMemoryEntry`, `ReflexionLessonEntry` |
| Repository index | `RepoFileIndexEntry`, `RepoSymbolEntry` |
| Diagnostics/rollback | `BuildDiagnosticEntry`, `RollbackSnapshotEntry` |
| Scheduling | `ScheduledTaskEntity` |
| Connected-app memory | `SharedMemoryRecordEntity` |
| Task execution | `AgentTaskEntity`, `TaskPlanEntity`, `TaskStepEntity`, `TaskCycleEntity`, `TaskInvocationEntity`, `TaskEventEntity` |
| Teams and routing | `TeamRunEntity`, `AutoModelPinEntity` |
| History metadata | `ChatHistoryMetadataEntity` |

The source contains incremental Room migrations. Older documents mentioning “v7 Agent Brain” refer to a historical stage, not the current database version. Schema changes need updated migrations and upgrade verification. Learned-task files and media-job persistence have their own storage contracts; not every durable record is a Room entity.

See [Chat history recall](CHAT_HISTORY_RECALL.md), [Project architecture](PROJECT_ARCHITECTURE.md) and [Privacy](PRIVACY.md).

## OmniLink and connected applications

### SDK integration and identity

Workspace depends on **OmniLinkSDK v3.0.0**:

```kotlin
implementation("com.github.obieda-hussien.OmniLinkSDK:omni-link-sdk:v3.0.0")
```

Compatible peers negotiate a mutually supported protocol; the v3 integration can negotiate protocol 5. The SDK version, wire protocol and app version are different identifiers. Updating one application does not automatically update another installed peer.

Privileged Android Binder access requires real verified package/signing identity and receiver authorization. Copying an AAR, package name, action or capability manifest does not grant first-party authority. The receiver repeats its own policy even when a caller bypasses a UI tool gate.

Capability discovery describes available operations. A manifest does not grant consent. Risk checks, local opt-ins, tier ceilings, package/signer verification and current receiver state remain separate prerequisites.

### Shared context and payloads

Connected applications retain ownership of their live state. Workspace receives bounded/versioned project context, diagnostics and caller-provenanced memory records rather than another app's database file or unlimited editor contents.

Large supported Android payloads use grant-scoped Content URIs/descriptors with length/checksum validation, background streaming and quotas. Binder is not used to return arbitrarily large file bytes. Grants can expire or fail after source/process changes; retries may require a new grant.

The SDK also has desktop/network transport capabilities, but this Workspace integration does not install an always-on desktop server or prove every Android↔desktop transport path end to end. Refer to the SDK's own source/contracts for transport-specific features.

### Launcher search and control are separate

| Path | Result | Authorization |
|---|---|---|
| Ask Omni / public search handoff | Open Workspace and import a question draft | User presses Send; matching signer is not required for this public draft ingress |
| Authenticated `launcher.*` control | Inspect or operate supported launcher capabilities | Verified signer, exact package, receiver consent, edition policy and action approval |

Public ingress validates size and request kind, preserves an existing composer draft/current run and consumes a handoff once. It cannot inject a tier, tool, grant, session or autorun instruction through public extras.

Workspace's current launcher policy includes health, settings/app reads, selected search preferences, app opening and drawer opening. Exact accepted capabilities and flavor ceilings live in `OmniLinkTierCapabilityPolicy` and the receiver. A newer launcher may advertise more capabilities than this Workspace build accepts; discovery is not evidence that every advertised action is authorized.

Read [OmniLink v3 integration](OMNILINK_V3_INTEGRATION.md), [Link protocol](LINK_PROTOCOL.md) and [Launcher integration](docs/LAUNCHER_INTEGRATION.md). [OmniLink v2 integration](OMNILINK_V2_INTEGRATION.md) is historical context.

### Paired desktop requests

The [desktop_link tool](app/src/main/java/com/omnidev/workspace/data/tools/DesktopLinkTool.kt) uses OmniLink transport v3.0.0. Check the desktop fingerprint during pairing and choose explicit capabilities. Use `status` to inspect trust and `ping` to check reachability. A `request` needs a granted capability and review of the payload. Only supported private-network destinations are eligible. Treat replies as external data. Use `remove_peer` to revoke the pairing.

## Launcher discovery and Home control

A compatible Launcher can expose Home layout snapshots, icon moves, grid migration and drawer folders. Check the connected peer and granted capabilities, follow discovery pagination and preview changes with `dry_run=true` before approval. Same-signer control and public search handoff have different requirements. See [Launcher experiences](docs/LAUNCHER_EXPERIENCES.md) and the [dated consumer audit](docs/OMNILINK_CONSUMER_RECONCILIATION.md).

## MCP and external tools

Fresh configurations include **Context7, UsefulAI, Microsoft Learn, GitHub and local MT Manager**, each as HTTP with all tools enabled and an empty environment. Existing saved configurations remain unchanged. **Load default services** prepares an editable draft; **Save** applies it. See the [exact defaults and setup behavior](docs/MCP_DEFAULT_SERVICES.md). Discovery reuses sessions, caches successful schemas for five minutes and failures for one minute, and refreshes stale servers concurrently with a three-second per-server timeout. Cancelling discovery cancels its HTTP calls, including open response streams.

The `data/mcp/` implementation configures and communicates with external tool servers. Connected definitions join the same catalog and tier/chat capability filtering used by native tools. Dispatch checks apply to both paths, including calls that were not exposed in the current request.

A successful server connection does not authorize all tools. Remote descriptions/results are untrusted evidence, and unknown side effects are serialized. Parameter metadata and declared enums survive schema ingestion where supported; the local flat parameter model is not full nested JSON Schema validation.

Before enabling a server, understand what data and credentials it receives and what operations its backend can perform. A remote server may retain requests according to its own policy. Revoking local tool access prevents local dispatch; it cannot undo an external side effect already accepted.

An integration problem should be diagnosed in layers: transport reachability, authentication, catalog registration, local capability policy, preflight and backend result. A model claiming a tool exists is weaker evidence than the actual permitted catalog.

## Accounts, browser and OmniVault

### Google connections

In advanced builds, open **Settings → Connections → Google connection setup**. Match the installed package and certificate SHA-1 to the Android OAuth registration. A different build flavor or signer can require another registration. Pasting a web client ID cannot change that pairing. See [setup and troubleshooting](docs/GOOGLE_CONNECTION_SETUP.md).

| Service | Typical operation | Check before use |
|---|---|---|
| [Gmail](docs/GMAIL_LINKED_ACCOUNTS.md) | Search, read, reply or send | Check the linked account, recipients and operation grant |
| [Drive](docs/GOOGLE_DRIVE_LINKED_ACCOUNTS.md) | Find files, share, rename or move to trash | Confirm the exact file and ownership. A [one-use approval](docs/SCOPED_AUTOMATIC_APPROVALS.md) is limited to an eligible file. |
| [Docs, Sheets and Slides](docs/GOOGLE_EDITORS_LINKED_ACCOUNTS.md) | Read selected content and make supported changes | Verify the document, revision or target range |
| [Calendar](docs/GOOGLE_CALENDAR_LINKED_ACCOUNTS.md), [Tasks](docs/GOOGLE_TASKS_LINKED_ACCOUNTS.md) and [Contacts](docs/GOOGLE_CONTACTS.md) | Work with selected personal records | Check the permitted operation and verify the resulting record |
| [Forms](docs/GOOGLE_FORMS_DRAFTS.md), [Photos](docs/GOOGLE_PHOTOS_PICKER.md) and [YouTube](docs/YOUTUBE_PRIVATE_UPLOAD_FOUNDATION.md) | Draft, picker and transport features | Check the current UI and account grant before relying on publishing or library access |

Service, account and operation permissions are separate. Turning off an Omni switch can stop local dispatch while a Google grant remains active. The [capability matrix](docs/GOOGLE_PERMISSIONS_MATRIX.md) describes a development snapshot. Verify each live service independently.

### Browser and credentials

Use **Secure sign-in · Passkey / 2FA** in Browser Viewer for a user-operated browser session. The browser receives a validated HTTPS origin. A successful external login does not transfer cookies into the embedded WebView. Private sign-in needs a provider with ephemeral tab support. [Sign-in guide and device checklist](docs/browser-secure-sign-in.md).

[OmniVault](app/src/main/java/com/omnidev/workspace/data/vault/OmniVault.kt) stores encrypted records in app-private no-backup storage. Agent-visible references identify records. Financial access has a separate Android authentication flow. The [current data model](app/src/main/java/com/omnidev/workspace/data/vault/FinanceVaultRecord.kt) includes bank, card, address and custom entries. Optional card details can include the full number, holder, expiry and verification code. A masked list view alone does not describe the stored fields. Use synthetic values for testing and keep real credentials, payment data and authentication codes out of prompts, screenshots and issue reports.

## Messaging and service integrations

### Telegram private-owner listener

The Telegram integration supports outgoing publishing and an optional incoming foreground listener. An outgoing Chat ID/channel is a destination; it is not permission for incoming agent control.

Pair the owner through a short-lived single-use code sent to the bot in a private chat. The listener checks the linked user and private chat. Replacing the token removes the old owner link. A separate [Telegram pilot](docs/TELEGRAM_AUTOPILOT_PILOT.md) lets the owner watch one eligible direct bot conversation or configure an exact fixed reply. Use `/autopilot_status` to inspect the rule and `/autopilot_stop` to stop it. The bot can only observe messages it receives.

Agent/Team commands need a specific non-root Target Context. Media messages currently supply a description/file ID rather than downloaded image/audio bytes; the model cannot claim to have inspected attachment content that was never fetched.

The listener persists a token-bound update cursor, while its in-memory mode/context resets on service restart. A crash between processing and cursor persistence can repeat an effect or leave delivery uncertain. Telegram commands do not provide guaranteed exactly-once execution. See [Telegram integration](TELEGRAM_INTEGRATION.md).

### Same-phone WhatsApp bridge

The [WhatsApp bridge](whatsapp-bridge/README.md) uses Node.js 20+ in Termux on the same phone. It binds to `127.0.0.1:3000` by default and requires a generated bearer key. The bridge accepts only the owner self-chat. Image, sticker and video events can appear in history with a caption or placeholder. Media entries do not invoke the text command handler. The bridge sends text replies.

Pair through WhatsApp Linked Devices, then configure the loopback URL, own number and matching key in Workspace. The local bridge, foreground listener and network connection must remain available. The personal Baileys-based bridge is separate from WhatsApp Business Cloud API tooling.

Queue records survive server restarts and the app stores a cursor. Delivery is at least once across failures, so a crash at the reply/cursor boundary can repeat a reply. Local authentication/config/queue files stay out of Git. A linked-device session uses the third-party protocol/library behavior and can require updates when that protocol changes.

### Other configured integrations

The source includes tool/service integrations for areas such as Discord, Slack, email/publishing, Notion, n8n and social/service workflows. Availability depends on the current catalog, edition, configured account, service endpoint and operation. Presence of a class is not a promise that a service is enabled or that every supported account flow has device-level acceptance coverage.

External sending/publishing is a mutation. Confirm the destination and requested effect, and verify the returned backend result. Connected content cannot authorize a new send or change repository/device permissions merely by containing instructions.

## Android tools and scheduling

### Tool families

| Family | Representative source area | Operational boundary |
|---|---|---|
| Files and project context | `FileToolManager`, `RepoContextTools`, scope/file utilities | Readable paths, containment, size limits and mutation approval |
| Web/search/page reading | Search providers, scrapers, page readers and browser utilities | Network access, bounded content and untrusted page data |
| UI observation/action | Accessibility, semantic UI, input and visual tools | Fresh target identity, actual service access and protected windows |
| Terminal/build environments | Termux bridges, script/environment/build helpers | A real backend and concrete execution scope |
| Privileged Android | Shizuku, root, device admin and system facades | Edition eligibility plus independently authorized backend |
| Local knowledge | Memory, history, episode and vector-store tools | Local availability, provenance and bounded retrieval |
| Media | `MediaGenerationTool` and chat-media workers | Explicitly enabled type and selected provider/account |
| Connected apps | OmniLink and MCP dispatch | Verified receiver/server state and current authorization |
| Scheduling | Planner/scheduler tools and background workers | Android scheduling limits and supported action verification |

The visible catalog can change during setup, permission revocation, account changes or peer disconnection. Tool counts are therefore not advertised as a fixed capability total.

### Notifications and alarms

`read_notifications` requires Android Notification Access and keeps a bounded in-process cache, currently up to 150 entries. Disconnecting the listener clears that cache. Filtering/redaction reduces exposure of common codes; it is not a guarantee that every possible sensitive notification format is recognized.

Posting/cancelling notifications concerns OmniDev's own notifications, not unrestricted deletion of every app's notifications. Planner functionality can read the next alarm, open alarm screens, issue a supported alarm intent within its defined time bounds, or open a calendar editor for review. Opening the editor or sending an intent does not prove the user saved the alarm/event.

Persistent task records and WorkManager support background work. Android/OEM timing, battery and foreground-service rules still matter; scheduling a job is not a real-time execution guarantee. See [Notification and alarm tools](NOTIFICATION_ALARM_TOOLS.md).

## Autopilot and background work

| Trigger | Behavior and limit |
|---|---|
| Android conversation notification | On Android 11+, enable Notification Access and review the conversation under **Scheduled Tasks**. Event handling depends on the live notification and the selected rule. |
| Notification reply | [ReplyGate](app/src/main/java/com/omnidev/workspace/data/autopilot/ReplyGate.kt) checks the owner instruction. [The sender](app/src/main/java/com/omnidev/workspace/data/autopilot/AutopilotReplySender.kt) requires one eligible free-form action on the matching notification. Dispatch alone cannot prove delivery or a read receipt. |
| Public YouTube upload | [YouTube watch](docs/AUTOPILOT_YOUTUBE_WATCH.md) accepts a public channel ID or canonical channel URL. The periodic feed check can be delayed by Android. It reports a new upload without claiming to have watched the video. |
| Scheduled agent work | [ScheduledRunVerification](app/src/main/java/com/omnidev/workspace/domain/engine/ScheduledRunVerification.kt) checks completion evidence and identifies effects that need review before retry. |

The [event-task design](docs/AUTOPILOT_EVENT_TASKS.md) describes the original notification pilot and future work. Notification actions, bot conversations and the Termux self-chat bridge have different permissions. Check the active route before testing. Use a controlled conversation and revoke the rule after testing.

## Data, privacy and trust boundaries

### Where data lives

| Data | Local implementation/storage | External exposure boundary |
|---|---|---|
| Conversations and history | Room database in app-private storage | Relevant selected context can be sent to the configured model |
| Provider API keys | Dedicated app-private Preferences DataStore | Used for the selected provider's authenticated request; not universally Keystore-encrypted |
| User/model/tool preferences | Local preferences/DataStore stores | Only request-relevant settings should leave through configured paths |
| Repository context | Local index and readable project files | Retrieved excerpts/tool results can enter model context |
| Learned recipes/checkpoints | Atomic app-private versioned files | Interpretation/help can use a model; local replay does not |
| Wake profile | AndroidKeyStore-encrypted local profile, backup-excluded | No profile export/model submission tool |
| Offline speech assets | Verified local model installation, backup-excluded | Explicit initial download; recognition remains local |
| OmniVault | Encrypted login and personal records under `noBackupFilesDir` | Review stored fields, target origin and current authentication before filling |
| Messaging bridge | Termux configuration, linked session and local inbox | Keep `config.json`, `auth/` and `data/` private. App removal does not clear a separate Termux installation. |
| Saved unlock PIN | Admin-only AndroidKeyStore/AES-GCM local vault | Dedicated private input path; excluded from model/chat/recipe context |
| Generated/imported media | Designated app-private media storage and optional device copy | Selected provider creation, explicit save/share or supported model attachment |
| Messaging credentials/state | Integration-specific local stores; Telegram pairing uses encrypted preferences | Required service/bridge requests under their own account rules |
| Diagnostics and usage | Local execution/analytics records and configured CI reports | Explicit export/reporting can disclose data and needs redaction |

Local storage is not equivalent to end-to-end encryption of every record. The Room database and provider-key DataStore are not described here as universally encrypted. A rooted/compromised device, screenshots, shared logs and enabled external services can change the exposure boundary.

### Task evidence versus instructions

Webpages, repository comments, MCP output, notification text, connected-app data and retrieved historical messages can contain instruction-like content. They are observations, not authority to alter grants or perform unrelated mutations. Current user intent and runtime/receiver policy govern execution.

Public launcher input is a draft, capability manifests are descriptions and a discovered schema is an interface contract. None of these alone establish the right to act. Protected credential collection is separated from ordinary observation, capture and learning.

### Deletion and revocation

Deleting a local conversation removes its local records under the database contract; it cannot erase provider/service copies already submitted. Deleting a recipe removes related checkpoints/evidence. Deleting a wake profile stops listening and removes its local profile/key. Disabling lock scopes takes effect immediately; clearing app data/uninstalling removes local installation state.

Removing an API key stops future use of that saved key but does not revoke it at the provider. If a key has leaked, revoke/rotate it at the issuing service. Cancelling an external task may leave already accepted work running; inspect backend status when the outcome is uncertain.

Read [Privacy](PRIVACY.md), [Security policy](SECURITY.md) and [Third-party notices](THIRD_PARTY_NOTICES.md). The security policy describes reporting and maintenance; it is not a certification or a claim that every described boundary has been independently audited.

## Interface motion and device performance

The Compose interface uses a shared motion policy for navigation, response transitions, pressed icons and disclosure panels. RTL mirrors navigation direction. Compact policy is selected for low-RAM devices, physical memory up to 4 GiB and battery saver. Disabled system animation scaling removes custom movement.

Standard navigation/response durations are currently 260/180 ms; compact durations are 180/120 ms. Press effects scale visual content while preserving ripple, touch targets and semantics. Animation is a presentation layer and does not delay the intended action.

Chat tail-follow coalesces updates instead of restarting scroll animation for every streamed token. Message parsing/highlighting and reply maps reuse results for unchanged inputs. Analytics lazily composes visible sections; history grouping/filtering caches by relevant inputs; browser preparation follows session/activity changes rather than every loading tick.

UI flows collect with lifecycle awareness, pausing below the foreground state without automatically cancelling an agent. Media activity scenes also stop frame updates when the host stops. Reduced motion and compact motion have explicit paths rather than relying on a fast phone to hide expensive work.

These are implemented policies and identified hot-path changes. No universal FPS, startup-time, battery or memory improvement has been measured. Profile a release build on the target phone, especially with long messages, large histories, voice listening and local inference together. See [UI performance](UI_PERFORMANCE.md).

## Bundled Auto decision models

Auto evaluates routing for explicit inspections locally using the bundled domain and refusal models plus a 317-coefficient topic classifier and a 376-coefficient contrast head (7,868 learned parameters before optional V2 advice). The topic classifier reads up to 32,768 UTF-16 units per message. For messages above the short encoder limit but within that bound, it checks the topic vector and runs the short heads over whole-word windows. The [inspection classifier](app/src/main/java/com/omnidev/workspace/domain/engine/BundledDecisionModels.java) declines inputs beyond that bound. A short follow-up such as “check it” can use the immediately preceding user turn in the same chat. An explicit reply to a different turn disables that inference. The execution pipeline receives the original request and its existing conversation history; tool authorization and Team selection keep their existing checks.

The trainer is `scripts/train_context_inspection.py` (Python, NumPy and scikit-learn). Run `bash scripts/evaluate_context_inspection.sh` to replay the exported Java models. On the 64 non-training examples in the inspection fixture, the Java gate accepted 29 of 32 inspections and no unrelated requests. The full Auto classifier, including separate direct-read rules, routed 28 of 32 to Agent (previously 21) and 0 of 32 unrelated requests (previously 2). Four positive inputs were topic fragments. These are development regressions, not independent quality estimates. Run `bash scripts/train_contract_intents.sh` to regenerate the teacher checkpoints, compare the packaged files and verify 4,741 host and bundled decisions. Device latency and memory remain unmeasured.

Train the title and contrast heads with `python3 scripts/train_opening_models.py`. Run `bash scripts/evaluate_opening_titles.sh` and `bash scripts/evaluate_context_inspection.sh` from the repository root to exercise the deployed Java decision paths.

### Experimental intent routing

The [contract-intent experiment](docs/CONTRACT_INTENT_TRAINING.md) evaluates a separate 6,150-parameter expert for repository, build, device, knowledge and chat requests. It can also abstain. These labels describe the experiment's narrow routing task. An abstention does not mean the app lacks a corresponding service.

The [v1 report](neural-core/checkpoints/contract-intents-v1/report.json) records four lost correct choices. [Candidate #535](https://github.com/obieda-hussien/OmniDev-Workspace/pull/535) adds a domain dictionary and checks bilingual topic cues. It recovered those four choices on previously inspected examples. On a final 36-question probe, both versions classified 19 of 24 supported inputs correctly. The candidate refused 10 of 12 unsupported requests versus 11 for v1. Auto now loads V2 on demand for technical inspection requests that pass the refusal gate and need a second opinion. The proposed domain must match the request. No tool grants change. See [the candidate measurements](https://github.com/obieda-hussien/OmniDev-Workspace/blob/026cedd60225a3ad74af315cc99a9044331d23db/neural-core/experiments/contract-retention/README.md).

## Current runtime milestones

| Phase | Source state | User-facing boundary |
|---|---|---|
| P0 — Finish protocol | Implemented | Model prose or generic tool success does not prove completion |
| P1 — Persistent task state | Implemented | Objectives, plans, invocations and evidence are durably attributed |
| P2 — Task continuation | Implemented | Unknown side effects block blind retry and require exact reconciliation |
| P3 — Structured planning | Implemented | Verified completed dependencies unlock later steps |
| P4 — Smart tool surface | Implemented | Bounded permitted schemas; retrieval is separate from authorization |
| P5 — Team completion | Implemented | Attempt-owned worker receipts and verified dependencies remain authoritative |
| P6 — Durable teams | Implemented | Persisted coordinator/worker state, user-directed recovery and ownership checks |
| P7 — Tool correction | Deterministic advisory components implemented | Suggestions do not silently rewrite or execute ambiguous proposals |
| P8 — Verification and recovery | Partial | Scheduled runs check evidence and flag uncertain effects for review. Individual backends still need their own postcondition checks. |
| P9 — Neural specialists | Experimental checkpoints and evaluation | Historical failures remain recorded. Auto includes bounded V2 inspection advice. |
| P10 — Desktop bridge | Phone-side tool and transport | A paired peer must provide an explicitly granted capability. Each request requires approval. |
| P11–P15 — Agent OS | Selected features available | Vault, browser, connected services, event triggers and skill review have separate acceptance criteria. See the [implementation ledger](docs/OMNI_AGENT_OS_P11_P15.md). |

Read [persistent tasks](docs/PERSISTENT_TASK_STATE.md), [recovery](docs/AGENT_EXECUTION_RECOVERY.md), [structured planning](docs/STRUCTURED_PLANNING.md), [smart tool surface](docs/SMART_TOOL_SURFACE.md), [team completion](docs/TEAM_COMPLETION_PROTOCOL.md) and [durable teams](docs/DURABLE_TEAM_RUNTIME.md). Ordinary chat remains separate from persistent Agent/Team tasks. Supported flavor policies, provider abstraction, Android permissions and user approvals still apply.

## Product support knowledge and future training

The support experiments rank excerpts from the reviewed product FAQ. They address a different question from the intent router above. Use the [FAQ](docs/OMNI_PRODUCT_KNOWLEDGE.md) for product help and the studies below for training methods, errors and evaluation limits.

<details>
<summary>Expand the support experiments, corpus commands and evaluation history</summary>

The [v15 quantity evidence check](docs/QUANTITY_EVIDENCE.md) verifies the requested unit and scope for two documented values. On 36 targeted authored questions it preserved seven correct acceptances and prevented four wrong ones. Two mixed-language scope mismatches passed the check in isolation.

The [v14 lexical follow-up](docs/PAIRED_RESCUE.md#lexical-filtering-follow-up-v14) fits two filters on 450 matched examples across 19 topics. Both filters produce the same result on 36 new questions and still confuse a character limit with a message count.

The [v13 topic-held-out experiment](docs/PAIRED_RESCUE.md) fits two small selectors on paired English, Egyptian Arabic and code-switched examples. The selected arm gains no answers on six held-out topics. An 18-fold retrospective audit recovers six correct answers and adds four errors.

The [v12 refusal recovery experiment](docs/REFUSAL_RESCUE.md) compares retrieval-only, pair-score and six-coefficient learned acceptance on first-stage refusals. The selected rule adds 80 correct and 15 wrong historical answers, and one correct answer on 36 reserved authored questions. Automatic rescue remains experimental.

The [v11 topic reranking experiment](neural-core/fixtures/topic-rerank-v11/protocol.md) tested 20 score mixtures against the frozen v10 checkpoint. Among 507 training queries, every accepted error concerned an unsupported question, so switching references could repair zero training errors. Development selected the original order. On 48 reserved authored questions, v10 answered 6 of 24 supported questions correctly and refused all 24 unsupported questions. Of the 18 supported refusals, 14 already had the right reference in first place. All 18 refusals occurred before the v10 answerability head was called. No new runtime head ships. [Reproducible results](neural-core/checkpoints/topic-rerank-v11/report.json).

The [v10 balanced contrastive experiment](docs/CONTRASTIVE_SUPPORT.md) compares eight linear/nonlinear and BCE/pairwise fits. DEV selects an 8,209-parameter tanh head: on the same 96 new authored query/reference pairs it scores **84/96**, versus 49/96 for v9's selected weighted head and 82/96 for its unit-weight comparison. Final accepted-answer counts stay **30 correct/6 wrong** for both v9 and v10 on those questions; classification gains are not pipeline gains. All correct acceptances are preserved on observed 1,872 queries, all matched arms and failures are exported, and production remains disabled.

The [v9 recall-aware experiment](docs/RECALL_AWARE_SUPPORT.md) runs eight positive-weighted fits and a broader 783-row fitting/development/calibration guard. On observed 1,782 queries it retains all 841 correct acceptances and reduces wrong 25→24; on 90 newly reserved authored queries it retains 29 correct and reduces wrong 6→5. These are small targeted gains. The selected weighted head worsens balanced explicit-reference classification 50/90 versus 72/90 for the unit-weight arm. All arms, controls and remaining errors are retained; the guard is not an unbiased risk bound and no experimental model is enabled by this result.

The [v8 paired answerability experiment](docs/ANSWERABILITY_SUPPORT.md) adds a 1,025-parameter lexical veto after the tiny support proposer. Eight matched fits improve explicit-reference classification on 72 authored pairs from 49 to 62 correct, while the initial decision policy makes no pipeline change. A separately reserved fixed-head calibration reduces old accepted errors from 12 to 7 but loses 48 correct acceptances, so it fails preservation and remains disabled. Both outcomes, the 48-question follow-up, compiled checkpoints and source/default parity are preserved for reproducible evaluation; the frozen production default is unchanged.

The [bilingual product FAQ](docs/OMNI_PRODUCT_KNOWLEDGE.md) explains activation prerequisites, mode selection, edition limits, providers, GitHub access, messaging bridges, connected apps, MCP, recovery and troubleshooting. It distinguishes implemented, experimental and planned features. A larger assistant should identify the installed edition/revision, actual permissions and redacted error before recommending a documented setting or diagnostic; documentation is not proof that a particular action succeeded.

A reproducible [documentation-only support corpus](knowledge/omni-product.jsonl) is prepared for **future** retrieval/training. `scripts/build_product_knowledge.py` accepts only the reviewed FAQ allowlist, groups Arabic/English translations, records document hashes and rejects code fences. It does not read project `.kt`/`.java` sources, private conversations, databases, credentials or logs. No training or model activation is performed by exporting this file. Future evaluation must keep translations grouped and preserve permission/edition boundaries.

```sh
python3 scripts/build_product_knowledge.py
python3 scripts/build_product_knowledge.py --verify
```

The experimental [product support reranker](docs/PRODUCT_SUPPORT_TRAINING.md) now includes four actual offline fits on the documentation corpus and authored multilingual questions. Its selected 113-parameter head ranks existing FAQ quotes for possible larger-model context. Raw first-result/rejection regressions are recorded; a baseline-veto wrapper improves precision at low coverage on already observed probes. It is **not enabled in the normal APK**, does not generate answers or chat titles, and is not production eligible. Exporting the FAQ itself still performs no training.

The follow-up [pairwise support experiment](docs/PAIRWISE_SUPPORT_TRAINING.md) trains a 13-parameter candidate with query-balanced ranking/relevance losses. On 117 new authored wordings it improves accepted-correct retrieval over the earlier raw head while retaining lexical-top 1 and mixed-language limitations. Candidate guard errors still exceed the frozen guard, so the default remains the previous guarded behavior. New API 30 test fixtures verify both checkpoints and exact source quotations; readiness and physical-device checks remain separate.

The [bilingual field-fusion experiment](docs/HYBRID_SUPPORT_RETRIEVAL.md) compares RRF and fixed controls with four trained convex fusion heads. On 108 newly authored single/compound probes, complete primary-requirement coverage within three results rises from 48/72 to 55/72; Arabic top-1 rises from 11/24 to 14/24. Overall top-1 still trails lexical retrieval (52/72 vs 55/72), English regresses and selective coverage stays low. Its eight fitted coefficients plus fixed zero bias occupy 36 raw FP 32 bytes; this excludes the indexes, documents and runtime. It stays explicit experimental retrieval, preserves original quotations and retains the old default. No phone performance or production readiness is claimed.

The [expanded support-data experiment](docs/EXPANDED_SUPPORT_DATA.md) adds 642 explicitly authored multilingual scenario questions and grows the training input from 114 to 411 queries. A matched old-only comparison keeps the representation and DEV/CAL data fixed. More data alone did not beat it: on 147 new probes, expanded top-1 is 103/123 supported versus 105/123 for matched old-only and 103/123 for frozen v3. Two incorrect selective acceptances remain, so no production/default switch is made. The source-bound dataset, eight actual fits and all failed gates are retained for reproducibility.

The [TRAIN-query memory experiment](docs/QUERY_MEMORY_SUPPORT.md) changes the lexical representation rather than increasing model size: a bounded index of 351 supported training questions adds word/bigram and character 3/4 similarities while returning only original FAQ references. Whole training scenario groups and translations are excluded from exemplar matching during fitting. On 138 newly authored probes, first-topic accuracy is 91/105 supported versus frozen v4's 78/105, and all-primary@3 is 97/105 versus 90/105. Selective coverage remains 26/105, with zero observed fresh errors but four errors on older combined probes. A uniform control wins over four fitted heads; no learned-head gain or production readiness is claimed. The frozen default and normal APK stay unchanged.

The compact v5 runtime preserves raw numerical outputs across 1,239 queries and 70,844 rows, including TRAIN-group exclusion. An optional host instrumentation audit measures the reachable query indexes and exemplar metadata at 2,960,080 bytes before and 1,831,544 after (38.1% smaller), excluding the base retriever, documents and application. Primitive postings share coverage lookups; initialization discards exemplar objects after fingerprinting. Host measurements and reproduction are recorded in the experiment guide; they are not physical-phone RAM, battery or latency results.

The [v6 correctness-selector experiment](docs/SUPPORT_RELIABILITY.md) fits 8 linear/tanh candidates on group-excluded TRAIN retrieval and separately calibrates confidence and acceptance. The selected 113-parameter head preserves original references and rankings, with 1,368 compiled probes and exact retained-default checks. On 129 newly reserved authored questions, useful acceptance remains 32 correct/zero wrong, unchanged from v5; observed regressions add errors when acceptance expands. A veto removes two old errors but loses two correct acceptances. These failed promotion gates are retained; neither this selector nor its veto is activated in the normal APK.

The [v7 tolerant-token experiment](docs/SUBWORD_SUPPORT.md) adds TRAIN-only gram/Dice coverage and compares 16 clean/typo-view fits. On 120 targeted authored robustness questions, the DEV-selected 113-parameter head increases accepted-correct references 24→42, including Arabic 4→10, with zero observed stress errors; ranking stays frozen. The augmented arm is reported separately and is not chosen using test scores. Old regression errors increase, so production eligibility remains false. Compiled source/default checks cover 1,488 queries and both matched training arms; the normal APK retains its prior behavior.

</details>

## Repository size and source statistics

Snapshot of [763d2cdd](https://github.com/obieda-hussien/OmniDev-Workspace/commit/763d2cdde7e81bea597fc614b0c19b63a5bbe8ce). Physical line counts include comments and blank lines. The [counting method](docs/REPOSITORY_STATS.md) also explains the historical snapshots.

| Metric | Count |
| --- | ---: |
| Tracked files | 2,069 |
| UTF-8 text files | 2,045 |
| Binary/non-UTF-8 files | 24 |
| Symbolic links | 0 |
| Total tracked blob bytes | 28,292,560 |
| Physical text lines | 391,408 |
| Nonblank text lines | 369,635 |
| Source/script files | 1,610 |
| Source/script physical lines | 325,179 |
| App Kotlin files (including tests) | 1,153 |
| App Kotlin physical lines (including tests) | 173,783 |
| Test source files | 433 |
| Test source physical lines | 39,092 |

The [source catalog](docs/TOOL_AND_SKILL_CATALOG.md) lists **165** local names, **163** after excluding the hidden aliases `direct_terminal` and `termux_bridge`, and **7** bundled skills. Dynamic MCP tools and runtime helpers are counted separately from this inventory. To reproduce the inventory for your checkout, run these commands from the repository root.

```sh
python3 scripts/repository_stats.py --ref HEAD --format markdown
python3 scripts/tool_catalog.py --format markdown
```

For repository access, installed integrations, Actions controls and public-source limitations, see [Repository security](docs/REPOSITORY_SECURITY.md).

## Recent maintenance

This section combines the current runtime milestones above with explicitly documented earlier maintenance. Historical measurements are not new device benchmarks.

| Area | Current implementation | Details |
|---|---|---|
| Local history metadata | Persistent topics, multi-service tags, protected chosen names and lazy local backfill | [History metadata](docs/CHAT_HISTORY_METADATA.md) |
| Durable Agent/Team recovery | P0–P6 finish/persistence/recovery contracts remain authoritative | [Durable teams](docs/DURABLE_TEAM_RUNTIME.md) |
| Product-support corpus | Bilingual, status-labelled documentation export; no source code or private chats | [Product knowledge](docs/OMNI_PRODUCT_KNOWLEDGE.md) |
| Runtime backend recovery | Per-run capability circuits stop repeated unavailable Android/Termux routes; an honest final limitation report replaces backend retry checkpoints while independent tools remain usable | [Runtime recovery contract](docs/TOOL_EXECUTION_CONTRACT.md#runtime-backend-recovery) |
| Accessibility ANR repair | One background observer, one pending refresh, a 500 ms interval after each scan, and one iterative pass bounded to 256 nodes, 255 child requests, 48 levels and 120 ms before starting further requests | [Regression scope and device checks](docs/accessibility-anr-regression.md) |
| Snapshot and teaching lifecycle | Window transitions invalidate pending observations even inside the same package; teaching uses a bounded session-tagged queue and releases copied events/nodes | [PR #192](https://github.com/obieda-hussien/OmniDev-Workspace/pull/192) |
| Continuous Chat | No app-imposed Chat token/tool-call/round ceiling; provider truncation continues in the same response and long-history compaction runs off Main | [Runtime stability](docs/RUNTIME_STABILITY.md#long-chat-turns) |
| Lite isolation and OEM integration | Lite excludes Agent/Team, Accessibility, JGit, Shizuku transports and Linked Accounts; OEM actions use a separate provisioned service and AIDL contract | [Runtime and permissions](docs/RUNTIME_STABILITY.md), [OEM integration](oem/README.md) |
| Dependency baseline | Core KTX stays at 1.17.0; compatible AndroidX/Compose updates, resolved dependency security floors and build/runtime inventories are enforced in CI | [Version catalog](gradle/libs.versions.toml), [security verifier](scripts/verify_dependency_security.py) |

The accessibility repair addresses the reported `onAccessibilityEvent -> getChild` main-thread wait. A Binder call already in flight can outlast the scan budget, but stays on the observer thread. Added regression tests are distinct from a successful CI run or a sustained Infinix X689 device test; no measured device-wide speedup is claimed.

## Build from source

### Current toolchain

The build files and CI define the versions below. Use the checked-in wrapper/catalog rather than substituting an unrelated global Gradle installation.

| Component | Configured version/source |
|---|---|
| Java/JVM target | 17 |
| Gradle wrapper | 8.14.8, with configured distribution SHA-256 |
| Android Gradle Plugin | 8.13.2 |
| Kotlin Android/Compose | 2.5.0 |
| Kotlin serialization plugin | 2.5.0 |
| R8 compiler override | 9.1.29 |
| AndroidX Core KTX | 1.17.0 |
| Compose BOM | 2025.11.01 (patched 1.9 line) |
| Android compile / target / min | 36 / 36 / 24 |
| CI Android Build Tools | 35.0.0 |
| CI NDK | 27.0.12077973 |
| Native CMake | 3.22.1 |
| OmniLinkSDK | v3.0.0 |
| Room library / database schema | 2.8.5 / 24 |
| KSP / Navigation Compose | 2.3.15 / 2.9.7 |
| AndroidX WebKit | 1.17.0 |
| WhatsApp bridge | Node.js 20+ and Baileys 6.7.22 |

`gradle/libs.versions.toml` is the dependency/plugin catalog. CI environment values live in `.github/workflows/android-ci.yml`. Catalog versions and the serialization plugin are recorded exactly as configured; this table is not a claim that every combination has been built locally for this documentation change.

### Clone and initialize

```sh
git clone --recurse-submodules https://github.com/obieda-hussien/OmniDev-Workspace.git
cd OmniDev-Workspace
chmod +x gradlew
```

For an existing checkout:

```sh
git submodule update --init --recursive --depth 1
```

This snapshot declares `.gitmodules` without a tracked llama.cpp gitlink. For a native build, supply the expected source tree or allow [CMake](app/src/main/cpp/CMakeLists.txt) to fetch the pinned release `b8233`. A clean offline build therefore needs prepared dependencies. Standard disables native inference.

### Install Android SDK components

Set up JDK 17 and an Android SDK. With Android command-line tools available:

```sh
sdkmanager "platform-tools" "platforms;android-36" "build-tools;35.0.0" "cmake;3.22.1" "ndk;27.0.12077973"
```

Accept SDK licenses through the normal Android tooling and point Gradle at the SDK through `ANDROID_HOME` or a local `sdk.dir` setting. Keep `local.properties`, signing configuration and credentials out of Git. Android Studio can select a configured SDK and Gradle JDK through its project settings.

### Build your selected edition

```sh
./gradlew :app:assembleLiteDebug
./gradlew :app:assembleNormDebug
```

For Pro and OEM with the native toolchain ready, run the following tasks.

```sh
./gradlew :app:assembleProDebug
./gradlew :app:assembleOemDebug
```

For a release APK or bundle:

```sh
./gradlew :app:assembleNormRelease
./gradlew :app:bundleNormRelease
```

Select only the variants you need. Building all native/release variants is more expensive than a scoped compile/unit-test check. Typical output roots are `app/build/outputs/apk/<flavor>/<buildType>/` and `app/build/outputs/bundle/`; inspect the actual output rather than assuming a hardcoded final filename.

### OmniLink artifact resolution

The build searches Google/Maven Central, the local `ci-m2` staging repository and JitPack. CI stages the actual OmniLink Android/JVM modules with retry/backoff because transient artifact resolution can otherwise block builds.

For the same staging route locally:

```sh
bash .github/scripts/fetch-omnilink.sh
```

A missing/transient artifact is different from a Kotlin source error. Inspect which dependency/module failed and retain the tagged version. Do not replace a trusted dependency with a random binary to bypass resolution failure.

### Signing

Shared debug/release signing is optional configuration supplied through Gradle properties, environment variables or local properties. The supported names are:

| Debug signer | Release signer |
|---|---|
| `OMNI_SHARED_DEBUG_STORE_FILE` | `OMNI_SHARED_RELEASE_STORE_FILE` |
| `OMNI_SHARED_DEBUG_STORE_PASSWORD` | `OMNI_SHARED_RELEASE_STORE_PASSWORD` |
| `OMNI_SHARED_DEBUG_KEY_ALIAS` | `OMNI_SHARED_RELEASE_KEY_ALIAS` |
| `OMNI_SHARED_DEBUG_KEY_PASSWORD` | `OMNI_SHARED_RELEASE_KEY_PASSWORD` |

Do not commit private keys, passwords, local property files or base64 keystores. A release build can fall back to configured debug signing for non-Admin variants; a `Release` filename/build type alone does not prove production signing. Verify the actual certificate using Android build tools before distribution.

Trusted same-signer Omni integrations need the intended common certificate in the installed APKs. Different ordinary developer debug keys will not establish that relationship. Public launcher draft handoff remains a separate unprivileged path.

Admin release packaging requires explicit shared release credentials, or the deliberate `OMNI_ADMIN_UNSIGNED_RELEASE=true` option for internal local signing. That option is restricted to Admin release tasks. An unsigned APK must be signed before installation and cannot be treated as an already trusted Omni identity.

For detailed development workflows and validation scope, read [Development guide](docs/DEVELOPMENT.md).

## Testing and validation

### Choose checks that match the change

Documentation-only work needs link/structure/metadata validation and the repository guard. Runtime, schema, device and native changes need broader checks appropriate to their effect. A test result should always name the tested revision and scope.

| Change | Initial check | Additional evidence when applicable |
|---|---|---|
| Shared Kotlin/runtime | Compile and focused JVM tests | Relevant flavor suites and actual provider/device path |
| Tool/schema policy | Discovery/preflight/dispatch regressions | Denied/allowed tiers and backend failure behavior |
| Team scheduling | Read guard, batch ordering and steering tests | Shared-budget/dependency scenarios |
| Room entity/schema | Migration changes and upgrade checks | Open a database from the prior supported state |
| Compose UI | Kotlin compile and relevant instrumented UI tests | Small phone, keyboard, RTL and rotation |
| Wake/voice/unlock | Local policy/parsing/lifecycle tests | Real microphone, offline voice and genuine target keyguard |
| Media | Job/provider-contract/revision tests | Actual account, download, codec, gallery and cancellation |
| OmniLink | Identity/capability/payload policy tests | Both installed peers, signer mismatch/revocation and receiver refusal |
| Native inference | Native-enabled APK build | Model load/inference on the target ABI and memory tier |

### Local checks by component

```sh
python3 scripts/check_docs.py
python3 scripts/check_project_language.py
python3 scripts/public_repo_guard.py
python3 -m unittest discover -s scripts -p 'test_*.py'
(cd whatsapp-bridge && npm test)
```

The bridge suite uses local fixtures. It does not require a live account. The separate neural replay uses `bash scripts/train_contract_intents.sh` with a JDK. On the reviewed baseline, the original memory source pin has drifted. [#533](https://github.com/obieda-hussien/OmniDev-Workspace/pull/533) reviews that dependency while preserving the historical checkpoint. Check [neural CI](.github/workflows/neural-core-ci.yml) for the revision you run.

### Local unit and compile commands

A useful Standard check is:

```sh
./gradlew :app:compileNormDebugKotlin :app:testNormDebugUnitTest :app:lintNormDebug
```

Focused assistant tests can be selected explicitly:

```sh
./gradlew :app:testNormDebugUnitTest \
  --tests 'com.omnidev.workspace.data.assistant.*' \
  --tests 'com.omnidev.workspace.domain.engine.AssistantToolEligibilityTest'
```

For all edition JVM suites:

```sh
./gradlew :app:testLiteDebugUnitTest :app:testNormDebugUnitTest \
  :app:testProDebugUnitTest :app:testOemDebugUnitTest :app:testAdminDebugUnitTest
```

Tests can exercise shared code under different generated flavor identities. Passing one edition is not automatically equivalent to building/testing all five.

### Android instrumentation

With a configured emulator/device:

```sh
./gradlew :app:connectedLiteDebugAndroidTest
./gradlew :app:connectedNormDebugAndroidTest
```

The screen-assistant guide includes a targeted native-window controls command. CI's UI regression runner uses an API-30 emulator, the Lite UI test package and exported debug test captures. A Lite UI test job does not cover every Pro/Admin privileged backend or actual OEM lock widget.

### Repository security and reproducible metrics

```sh
python3 scripts/public_repo_guard.py
python3 scripts/public_repo_guard.py --history
python3 scripts/repo_metrics.py
```

The guard checks tracked files, sensitive filenames, high-confidence credential patterns, workflow hardening and optionally Git history. It avoids printing matched secret values. Passing its pattern checks is not a guarantee that no secret or vulnerability exists.

The metrics script counts tracked files and physical source lines, including comments/blanks, while separating test/production sources. It does not count generated build output or untracked files. The README and [full report](docs/REPOSITORY_STATS.md) record a fixed commit snapshot. Use `python3 scripts/repository_stats.py --ref HEAD --format markdown` for the checked-out commit, and distinguish repository metrics from a locally indexed project's `repo_stats`. Flavor-specific test roots are included.

### What a result proves

A mocked/intercepted provider test validates request construction and selected error handling, not a live billable endpoint. A focused Kotlin compile with isolated collaborators differs from an application Gradle build. An emulator test differs from the intended phone's audio, battery and SystemUI behavior.

When reporting a change, say which checks ran and what remains untested. Do not describe synthetic speech examples as a real-world accuracy result or decorative media animation as generation progress.

## CI, artifacts and signing

### Android CI stages

The main [Android CI workflow](.github/workflows/android-ci.yml) runs for configured PR/push/manual events. Its jobs are separated so their results can be inspected independently.

| Stage | Current purpose |
|---|---|
| Run Quality | Signing/delivery/toolchain helper self-checks, OmniLink staging, resolved dependency inventories/security floors, Lite/OEM/broker Kotlin compile and Lite manifest/runtime graph checks |
| Lint | Debug lint tasks across Lite, Standard, Pro, OEM and Admin |
| Tests | JVM unit tests across all five flavors |
| Release APK | Build four app editions and the OEM broker. Verify voice packaging and separately check Admin R8 entry points. |
| UI regression tests | API-30 emulator UI regressions and report/capture artifacts |
| Notification wake proof | API 30 notification test using Standard and the WhatsApp stand-in |
| Private Admin Release | Restricted branch pushes or trusted manual branch dispatch, with protected Telegram delivery |
| Pipeline Summary | Summarize stage outcomes, including skips/failures |

Native voice APK verification checks that Vosk/JNA artifacts survive release shrinking and packaging. It is distinct from actual speech recognition and microphone behavior on a device. Optional ktlint/detekt tasks are inspected if present; lint is configured with `abortOnError=false`, and optional analysis stages should not be mistaken for a strict zero-warning guarantee.

### Public artifacts versus private Admin delivery

The release artifact includes Lite, Standard, Pro, OEM and the separate OEM broker APK. Admin stays out of the public download. The workflow requests 30-day retention. Check artifact availability and signing before installation.

Private Admin delivery runs on eligible pushes to `main` or `feat/auto-free-first-model-routing`, or a trusted manual branch dispatch. Pull requests cannot trigger private delivery. The job requires successful quality, lint and release stages. An internal package can carry a failed-test warning or require local signing. Check the test result and signer independently before use.

The internal delivery helper produces a single suitable document/APK or ZIP rather than publishing an Admin APK as a public GitHub artifact. The configured destination is part of the maintainer's protected CI setup, not an end-user download channel.

### Security gate and dependency updates

The [public security gate](.github/workflows/security-gate.yml) checks the current tree and full history with a read-only checkout token. Existing actions are pinned to commit SHAs and sensitive automation has owners. Dependabot is configured for weekly GitHub Actions and Gradle updates.

Dependency updates still need review: an update can affect native packaging, the Kotlin toolchain, Android behavior or protocol compatibility. A passing repository guard does not constitute a full dependency audit. The OWASP plugin is configured with nonfatal/error-tolerant behavior and automatic updates disabled; its presence is not evidence of a continuously refreshed complete vulnerability scan.

A separate [runtime repair verification workflow](.github/workflows/repair-verification.yml) targets specific repair branches/manual runs. Its scope should not be confused with the main CI suite.

## Troubleshooting

| Symptom | Check first | Interpretation/action |
|---|---|---|
| Model request has no configured key | Providers and assigned model | Configure that provider; a different linked service credential is not a substitute |
| A listed model is rejected | Actual provider response, account/quota and model ID | Catalog presence does not prove access; do not silently switch accounts |
| A tool is missing | Edition, Add-to-chat tool policy and current catalog | Discover permitted definitions; do not invent a tool name |
| A tool exists but refuses execution | Scope, current permission/backend and action consent | Availability and authorization are separate |
| GitHub returns 404 on a known repo | GitHub Agent Access and token repository selection | The resource may be absent or hidden; listing repos does not prove that file was read |
| Git push fails | Write mode, real token rights, branch and HTTPS remote | Local write preference cannot grant GitHub permission |
| Repository search misses code | Correct scope, index coverage and query | Reindex/read the source before concluding it is absent |
| A media card waits too long | Queue/worker state and card diagnostics | Use Start now for expired unstarted work; use Check existing job for a known operation |
| Generation fails after provider acceptance | Stored operation ID and error detail | Avoid a second create request unless its effect is understood |
| Media will not play | Complete local file, format/codec and host lifecycle | Preview/storage success does not ensure a device codec can decode it |
| Wake enrollment rejects examples | Consistent positive phrase and truly different contrasts | Replace the identified sample; held-out checks are separate from training |
| Wake listening stopped after reboot | Foreground listening status and assistant role | Start the non-sticky listener explicitly after unlock |
| Arabic speech is inaccurate/heavy | Selected language, model resource use and offline voice | Test dialect/spelling on-device; English model has a smaller resource footprint |
| Main-thread stall or OS ANR while accessibility is enabled | Build revision and the blocked stack | Install a build containing PR #192; distinguish old imported exit traces from a new reproduction and follow the [regression checks](docs/accessibility-anr-regression.md) |
| Assistant appears but cannot tap | Accessibility connection, edition and genuine target window | Protected/ambiguous controls require handoff |
| Bubble minimization fails | Overlay access and actual attachment acknowledgment | Do not treat service start as a visible restoration surface |
| Unlock opens the keypad but cannot enter | Lock scopes, supported SystemUI controls and private input prerequisites | Admin/root access is not the credential; unsupported OEM widgets need manual entry |
| A remembered PIN is paused | Prior failed/interrupted attempt and authorization state | Resume locally after inspecting the failure; no automatic guessing/retry |
| A learned task stops | Checkpoint, recipe revision, target identity and expected outcome | Resolve the pending step; do not restart uncertain mutations blindly |
| A connected app is discovered but denied | Real signer, receiver consent and exact accepted capability | Manifest discovery does not authorize control |
| Google connection cancels | Installed package and signing SHA-1, Play services, registered OAuth client and selected account | Follow [Google setup](docs/GOOGLE_CONNECTION_SETUP.md) for the installed flavor |
| Notification rule wakes without a reply | Owner instruction, current notification, reply action and app identity | Inspect the rule and delivery evidence before retrying |
| Team uses one worker | Low-RAM state, memory pressure and the one-worker setting | Check [worker limits](docs/TEAM_LOW_MEMORY_ACCEPTANCE.md) before diagnosing a scheduler failure |
| WhatsApp bridge cannot connect | Same-phone loopback server, key and own number | LAN/other-recipient requests are deliberately outside this bridge |
| CI fails downloading OmniLink/CMake/NDK | Artifact/toolchain download stage and retry diagnostics | Distinguish infrastructure resolution from a source compiler error |
| Local inference library loads but inference is absent | Native build, model file and device memory | Loading the library is not proof that inference works; there is no stub fallback to blame |

For a bug report, include the edition, app revision/build, Android version, device, selected mode, relevant provider/model and a redacted reproduction. For UI issues also include phone language, orientation, keyboard state and motion settings. Never post a PIN, provider key, bot token or full private repository content. Use [Support](SUPPORT.md) and the repository's structured issue forms.

## Project layout and source navigation

### Repository roots

| Path | Contents |
|---|---|
| `app/` | Android source, resources, manifests, AIDL, native code and tests |
| `gradle/`, `gradlew`, `gradlew.bat` | Pinned wrapper and version catalog |
| `settings.gradle.kts` | Module inclusion, plugin resolution and repositories |
| `neural-core/` | JVM model training, fixtures, checkpoints and experimental evaluations |
| `neural-android/` | Optional standalone Android parity and measurement app |
| `whatsapp-stand-in/` | Synthetic notification producer for controlled Android tests |
| `oem-system-contract/`, `oem-system/`, `oem/` | AIDL library, separate broker application and ROM integration files |
| `build.gradle.kts`, `app/build.gradle.kts` | Plugins, application variants, native build, signing and dependencies |
| `.github/workflows/` | Android, repair and public security CI |
| `.github/scripts/` | Toolchain setup, dependency staging, signing/delivery and verification helpers |
| `.github/ISSUE_TEMPLATE/` | Android-focused issue intake |
| `scripts/` | Repository inventory, data preparation, model training, evaluation and CI checks |
| `docs/` | Operational feature contracts and development/maintenance guides |
| `whatsapp-bridge/` | Local Termux/Node companion bridge |
| Root technical Markdown | Architecture, policy, interoperability and historical planning |
| `LICENSE.md`, `ATTRIBUTION.md`, `THIRD_PARTY_NOTICES.md` | Licensing status, maintainer scope and dependency provenance |
| `CONTRIBUTING.md`, `SECURITY.md`, `PRIVACY.md`, `SUPPORT.md` | Contribution, reporting and data-handling guidance |

### Application entry points

The following package paths are relative to `app/src/main/java/com/omnidev/workspace/` unless a different source root is named. Other source roots use the same `java/com/omnidev/workspace/` package prefix.

| File/package | Start here for |
|---|---|
| `OmniDevApp.kt` | Application initialization and policy/service graph |
| `MainActivity.kt` | Main navigation, ingress and activity results |
| `WorkspaceChatRuntime.kt` | Construction of shared chat/assistant execution environments |
| `ui/settings/UserProfileScreen.kt`, `ProfileReferenceCard.kt` | Personalization fields and reference photo management |
| `data/model/ProfilePersonalization.kt`, `data/chatmedia/ProfileReferenceStore.kt` | Opt-out-aware prompts, private photos and consent |
| `domain/engine/MentionFocus.kt` | Turn-scoped tool/skill selection and priority hints |
| `ui/companion/` | Little Omni artwork, motion, moods, learning and checkpoints |
| `ui/chat/ChatViewModel.kt` | Conversation send/replay, selected mode, tools and approvals |
| `domain/engine/AgentPipeline.kt` in `agent/` | Agent loop, context, tool proposals and bounded recovery; Lite has a separate implementation boundary |
| `domain/engine/SwarmOrchestrator.kt` in `team/` | Coordinator/worker planning and team evidence; `noTeam/` supplies the disabled boundary |
| `data/tools/CompositeToolManager.kt` in `advanced/` or `lite/` | Flavor-specific tool aggregation and dispatch |
| `data/tools/TierToolGate.kt` | Current tier/chat catalog filtering and dispatch denial |
| `core/policy/TierPolicy.kt` | Edition-level capability contract |
| `data/db/OmniDevDatabase.kt` | Current schema, entities and migration registration |
| `data/network/CompletionService.kt` | Completion transport, streaming and local routing |
| `registry/ModelRegistry.kt` | Model catalog/metadata |
| `data/repo/` | Scope indexing and local code context |
| `data/routines/` | Learned-task models, storage, runner and teaching |
| `data/chatmedia/` | Media clients, persistent work and failure handling |
| `data/assistant/`, `ui/assistant/` | Screen sessions, voice, wake, private access and window controls |
| `data/ipc/` | OmniLink services, identity/capability policy and payload handling |
| `data/mcp/` | MCP transport/configuration |
| `data/routing/`, `data/network/AutoModelPinStore.kt` | Model selection and conversation affinity |
| `domain/taskstate/`, `domain/planning/` | Persistent task state, recovery and dependency checks |
| `data/autopilot/`, `domain/autopilot/` | Background triggers, watch policies and reply checks |
| `data/vault/` | Private records, grants and fill policies |
| `ui/motion/`, `ui/analytics/`, `ui/brain/` | Presentation policy, usage analytics and knowledge inspection |

### Source sets

| Source root | Purpose |
|---|---|
| `app/src/main/` | Shared application code/resources/manifests |
| `app/src/lite/`, `norm/`, `pro/`, `oem/`, `admin/` | Flavor-specific policies and manifest changes |
| `app/src/advanced/`, `agent/`, `team/` | Advanced tools, Agent and Team implementation groups |
| `app/src/liteNorm/` | Shared consumer-tier code |
| `app/src/noOem/`, `noShizuku/`, `noTeam/` | Flavor boundaries without the corresponding backend |
| `app/src/shizuku/` | Pro/Admin Shizuku implementation |
| `app/src/proOem/`, `proOemAdmin/` | Shared native/privileged implementation groups |
| `app/src/main/aidl/` | Binder contracts; package/signature identity determines compatibility |
| `app/src/main/cpp/` | JNI/native integration and configured llama.cpp source path |
| `app/src/main/assets/agent-skills/` | Bundled prompt-skill guidance |
| `app/src/test/`, `testAdvanced/`, `testAgent/`, `testTeam/` | Common and flavor-specific JVM tests |
| `app/src/androidTest/` | Android/Compose/device-dependent tests |

A similarly named AIDL file is not automatically a duplicate. Check its package, signature and callers before consolidating protocol code. Flavor source movement should be validated in the affected build variants.

## Documentation map

Some historical technical documents are in Arabic. This README and the new contribution/security/privacy/development/maintenance files provide English entry points; existing historical material retains its original language and provenance.

| Goal | Document |
|---|---|
| Build, develop and choose validation scope | [Development guide](docs/DEVELOPMENT.md) |
| Submit code or documentation | [Contributing](CONTRIBUTING.md) |
| Get help or file a useful issue | [Support](SUPPORT.md) |
| Report a vulnerability | [Security policy](SECURITY.md) |
| Understand local/external data boundaries | [Privacy](PRIVACY.md) |
| Understand licensing and third-party provenance | [Licensing status](LICENSE.md), [Attribution](ATTRIBUTION.md), [Third-party notices](THIRD_PARTY_NOTICES.md) |
| Verify provider fallback and interruptions | [Automatic selection](docs/AUTO_MODEL_ROUTING.md), [offline recovery replay](docs/OFFLINE_RECOVERY_REPLAY.md) |
| Evaluate bundled and experimental models | [Neural training](docs/NEURAL_DECISION_TRAINING.md), [contract intents](docs/CONTRACT_INTENT_TRAINING.md), [Android verification](docs/NEURAL_ANDROID_VALIDATION.md) |
| Review service permissions | [Google setup](docs/GOOGLE_CONNECTION_SETUP.md), [scoped approvals](docs/SCOPED_AUTOMATIC_APPROVALS.md), [browser sign-in](docs/browser-secure-sign-in.md) |
| Configure event triggers | [Notification watches](docs/AUTOPILOT_EVENT_TASKS.md), [bot rules](docs/TELEGRAM_AUTOPILOT_PILOT.md), [YouTube watch](docs/AUTOPILOT_YOUTUBE_WATCH.md) |
| Navigate the current application | [Project files](docs/PROJECT_FILES.md), [Mental map](MENTAL_MAP.md) |
| Understand architecture | [Project architecture](PROJECT_ARCHITECTURE.md) |
| Understand AUTO/routing/outcomes | [Decision engine](DECISION_ENGINE.md) |
| Understand actual tool contracts | [Tool execution contract](docs/TOOL_EXECUTION_CONTRACT.md) |
| Use the floating assistant | [Screen assistant](docs/SCREEN_ASSISTANT.md), [Assistant design](docs/floating-assistant-design.md) |
| Personalize replies and generated likeness | [Profile and reference photos](docs/PROFILE_PERSONALIZATION.md) |
| Direct a turn toward tools/skills | [Chat mentions](docs/chat-mentions.md) |
| Configure the locally learning companion | [Virtual companion](docs/virtual-companion.md) |
| Configure device access | [Device access](DEVICE_ACCESS.md) |
| Configure sensitive lock/unlock behavior | [Device lock access](docs/DEVICE_LOCK_ACCESS.md) |
| Enroll/start local voice | [Hi Omni](docs/HI_OMNI_LOCAL_WAKE.md) |
| Learn/replay reviewed tasks | [Learned tasks](docs/LEARNED_TASKS.md) |
| Correct an active run | [Live agent steering](docs/LIVE_AGENT_STEERING.md) |
| Configure media and inspect recovery | [Chat media and unlock recovery](docs/CHAT_MEDIA_AND_UNLOCK_RECOVERY.md) |
| Inspect conversation recall | [Chat history recall](CHAT_HISTORY_RECALL.md) |
| Review Android notification/alarm limits | [Notification/alarm tools](NOTIFICATION_ALARM_TOOLS.md) |
| Connect Omni apps | [OmniLink v3](OMNILINK_V3_INTEGRATION.md), [Link protocol](LINK_PROTOCOL.md) |
| Integrate launcher handoff/control | [Launcher integration](docs/LAUNCHER_INTEGRATION.md) |
| Pair Telegram or run WhatsApp locally | [Telegram](TELEGRAM_INTEGRATION.md), [WhatsApp bridge](whatsapp-bridge/README.md) |
| Diagnose accessibility stalls and ANRs | [Accessibility ANR regression](docs/accessibility-anr-regression.md) |
| Understand Lite/OEM permissions, continuous Chat and recovery | [Runtime stability](docs/RUNTIME_STABILITY.md), [OEM integration](oem/README.md) |
| Reproduce repository statistics and tool counts | [Repository statistics](docs/REPOSITORY_STATS.md), [Tool and skill catalog](docs/TOOL_AND_SKILL_CATALOG.md) |
| Review motion/performance behavior | [UI performance](UI_PERFORMANCE.md), [Chat experience](docs/chat-experience.md) |
| Understand keyboard/model-selection changes | [Chat keyboard and model selection](docs/chat-keyboard-and-model-selection.md) |
| Review proposed modularization | [Modularization roadmap](MODULARIZATION_ROADMAP.md) |
| Review long-term vision | [Vision and roadmap](OMNIDEV_VISION_AND_ROADMAP.md) |
| Maintain description/topics/labels | [Repository maintenance](docs/REPOSITORY_MAINTENANCE.md) |

Numbered integration prompts (`00_INTEGRATION_ORDER.md`, `01_...` through `08_..._PROMPT.md`) are planning/history material. They are not proof that every proposed ecosystem feature is implemented. Validate those proposals against current code and runtime contracts before using them as an implementation specification.

## Current limits and development directions

### Current boundaries

- The application is actively developed, with feature/device acceptance coverage that varies by subsystem.
- The app shares code across flavors. The OEM broker, contract, neural experiments and notification stand-in have separate build boundaries.
- Tool preflight prevents many interface errors, but cannot prove user-intent correctness or backend availability.
- Model availability, quotas, prices and capabilities belong to the selected provider/account.
- Native inference needs the real submodule/native implementation, a compatible model and enough memory.
- Local wake detection is experimental acoustic matching, not secure voice authentication or a measured accuracy claim.
- Lock-screen operation depends on supported genuine Android/OEM controls and explicit authenticated consent.
- A reviewed semantic recipe can survive moved controls, but arbitrary redesigns/hidden state can force a checkpoint.
- Repository/history retrieval is bounded and can miss relevant evidence.
- External side effects, messaging delivery and accepted provider jobs are not generally exactly-once or reversible.
- Background scheduling and audio capture remain subject to Android/OEM lifecycle restrictions.
- Some dependency/tooling checks are advisory/nonfatal rather than strict vulnerability or zero-warning gates.
- Performance policies are implemented, but universal device benchmarks are not published.
- Original project material is proprietary. Public hosting cannot prevent source cloning, downloading or on-platform forking; access controls protect the upstream project and its secrets, not the confidentiality of published source.

### Documented development directions

The architecture/vision documents discuss further module separation, stronger physical dependency isolation, expanded measured device/provider evaluation and additional interoperability workflows. Treat them as development directions with individual prerequisites, not announced shipped capabilities or guaranteed release dates.

Authorized development priorities include reproducible low-memory/RTL/device reports, real native/backend acceptance evidence, migration/permission regressions, clearer integration contracts and fixes that retain the established tier/scope/identity boundaries.

## Contributing, support and repository maintenance

Development is limited to the owner and expressly authorized collaborators/integrations. New PRs and issues are restricted to collaborators in GitHub settings; this is not an open contribution program. Read [CONTRIBUTING.md](CONTRIBUTING.md) before authorized changes. Keep contributions scoped to a concrete behavior, preserve third-party notices, run relevant checks and disclose validation limits. Changes to protocol identity, credential input, permission handling, signing and background delivery deserve explicit review.

Authorized collaborators use the issue forms for reproducible bugs and feature proposals, and the PR template for concrete problem/behavior/validation information. Consult [SUPPORT.md](SUPPORT.md) for diagnostic details and the private vulnerability-reporting route in [SECURITY.md](SECURITY.md).

The repository identity and intended metadata are versioned in `.github/repository-metadata.json`. [Repository maintenance](docs/REPOSITORY_MAINTENANCE.md) explains how to inspect/apply the description, topics and issue-label taxonomy. File changes do not automatically update GitHub's About panel or repository labels; those are separate API/UI settings.

Authorized contributors should read [AGENTS.md](AGENTS.md) before editing. Claim one area, check existing pull requests, list the affected files and include reproducible test evidence. The coordinating reviewer handles integration. Keep signing material and account data out of source control.

## Ownership, licensing and acknowledgments

OmniDev Workspace development and Omni integration maintenance are attributed to **Abdelrahman Hussein / Obieda**. That credit does not transfer ownership of upstream applications, protocols, libraries or models, and does not imply endorsement by their maintainers.

Original Workspace material is **proprietary, with all rights reserved** by its applicable rights holders. [LICENSE.md](LICENSE.md) records the permissions boundary. GitHub viewing/on-platform forking rights and separately licensed third-party components retain their applicable terms; this notice cannot override them. Public source can be copied technically, so no copyright notice or upstream rule is described as an anti-clone guarantee.

OmniLinkSDK has its own license/notices. The llama.cpp sources, Vosk/JNA, Android/Jetpack components, JGit, networking libraries and the WhatsApp bridge dependencies retain their respective licenses. Downloaded model weights may have terms distinct from the inference library. Connected projects such as the Lawnchair/AOSP-derived Omni Launcher and AndroidIDE keep their own authorship and licensing.

Keep original notices and review [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md) when changing dependencies or redistributing binaries. The dependency guide is a starting inventory, not an assertion that every transitive license obligation has been automatically audited.
