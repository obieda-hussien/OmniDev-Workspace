# OmniLink consumer reconciliation

Reviewed 8 December 2026 against the repository snapshots below. This is a source audit. No cross-app device, signer-installation, release-minification or live IPC claim follows from it.

## Snapshot and adoption

| Consumer | Default-branch commit | SDK adoption | Remaining work |
|---|---|---|---|
| OmniEqualizer | 88eb15d265d5d467c64c944209d785684fbf9bfc | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Implement prompt 03 consumer dependency, EqualizerLinkService, capability dispatch, signature validation, confirmation metadata and device verification. |
| OmniNote | a3755c6a76356ad7e7b019ac5f6d9e1a04bcc249 | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Reconcile locked-note storage prerequisite in prompt 04 before adopting v3.0.0 and implementing NoteLinkService. Verify locked-note exclusion and destructive-action confirmation. |
| OmniMemoria | 08e02c9e3a0a6a062fa516dc6ae0a6a6fe3abe1d | No OmniLink dependency or implementation found in tracked build files, Kotlin and manifests | Adopt v3.0.0 and implement prompt 05 MediaLinkService. Preserve structural vault exclusion, confirmation metadata, signer checks and device verification. |
| Omni-launcher | 41f3f97a6fef0270f82ff5b201c68cfe42378ff4, branch 15-dev | build.gradle declares lawnImplementation omni-link-sdk:v3.0.0 | Already has OmniLauncherService, access policy, search handoff and experience capabilities. Reconcile remaining prompt-06 behavior against this implementation and perform cross-app verification before opening feature work. |
| Workspace | e1d3266d1a844a37671a411410e40d517a87f482 | app/build.gradle.kts pins omni-link-sdk:v3.0.0 and omni-link-transport:v3.0.0 | Verify deployed consumers, shared signing, bind/reconnect, confirmation, event delivery and minified-release compatibility on devices. Library adoption alone does not prove prompt 02 complete. |
| Workspace PaymentVault addendum | Same Workspace snapshot | Native Workspace surface. No separate SDK adoption applies. | Reconcile all eight addendum acceptance criteria separately. Existing OmniVault and finance UI do not establish autonomous checkout, velocity/spend enforcement or shadow rollout. Keep payment data outside extension IPC. |

## Evidence and interpretation

The consumer snapshots were cloned from their default branches. Dependency and implementation searches covered tracked Gradle/catalog inputs, Kotlin/Java/AIDL source and Android manifests. The three negative findings concern these snapshots, not installed APKs or unpublished branches.

- Equalizer evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniEqualizer.
- Note evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniNote.
- Memoria evidence is app/build.gradle.kts and app/src/main/AndroidManifest.xml in OmniMemoria.
- Launcher evidence is build.gradle line 390, lawnchair/AndroidManifest.xml, lawnchair/src/app/lawnchair/omni/OmniLauncherService.kt, OmniLauncherAccessPolicy.kt and OmniSearchHandoff.kt. Its manifest declares the extension bind service and signature permission. This is more than the copied launcher AIDL described in the historical queue.
- Workspace evidence is app/build.gradle.kts lines 429 and 431, data/ipc/ExtensionConnectionManager.kt, data/ipc/LauncherConnectionManager.kt and data/tools/OmniLinkTool.kt under its main Java package. The connection manager implements async action invocation and event-listener registration. Event reception still needs end-to-end acceptance evidence.
- Vault evidence is data/vault/OmniVault.kt, FinanceVaultRecord.kt, VaultCardRequests.kt and VaultFillPolicy.kt plus ui/settings/FinanceVaultScreen.kt. The current card selector includes CVV while prompt 08 prohibits CVV persistence. This is a concrete reconciliation point requiring a dedicated storage-path/security audit, not evidence that CVV is persisted.

Paths above are relative to each named repository. Pin all links and follow-up evidence to the listed commits when reviewing.

## SDK baseline and next queue

docs/prompts/00_INTEGRATION_ORDER.md marks all eleven SDK phases complete. Workspace and Launcher already consume v3.0.0. The owner identifies the public v3.0.0 tag dated September 24 and seven SDK Dependabot PRs as the remaining SDK queue. This audit does not turn consumer gaps into SDK feature requests or claim those dependency PRs were reviewed.

Proceed with consumer adoption in separate repository PRs, beginning with the missing services and their security/confirmation contracts. Verify actual capabilities rather than marking a numbered prompt complete from dependency declarations.

The old Oct 1 Codex launcher task is inactive and owns no work. Its unanswered choices were Workspace search, glance cards and launcher control. Current launcher implementation is independent evidence and must be reconciled before assigning another change.

The owner reports no OmniPriceWatch repository. Repository discovery in this audit found none. Prompt 07 remains queued until a repository and concrete assignment exist.

## Review boundaries

Use AGENTS.md for file ownership. #478 remains runtime recovery verification, #479 remains messaging ingestion, and #476 remains an isolated Compose migration. Shared build, manifest, database and workflow edits require an explicit file handoff. No satellite source changes are included in this reconciliation PR.
