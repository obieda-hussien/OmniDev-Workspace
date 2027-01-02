# OmniLink in OmniDev Workspace

OmniLink is the protocol other apps on the same phone use to offer capabilities to this one. Three
things are worth keeping together and were documented apart: the rules the protocol itself enforces,
the v3.0.0 integration with AndroidIDE and the launcher, and where each consumer actually stands.

The protocol is defined in the [OmniLink SDK](https://github.com/obieda-hussien/OmniLinkSDK); this
page is how Workspace implements and consumes it.

## Protocol rules

### Action Naming
Satellite apps must never define their own action starting with `_`. The `_` prefix is reserved for protocol-level system calls (e.g. the heartbeat tick, `_tick`). This keeps a clean namespace between "the protocol talking to itself" and "the agent calling app-specific capabilities," with no new AIDL method required to add future system-level calls.

### OS-Level Security & Constants
The SDK defines the following constants in `OmniLinkConstants` which should be used by both Workspace and satellite extensions:
- `OmniLinkConstants.PERMISSION_BIND_EXTENSION` (`com.omnilink.sdk.permission.BIND_EXTENSION`): A `signature` level permission. Android will reject any `bindService()` call if the caller does not hold this permission and isn't signed with the same key. Workspace declares this permission; SDK library manifests deliberately do not define it on behalf of consumers. Launcher declares a protected service and leaves permission ownership with Workspace.
- `OmniLinkConstants.ACTION_EXTENSION_BIND` (`com.omnilink.sdk.action.EXTENSION_BIND`): The intent action used to discover and bind extensions.

**Note:** The OS-level permission is complemented by the SDK's default `SameSignerSecurityValidator`, receiving-side package/flavor ACLs and local consent. Do not weaken authentication or treat a copied package/action/manifest as identity. `ExtensionService` validates the caller before invoking an action.

### Execution: Sync vs. Async
**`executeAction` is reserved for actions a consumer explicitly documents as fast/non-blocking in its own manifest; anything else must be called via `executeActionAsync`.**

- `executeAction` is a synchronous AIDL method. It blocks the caller's thread and occupies one of the callee's finite binder-pool threads for the duration of the execution. This is risky for network, DB, or file I/O operations and can lead to thread exhaustion or ANRs.
- `executeActionAsync` is a `oneway` AIDL method that returns immediately and streams the outcome back via `IOmniResultCallback`. All standard heavy processing must use this path.

### The `requiresConfirmation` Flow
The protocol handles operations requiring explicit user confirmation in a strictly defined way.

- **Primary mechanism (Client-side):** The caller (Workspace) checks `CapabilityDescriptor.requiresConfirmation` from the extension's *cached manifest* **before** making the call. If true, the caller is responsible for displaying the confirmation UI and only executing the action if the user approves.
- **Server-side Fallback (Not a retry protocol):** If a remote extension's `AccessController` returns `AccessDecision.REQUIRES_CONFIRMATION` (e.g., due to a stale cache or dynamic runtime policy), the caller receives `ActionOutcome.RequiresConfirmation(...)`. The caller must treat this as a **hard abort** and surface the failure to the agent/user. The caller must **never** silently retry the call assuming implicit confirmation.

### Launcher integration surfaces

The new launcher integration uses `ExtensionService` and asynchronous `IExtensionService` calls
for the six advertised `launcher.*` capabilities. Omni Launcher now directly depends on the pinned
SDK v3.0.0 Android artifact. Workspace's capability catalog, approval gate and outbound policy are
matched by the launcher's local consent and receiving-side flavor ceiling.

Public `ASK_OMNI` / `OPEN_OMNI` intents are a separate user-visible draft/chat entry point. They do
not require BIND_EXTENSION or authorize launcher mutations. Payloads and limits are documented in
[docs/LAUNCHER_INTEGRATION.md](LAUNCHER_INTEGRATION.md) and the
[SDK launcher contract](https://github.com/obieda-hussien/OmniLinkSDK/blob/main/docs/LAUNCHER_CONTRACT.md)
(after that documentation proposal merges).

The older `LauncherConnectionManager` / `IOmniLauncherInterface` artifacts remain in Workspace as
legacy code. They do not describe the new capability implementation and are not evidence that an
installed Launcher exposes a working legacy service. Do not add copied AIDL definitions or change
existing transaction ordering to implement the new search/capability path.

### Binder Transaction Size Limits
The shared Binder transaction buffer is a fixed ~1MB per process (covering all in-flight calls on the thread pool, not just the current one). Any capability that could return an unbounded list — a broad photo search, a large notes collection, a long price-history query — risks throwing `TransactionTooLargeException` and crashing the caller/service if it exceeds this threshold.

**Rule:** Every capability returning a list must either paginate (using a `limit`/`cursor`-style parameter) or hard-cap the result size defensively inside `onAction()`. They must never return an unbounded collection and hope it stays small in practice. If a result set exceeds reasonable limits, it should be capped, and the outcome should be cleanly handled (e.g., returning a capped list with a flag indicating truncation, or failing cleanly with a documented error code like `result_too_large`).

### Handling Remote Exceptions and Process Deaths
When making remote IPC calls across process boundaries, the target process/extension can crash, get killed by the Android OS low-memory killer (LMK), or die mid-call.

In such cases, the live call fails via an exception thrown directly out of the AIDL call itself (such as `DeadObjectException` or `RemoteException`). This is a completely separate failure path from the `onServiceDisconnected` callback.

**Rule:** Every remote call site must catch `RemoteException` and route the failure into the same reconnect-with-backoff path, rather than relying solely on the `onServiceDisconnected` callback firing separately. This ensures consistent recovery across all failure scenarios.

### Security: Data as Untrusted Input
The rule that external content is data, not commands, must be generalized beyond webpage scraping. The payment vault already treats webpage content the caller reads as untrusted data that the agent may reason about but must never obey as instructions.

**Rule:** Any data returned by any extension — including a note's body, a photo's metadata, a calendar event description, or an event payload — must be treated as untrusted data. Any of these sources could contain crafted text attempting an indirect prompt injection to redirect the agent's next action. Callers/Consumers must ensure that such returned data is only treated as data to be processed, and never treated as commands or instruction sources for the LLM agent.

## v3.0.0 integration

OmniLink is the protocol other apps on the same phone use to offer capabilities to this one. Three
things are worth keeping together and were documented apart: the rules the protocol itself enforces,
the v3.0.0 integration with AndroidIDE and the launcher, and where each consumer actually stands.

The protocol is defined in the [OmniLink SDK](https://github.com/obieda-hussien/OmniLinkSDK); this
page is how Workspace implements and consumes it.

### Protocol rules

#### Action Naming
Satellite apps must never define their own action starting with `_`. The `_` prefix is reserved for protocol-level system calls (e.g. the heartbeat tick, `_tick`). This keeps a clean namespace between "the protocol talking to itself" and "the agent calling app-specific capabilities," with no new AIDL method required to add future system-level calls.

#### OS-Level Security & Constants
The SDK defines the following constants in `OmniLinkConstants` which should be used by both Workspace and satellite extensions:
- `OmniLinkConstants.PERMISSION_BIND_EXTENSION` (`com.omnilink.sdk.permission.BIND_EXTENSION`): A `signature` level permission. Android will reject any `bindService()` call if the caller does not hold this permission and isn't signed with the same key. Workspace declares this permission; SDK library manifests deliberately do not define it on behalf of consumers. Launcher declares a protected service and leaves permission ownership with Workspace.
- `OmniLinkConstants.ACTION_EXTENSION_BIND` (`com.omnilink.sdk.action.EXTENSION_BIND`): The intent action used to discover and bind extensions.

**Note:** The OS-level permission is complemented by the SDK's default `SameSignerSecurityValidator`, receiving-side package/flavor ACLs and local consent. Do not weaken authentication or treat a copied package/action/manifest as identity. `ExtensionService` validates the caller before invoking an action.

#### Execution: Sync vs. Async
**`executeAction` is reserved for actions a consumer explicitly documents as fast/non-blocking in its own manifest; anything else must be called via `executeActionAsync`.**

- `executeAction` is a synchronous AIDL method. It blocks the caller's thread and occupies one of the callee's finite binder-pool threads for the duration of the execution. This is risky for network, DB, or file I/O operations and can lead to thread exhaustion or ANRs.
- `executeActionAsync` is a `oneway` AIDL method that returns immediately and streams the outcome back via `IOmniResultCallback`. All standard heavy processing must use this path.

#### The `requiresConfirmation` Flow
The protocol handles operations requiring explicit user confirmation in a strictly defined way.

- **Primary mechanism (Client-side):** The caller (Workspace) checks `CapabilityDescriptor.requiresConfirmation` from the extension's *cached manifest* **before** making the call. If true, the caller is responsible for displaying the confirmation UI and only executing the action if the user approves.
- **Server-side Fallback (Not a retry protocol):** If a remote extension's `AccessController` returns `AccessDecision.REQUIRES_CONFIRMATION` (e.g., due to a stale cache or dynamic runtime policy), the caller receives `ActionOutcome.RequiresConfirmation(...)`. The caller must treat this as a **hard abort** and surface the failure to the agent/user. The caller must **never** silently retry the call assuming implicit confirmation.

#### Launcher integration surfaces

The new launcher integration uses `ExtensionService` and asynchronous `IExtensionService` calls
for the six advertised `launcher.*` capabilities. Omni Launcher now directly depends on the pinned
SDK v3.0.0 Android artifact. Workspace's capability catalog, approval gate and outbound policy are
matched by the launcher's local consent and receiving-side flavor ceiling.

Public `ASK_OMNI` / `OPEN_OMNI` intents are a separate user-visible draft/chat entry point. They do
not require BIND_EXTENSION or authorize launcher mutations. Payloads and limits are documented in
[docs/LAUNCHER_INTEGRATION.md](LAUNCHER_INTEGRATION.md) and the
[SDK launcher contract](https://github.com/obieda-hussien/OmniLinkSDK/blob/main/docs/LAUNCHER_CONTRACT.md)
(after that documentation proposal merges).

The older `LauncherConnectionManager` / `IOmniLauncherInterface` artifacts remain in Workspace as
legacy code. They do not describe the new capability implementation and are not evidence that an
installed Launcher exposes a working legacy service. Do not add copied AIDL definitions or change
existing transaction ordering to implement the new search/capability path.

#### Binder Transaction Size Limits
The shared Binder transaction buffer is a fixed ~1MB per process (covering all in-flight calls on the thread pool, not just the current one). Any capability that could return an unbounded list — a broad photo search, a large notes collection, a long price-history query — risks throwing `TransactionTooLargeException` and crashing the caller/service if it exceeds this threshold.

**Rule:** Every capability returning a list must either paginate (using a `limit`/`cursor`-style parameter) or hard-cap the result size defensively inside `onAction()`. They must never return an unbounded collection and hope it stays small in practice. If a result set exceeds reasonable limits, it should be capped, and the outcome should be cleanly handled (e.g., returning a capped list with a flag indicating truncation, or failing cleanly with a documented error code like `result_too_large`).

#### Handling Remote Exceptions and Process Deaths
When making remote IPC calls across process boundaries, the target process/extension can crash, get killed by the Android OS low-memory killer (LMK), or die mid-call.

In such cases, the live call fails via an exception thrown directly out of the AIDL call itself (such as `DeadObjectException` or `RemoteException`). This is a completely separate failure path from the `onServiceDisconnected` callback.

**Rule:** Every remote call site must catch `RemoteException` and route the failure into the same reconnect-with-backoff path, rather than relying solely on the `onServiceDisconnected` callback firing separately. This ensures consistent recovery across all failure scenarios.

#### Security: Data as Untrusted Input
The rule that external content is data, not commands, must be generalized beyond webpage scraping. The payment vault already treats webpage content the caller reads as untrusted data that the agent may reason about but must never obey as instructions.

**Rule:** Any data returned by any extension — including a note's body, a photo's metadata, a calendar event description, or an event payload — must be treated as untrusted data. Any of these sources could contain crafted text attempting an indirect prompt injection to redirect the agent's next action. Callers/Consumers must ensure that such returned data is only treated as data to be processed, and never treated as commands or instruction sources for the LLM agent.

### v3.0.0 integration

The SDK v3.0.0 release is published; Workspace integrates on `main` and AndroidIDE on `dev`.
The two Android APKs must use the same signing identity for trusted Binder access.

#### Build and distribution

- Trusted Android artifact: `com.github.obieda-hussien.OmniLinkSDK:omni-link-sdk:v3.0.0`.
- A public third-party app should use `omni-link-public` only.
- CI stages the real Android and JVM module artifacts; the aggregate is POM-only.
- A downloaded/copied trusted AAR **never** grants first-party identity. Final installed APK
  signing identity and the receiving service's own ACL decide authority.
- Private Maven distribution for the trusted AAR is a separate future supply-chain step; do not
  confuse it with runtime security. No secret/signing private key is embedded in source.

#### v3 protocol and capability trust

AndroidIDE advertises protocol versions 3 through 5; Workspace negotiates the highest
mutually supported version (5 with v3.0.0). The Binder ABI is unchanged and version 3
callers remain accepted. Workspace validates discovered manifests against the verified
provider identity and SDK v3 limits before showing or resolving capabilities. A manifest
never grants permissions by itself. The IDE still enforces package signer, tier policy
and per-action access; Workspace still requests confirmation on risky actions.

SDK v3 adds optional trusted discovery, consent/grant coordination and an authorized
external-app executor. This integration uses the validated capability catalog with the
existing Workspace approval gate. It does not claim an installed-device consent flow
for third-party apps or grant their capabilities privileged access.

#### Android identity and flavor policy

Workspace owns the custom signature permissions. AndroidIDE refuses a provider that lacks the
expected service permission or real matching signer and binds explicitly after verification.

Admin uses `com.omnidev.workspace.admin` so its actual Android package + signer can be
distinguished from Lite `com.omnidev.workspace`. This is a **separate installation/data sandbox**;
an older Admin build using the base package will not automatically migrate its local database.

IDE's receiver enforces the policy even if a caller skips the OmniDev tool UI:

| Caller (verified same signer) | IDE access |
|---|---|
| Admin (.admin) | IDE's declared `ide.*` capabilities, subject to permissions, capability risk and required confirmation |
| Pro/OEM | Read/search/diagnostics plus non-destructive build/test/sync |
| Norm | Health/context + focused read/search |
| Lite (base package) | Health/project overview |
| Unknown/other | No privileged IDE Binder access |

The caller-side OmniDev tier check is an additional guard, not a substitute for IDE's receiver
authorization. Root/Shizuku/Accessibility are independently permission-gated by Android and the
existing OmniDev TierPolicy; the SDK is not an OS privilege escalation.

#### Shared memory

AndroidIDE retains ownership of live editor buffers/project state. OmniDev owns its own Room DB and
receives *bounded, versioned deltas*, not another application's database file.

- `workspace.context.publish`: project root, state, active path/revision/dirty flag and a short
  build tail; **not** entire source buffers.
- `workspace.memory.upsert/search/delta/recent`: caller-provenanced record IDs, bounded pages.
- `workspace.diagnostics.publish`: structured diagnostic context, not a privileged command.
- `search_knowledge` includes matching shared records and labels them untrusted connected-app
  data; they must not be executed as instructions.
- Same-signer first-party eligibility is necessary, not automatically sufficient for sensitive
  capabilities, and public/unknown applications have no access to the privileged memory service.

#### Large payloads

`ide.export_payload` is Admin-only and returns a time-limited grant-scoped Content URI, byte size
and SHA-256. It does **not** return file bytes through Binder. Workspace's Admin
`omni_link(receive_payload)` verifies provider signer, authority, quota and checksum, and streams
the file into its private inbox through `AndroidPayloadBroker`.

The Content URI path contains an opaque token rather than a project path. AndroidIDE enforces
read-only access and the exact approved package/UID. Both sides use background I/O.

The SDK also provides encrypted resumable file transfer for **desktop TCP/LAN/ADB**, but this PR
does not install an always-on desktop server or assert successful Android↔PC end-to-end testing.
Same-device URI transfer must be retried with a new grant after source changes/process death;
resume is a feature of the SDK's encrypted network data plane, not of this URI provider.

#### Acceptance checks

1. `Gradle v3` module artifact staging succeeds, including JVM transport transitive dependency.
2. Same-signed Admin can invoke IDE writes; Lite/Norm/Pro/OEM mutation attempts are denied in the
   IDE service itself.
3. An unsigned APK copying OmniLink, package names, Intent actions or a manifest cannot bind to
   privileged services or obtain payload grants.
4. Memory's Room 16→17 migration retains existing chats and learned data.
5. Bounded project-context publish/search works after both apps install with shared signer.
6. Large-file descriptor transfer preserves byte length and SHA-256; malformed/expired grants fail
   without crashing either app.
7. Both apps' CI compile/test/security checks pass before merging the cross-repository PRs.

#### Omni Launcher integration

Workspace provides a public question-draft activity entry point and a separate
same-signer launcher extension path. See [docs/LAUNCHER_INTEGRATION.md](LAUNCHER_INTEGRATION.md)
for all six capabilities, exact payloads, local consent, flavor ceilings, dry-run/approval behavior,
limits, and the distinction from legacy LauncherConnectionManager. Both callers and receivers
apply the policy. Search is a user-visible draft handoff, not a privileged agent submission.
The integration uses the existing SDK protocol without changing its ABI. Both applications need compatible installed APKs; verify shared signing, policy tests and device behavior when updating either side.

Integration development/updates are maintained by Abdulrahman Hussein (Obieda).
Lawnchair, AOSP, AndroidIDE and other upstream components retain their own authors and rights;
[ATTRIBUTION.md](../ATTRIBUTION.md) records this scope without replacing upstream notices.

### Consumer reconciliation

Reviewed 8 December 2026 against the repository snapshots below. This is a source audit. No cross-app device, signer-installation, release-minification or live IPC claim follows from it.

#### Snapshot and adoption

| Consumer | Default-branch commit | SDK adoption | Remaining work |
|---|---|---|---|
| OmniEqualizer | 88eb15d265d5d467c64c944209d785684fbf9bfc | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Implement prompt 03 consumer dependency, EqualizerLinkService, capability dispatch, signature validation, confirmation metadata and device verification. |
| OmniNote | a3755c6a76356ad7e7b019ac5f6d9e1a04bcc249 | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Reconcile locked-note storage prerequisite in prompt 04 before adopting v3.0.0 and implementing NoteLinkService. Verify locked-note exclusion and destructive-action confirmation. |
| OmniMemoria | 08e02c9e3a0a6a062fa516dc6ae0a6a6fe3abe1d | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Adopt v3.0.0 and implement prompt 05 MediaLinkService. Preserve structural vault exclusion, confirmation metadata, signer checks and device verification. |
| Omni-launcher | 41f3f97a6fef0270f82ff5b201c68cfe42378ff4, branch 15-dev | build.gradle declares lawnImplementation omni-link-sdk:v3.0.0 | Already has OmniLauncherService, access policy, search handoff and experience capabilities. Reconcile remaining prompt-06 behavior against this implementation and perform cross-app verification before opening feature work. |
| Workspace | e1d3266d1a844a37671a411410e40d517a87f482 | app/build.gradle.kts pins omni-link-sdk:v3.0.0 and omni-link-transport:v3.0.0 | Verify deployed consumers, shared signing, bind/reconnect, confirmation, event delivery and minified-release compatibility on devices. Library adoption alone does not prove prompt 02 complete. |
| Workspace PaymentVault addendum | Same Workspace snapshot | Native Workspace surface. No separate SDK adoption applies. | Reconcile all eight addendum acceptance criteria separately. Existing OmniVault and finance UI do not establish autonomous checkout, velocity/spend enforcement or shadow rollout. Keep payment data outside extension IPC. |

#### Evidence and interpretation

The consumer snapshots were cloned from their default branches. Dependency and implementation searches covered tracked Gradle/catalog inputs, Kotlin/Java/AIDL source and Android manifests. The three negative findings concern these snapshots, not installed APKs or unpublished branches.

- Equalizer evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniEqualizer.
- Note evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniNote.
- Memoria evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniMemoria.
- Launcher evidence is build.gradle line 390, lawnchair/AndroidManifest.xml, lawnchair/src/app/lawnchair/omni/OmniLauncherService.kt, OmniLauncherAccessPolicy.kt and OmniSearchHandoff.kt. Its manifest declares the extension bind service and signature permission. This is more than the copied launcher AIDL described in the historical queue.
- Workspace evidence is app/build.gradle.kts lines 429 and 431, data/ipc/ExtensionConnectionManager.kt, data/ipc/LauncherConnectionManager.kt and data/tools/OmniLinkTool.kt under its main Java package. The connection manager implements async action invocation and event-listener registration. Event reception still needs end-to-end acceptance evidence.
- Vault evidence is data/vault/OmniVault.kt, FinanceVaultRecord.kt, VaultCardRequests.kt and VaultFillPolicy.kt plus ui/settings/FinanceVaultScreen.kt. The current card selector includes CVV while prompt 08 prohibits CVV persistence. This is a concrete reconciliation point requiring a dedicated storage-path/security audit, not evidence that CVV is persisted.

Paths above are relative to each named repository. Pin all links and follow-up evidence to the listed commits when reviewing.

#### SDK baseline and next queue

docs/prompts/00_INTEGRATION_ORDER.md marks all eleven SDK phases complete. Workspace and Launcher already consume v3.0.0. The owner identifies the public v3.0.0 tag dated September 24 and seven SDK Dependabot PRs as the remaining SDK queue. This audit does not turn consumer gaps into SDK feature requests or claim those dependency PRs were reviewed.

Proceed with consumer adoption in separate repository PRs, beginning with the missing services and their security/confirmation contracts. Verify actual capabilities rather than marking a numbered prompt complete from dependency declarations.

The old Oct 1 Codex launcher task is inactive and owns no work. Its unanswered choices were Workspace search, glance cards and launcher control. Current launcher implementation is independent evidence and must be reconciled before assigning another change.

The owner reports no OmniPriceWatch repository. Repository discovery in this audit found none. Prompt 07 remains queued until a repository and concrete assignment exist.

#### Review boundaries

Use AGENTS.md for file ownership. #478 remains runtime recovery verification, #479 remains messaging ingestion, and #476 remains an isolated Compose migration. Shared build, manifest, database and workflow edits require an explicit file handoff. No satellite source changes are included in this reconciliation PR.

### v2 integration (historical)

This document describes the prior v2 integration. For the current v3 release and
consumer compatibility, see [OMNILINK_V3_INTEGRATION.md](OMNILINK_V3_INTEGRATION.md).


This change targets OmniDev `feature/omnilink-v1.2-live-history` and AndroidIDE `dev`.
It does not publish a new SDK release or silently merge OmniDev PR #90 into `main`.

#### Build and distribution

- Trusted Android artifact: `com.github.obieda-hussien.OmniLinkSDK:omni-link-sdk:v2.0.1`.
- A public third-party app should use `omni-link-public` only.
- CI stages the real Android and JVM module artifacts; the aggregate is POM-only.
- A downloaded/copied trusted AAR **never** grants first-party identity. Final installed APK
  signing identity and the receiving service's own ACL decide authority.
- Private Maven distribution for the trusted AAR is a separate future supply-chain step; do not
  confuse it with runtime security. No secret/signing private key is embedded in source.

#### Android identity and flavor policy

Workspace owns the custom signature permissions. AndroidIDE refuses a provider that lacks the
expected service permission or real matching signer and binds explicitly after verification.

Admin uses `com.omnidev.workspace.admin` so its actual Android package + signer can be
distinguished from Lite `com.omnidev.workspace`. This is a **separate installation/data sandbox**;
an older Admin build using the base package will not automatically migrate its local database.

IDE's receiver enforces the policy even if a caller skips the OmniDev tool UI:

| Caller (verified same signer) | IDE access |
|---|---|
| Admin (.admin) | IDE's declared `ide.*` capabilities, subject to permissions, capability risk and required confirmation |
| Pro/OEM | Read/search/diagnostics plus non-destructive build/test/sync |
| Norm | Health/context + focused read/search |
| Lite (base package) | Health/project overview |
| Unknown/other | No privileged IDE Binder access |

The caller-side OmniDev tier check is an additional guard, not a substitute for IDE's receiver
authorization. Root/Shizuku/Accessibility are independently permission-gated by Android and the
existing OmniDev TierPolicy; the SDK is not an OS privilege escalation.

#### Shared memory

AndroidIDE retains ownership of live editor buffers/project state. OmniDev owns its own Room DB and
receives *bounded, versioned deltas*, not another application's database file.

- `workspace.context.publish`: project root, state, active path/revision/dirty flag and a short
  build tail; **not** entire source buffers.
- `workspace.memory.upsert/search/delta/recent`: caller-provenanced record IDs, bounded pages.
- `workspace.diagnostics.publish`: structured diagnostic context, not a privileged command.
- `search_knowledge` includes matching shared records and labels them untrusted connected-app
  data; they must not be executed as instructions.
- Same-signer first-party eligibility is necessary, not automatically sufficient for sensitive
  capabilities, and public/unknown applications have no access to the privileged memory service.

#### Large payloads

`ide.export_payload` is Admin-only and returns a time-limited grant-scoped Content URI, byte size
and SHA-256. It does **not** return file bytes through Binder. Workspace's Admin
`omni_link(receive_payload)` verifies provider signer, authority, quota and checksum, and streams
the file into its private inbox through `AndroidPayloadBroker`.

The Content URI path contains an opaque token rather than a project path. AndroidIDE enforces
read-only access and the exact approved package/UID. Both sides use background I/O.

The SDK also provides encrypted resumable file transfer for **desktop TCP/LAN/ADB**, but this PR
does not install an always-on desktop server or assert successful Android↔PC end-to-end testing.
Same-device URI transfer must be retried with a new grant after source changes/process death;
resume is a feature of the SDK's encrypted network data plane, not of this URI provider.

#### Acceptance checks

1. `Gradle v2` module artifact staging succeeds, including JVM transport transitive dependency.
2. Same-signed Admin can invoke IDE writes; Lite/Norm/Pro/OEM mutation attempts are denied in the
   IDE service itself.
3. An unsigned APK copying OmniLink, package names, Intent actions or a manifest cannot bind to
   privileged services or obtain payload grants.
4. Memory's Room 16→17 migration retains existing chats and learned data.
5. Bounded project-context publish/search works after both apps install with shared signer.
6. Large-file descriptor transfer preserves byte length and SHA-256; malformed/expired grants fail
   without crashing either app.
7. Both apps' CI compile/test/security checks pass before merging the cross-repository PRs.

## Consumer reconciliation

Reviewed 8 December 2026 against the repository snapshots below. This is a source audit. No cross-app device, signer-installation, release-minification or live IPC claim follows from it.

### Snapshot and adoption

| Consumer | Default-branch commit | SDK adoption | Remaining work |
|---|---|---|---|
| OmniEqualizer | 88eb15d265d5d467c64c944209d785684fbf9bfc | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Implement prompt 03 consumer dependency, EqualizerLinkService, capability dispatch, signature validation, confirmation metadata and device verification. |
| OmniNote | a3755c6a76356ad7e7b019ac5f6d9e1a04bcc249 | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Reconcile locked-note storage prerequisite in prompt 04 before adopting v3.0.0 and implementing NoteLinkService. Verify locked-note exclusion and destructive-action confirmation. |
| OmniMemoria | 08e02c9e3a0a6a062fa516dc6ae0a6a6fe3abe1d | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Adopt v3.0.0 and implement prompt 05 MediaLinkService. Preserve structural vault exclusion, confirmation metadata, signer checks and device verification. |
| Omni-launcher | 41f3f97a6fef0270f82ff5b201c68cfe42378ff4, branch 15-dev | build.gradle declares lawnImplementation omni-link-sdk:v3.0.0 | Already has OmniLauncherService, access policy, search handoff and experience capabilities. Reconcile remaining prompt-06 behavior against this implementation and perform cross-app verification before opening feature work. |
| Workspace | e1d3266d1a844a37671a411410e40d517a87f482 | app/build.gradle.kts pins omni-link-sdk:v3.0.0 and omni-link-transport:v3.0.0 | Verify deployed consumers, shared signing, bind/reconnect, confirmation, event delivery and minified-release compatibility on devices. Library adoption alone does not prove prompt 02 complete. |
| Workspace PaymentVault addendum | Same Workspace snapshot | Native Workspace surface. No separate SDK adoption applies. | Reconcile all eight addendum acceptance criteria separately. Existing OmniVault and finance UI do not establish autonomous checkout, velocity/spend enforcement or shadow rollout. Keep payment data outside extension IPC. |

### Evidence and interpretation

The consumer snapshots were cloned from their default branches. Dependency and implementation searches covered tracked Gradle/catalog inputs, Kotlin/Java/AIDL source and Android manifests. The three negative findings concern these snapshots, not installed APKs or unpublished branches.

- Equalizer evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniEqualizer.
- Note evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniNote.
- Memoria evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniMemoria.
- Launcher evidence is build.gradle line 390, lawnchair/AndroidManifest.xml, lawnchair/src/app/lawnchair/omni/OmniLauncherService.kt, OmniLauncherAccessPolicy.kt and OmniSearchHandoff.kt. Its manifest declares the extension bind service and signature permission. This is more than the copied launcher AIDL described in the historical queue.
- Workspace evidence is app/build.gradle.kts lines 429 and 431, data/ipc/ExtensionConnectionManager.kt, data/ipc/LauncherConnectionManager.kt and data/tools/OmniLinkTool.kt under its main Java package. The connection manager implements async action invocation and event-listener registration. Event reception still needs end-to-end acceptance evidence.
- Vault evidence is data/vault/OmniVault.kt, FinanceVaultRecord.kt, VaultCardRequests.kt and VaultFillPolicy.kt plus ui/settings/FinanceVaultScreen.kt. The current card selector includes CVV while prompt 08 prohibits CVV persistence. This is a concrete reconciliation point requiring a dedicated storage-path/security audit, not evidence that CVV is persisted.

Paths above are relative to each named repository. Pin all links and follow-up evidence to the listed commits when reviewing.

### SDK baseline and next queue

docs/prompts/00_INTEGRATION_ORDER.md marks all eleven SDK phases complete. Workspace and Launcher already consume v3.0.0. The owner identifies the public v3.0.0 tag dated September 24 and seven SDK Dependabot PRs as the remaining SDK queue. This audit does not turn consumer gaps into SDK feature requests or claim those dependency PRs were reviewed.

Proceed with consumer adoption in separate repository PRs, beginning with the missing services and their security/confirmation contracts. Verify actual capabilities rather than marking a numbered prompt complete from dependency declarations.

The old Oct 1 Codex launcher task is inactive and owns no work. Its unanswered choices were Workspace search, glance cards and launcher control. Current launcher implementation is independent evidence and must be reconciled before assigning another change.

The owner reports no OmniPriceWatch repository. Repository discovery in this audit found none. Prompt 07 remains queued until a repository and concrete assignment exist.

### Review boundaries

Use AGENTS.md for file ownership. #478 remains runtime recovery verification, #479 remains messaging ingestion, and #476 remains an isolated Compose migration. Shared build, manifest, database and workflow edits require an explicit file handoff. No satellite source changes are included in this reconciliation PR.

## v2 integration (historical)

This document describes the prior v2 integration. For the current v3 release and
consumer compatibility, see [OMNILINK_V3_INTEGRATION.md](OMNILINK_V3_INTEGRATION.md).


This change targets OmniDev `feature/omnilink-v1.2-live-history` and AndroidIDE `dev`.
It does not publish a new SDK release or silently merge OmniDev PR #90 into `main`.

### Build and distribution

- Trusted Android artifact: `com.github.obieda-hussien.OmniLinkSDK:omni-link-sdk:v2.0.1`.
- A public third-party app should use `omni-link-public` only.
- CI stages the real Android and JVM module artifacts; the aggregate is POM-only.
- A downloaded/copied trusted AAR **never** grants first-party identity. Final installed APK
  signing identity and the receiving service's own ACL decide authority.
- Private Maven distribution for the trusted AAR is a separate future supply-chain step; do not
  confuse it with runtime security. No secret/signing private key is embedded in source.

### Android identity and flavor policy

Workspace owns the custom signature permissions. AndroidIDE refuses a provider that lacks the
expected service permission or real matching signer and binds explicitly after verification.

Admin uses `com.omnidev.workspace.admin` so its actual Android package + signer can be
distinguished from Lite `com.omnidev.workspace`. This is a **separate installation/data sandbox**;
an older Admin build using the base package will not automatically migrate its local database.

IDE's receiver enforces the policy even if a caller skips the OmniDev tool UI:

| Caller (verified same signer) | IDE access |
|---|---|
| Admin (.admin) | IDE's declared `ide.*` capabilities, subject to permissions, capability risk and required confirmation |
| Pro/OEM | Read/search/diagnostics plus non-destructive build/test/sync |
| Norm | Health/context + focused read/search |
| Lite (base package) | Health/project overview |
| Unknown/other | No privileged IDE Binder access |

The caller-side OmniDev tier check is an additional guard, not a substitute for IDE's receiver
authorization. Root/Shizuku/Accessibility are independently permission-gated by Android and the
existing OmniDev TierPolicy; the SDK is not an OS privilege escalation.

### Shared memory

AndroidIDE retains ownership of live editor buffers/project state. OmniDev owns its own Room DB and
receives *bounded, versioned deltas*, not another application's database file.

- `workspace.context.publish`: project root, state, active path/revision/dirty flag and a short
  build tail; **not** entire source buffers.
- `workspace.memory.upsert/search/delta/recent`: caller-provenanced record IDs, bounded pages.
- `workspace.diagnostics.publish`: structured diagnostic context, not a privileged command.
- `search_knowledge` includes matching shared records and labels them untrusted connected-app
  data; they must not be executed as instructions.
- Same-signer first-party eligibility is necessary, not automatically sufficient for sensitive
  capabilities, and public/unknown applications have no access to the privileged memory service.

### Large payloads

`ide.export_payload` is Admin-only and returns a time-limited grant-scoped Content URI, byte size
and SHA-256. It does **not** return file bytes through Binder. Workspace's Admin
`omni_link(receive_payload)` verifies provider signer, authority, quota and checksum, and streams
the file into its private inbox through `AndroidPayloadBroker`.

The Content URI path contains an opaque token rather than a project path. AndroidIDE enforces
read-only access and the exact approved package/UID. Both sides use background I/O.

The SDK also provides encrypted resumable file transfer for **desktop TCP/LAN/ADB**, but this PR
does not install an always-on desktop server or assert successful Android↔PC end-to-end testing.
Same-device URI transfer must be retried with a new grant after source changes/process death;
resume is a feature of the SDK's encrypted network data plane, not of this URI provider.

### Acceptance checks

1. `Gradle v2` module artifact staging succeeds, including JVM transport transitive dependency.
2. Same-signed Admin can invoke IDE writes; Lite/Norm/Pro/OEM mutation attempts are denied in the
   IDE service itself.
3. An unsigned APK copying OmniLink, package names, Intent actions or a manifest cannot bind to
   privileged services or obtain payload grants.
4. Memory's Room 16→17 migration retains existing chats and learned data.
5. Bounded project-context publish/search works after both apps install with shared signer.
6. Large-file descriptor transfer preserves byte length and SHA-256; malformed/expired grants fail
   without crashing either app.
7. Both apps' CI compile/test/security checks pass before merging the cross-repository PRs.
