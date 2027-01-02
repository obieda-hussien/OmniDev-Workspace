# Integration prompts

Six self-contained prompts, one per repository, kept as the historical record of how the Omni apps were to be built and integrated. The index below gives the order they were meant to be run in.

## Omni Ecosystem Integration — Prompt Index

> Historical integration and prompt index. For the current application inventory, five flavors, Room v17, and the local decision engine, read [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and [DECISION_ENGINE.md](../DECISION_ENGINE.md). The prompts below describe design intent and must be reconciled with code before implementation.


The coding agent (Jules / Claude Code) only ever works inside **one repo per session**. Each file below is a self-contained prompt for one repo. Feed them **in this order**. Prompts 01 and 02 are separate files; prompts 03 through 08 are sections of this page:

| Order | Prompt | Repo | Phases | Depends on |
|---|---|---|---|---|
| 1 | `01_OmniLinkSDK_PROMPT.md` | OmniLinkSDK | 11, all complete | none — build & tag this first |
| 2 | `02_OmniDev-Workspace_PROMPT.md` | OmniDev-Workspace | 8 | OmniLinkSDK tagged release |
| 3 | The OmniEqualizer prompt, below | OmniEqualizer | 3 | OmniLinkSDK tagged release |
| 4 | The OmniNote prompt, below | OmniNote | 4 | OmniLinkSDK tagged release |
| 5 | The OmniMemoria prompt, below | OmniMemoria | 3 | OmniLinkSDK tagged release |
| 6 | The Omni-launcher prompt, below | Omni-launcher | 5 | one `.aidl` file copied from OmniLinkSDK Phase 8, not a full dependency |
| 7 | The OmniPriceWatch prompt, below | OmniPriceWatch | 5 | OmniLinkSDK tag + Workspace's heartbeat (file 02, Phase 6) |
| 8 | The PaymentVault prompt, below | OmniDev-Workspace (same repo as file 02, separate addendum) | 8 | files 01–02; not exposed via the extension protocol at all |
| — | `generate_omni_shared_keystore.sh` | run once, in Termux, before any app is release-built | n/a — a script, not a prompt | referenced by file 02's Phase 8 |

---

### Ground-truth reconciliation pass (July 22, 2026)

Files 01–08 were written before any code existed. `OmniLinkSDK` has since actually been built (the historical review covered Phases 1–6). Cloning and reading that real repo surfaced things no amount of re-reading the prompts alone would have caught — this section is what changed as a result, and every file above has been updated to match.

**What the implementation got right, faithfully matching the original spec:** the sealed `ActionOutcome`, `CapabilityManifest` with `sdkVersion`/`supportsTicks`/`preferredTickIntervalSeconds`, `AccessController`/`AuditLogger` kept free of any Workspace-specific concept, version negotiation with a clean `version_mismatch` error, the `Flow<OmniEvent>` wrapper over the raw AIDL callback, the CI workflow, and the README's JitPack instructions — all present, correct, and in most cases copied almost verbatim from what was asked. Two things went beyond the original ask, in good ways: a `SecurityValidator`/`SignatureSecurityValidator` layer computing the SHA-256 of the caller's signing certificate, and a genuinely non-blocking `executeActionAsync` (`oneway` AIDL + callback) alongside the originally-specified `executeAction`.

**What was actually wrong or missing, now fixed across the files below:**
- **No manifest permission ever existed.** `AndroidManifest.xml` in the SDK was empty — the entire security model in files 02–07 assumed an OS-enforced `signature` permission that was never declared. Fixed via a new Phase 7 in file 01 (declared in the SDK's own manifest, merges into every consumer automatically) plus a required `SecurityValidator` instruction added to files 03, 04, 05, 07.
- **Naming drifted from every downstream file's assumption.** The real package is `com.omnilink.sdk` and the real interface is `IExtensionService` (not `com.omnidev.link.ipc` / `IOmniExtensionInterface` as originally sketched) — a reasonable choice, but every reference across files 02–07 has been corrected to match reality rather than an assumption.
- **A real threading footgun in the synchronous path.** `executeAction`'s implementation internally calls `runBlocking(Dispatchers.Default) { onAction(...) }` — this ties up a binder thread in the callee's process for the full call duration, exactly the ANR risk flagged in earlier review passes. The already-correct `executeActionAsync` doesn't have this problem. Fixed by making the async path the required default everywhere a call might do real I/O — including a real bug this surfaced in Workspace's own heartbeat (file 02 Phase 6), which was calling the sync method for `_tick`, the one action guaranteed to do slow work (e.g. `OmniPriceWatch`'s network fetch).
- **The `requiresConfirmation` flow had no resolution path.** A remote extension returning `AccessDecision.REQUIRES_CONFIRMATION` is a dead end on its own — no satellite app can show Workspace's UI, and there was no field for "the user already confirmed, proceed." Fixed by making `CapabilityDescriptor.requiresConfirmation` (already part of the manifest) the primary, client-side mechanism — Workspace checks it and shows its own prompt *before* calling — with the server-side `REQUIRES_CONFIRMATION` result demoted to a fallback that means "abort," never something a caller retries automatically.
- **`IOmniLauncherInterface` was referenced as "living in the SDK" but no phase ever created it.** A genuine gap introduced during this prompt set's own restructuring, not something Jules got wrong — closed via a new Phase 8 in file 01.
- **`compileSdk = 34`, and library versions two-plus years stale.** Google Play requires targeting API 36 (Android 16) for new apps/updates by **August 31, 2026** — a real, dated deadline, not general tidiness — and AGP/Kotlin/coroutines/serialization have all moved multiple versions past what was pinned. Closed via a new Phase 9 in file 01, with the same target applied across every consumer app except the Launcher fork, where it's flagged as lower-priority given the fork's size and fragility.

**One thing worth verifying but not itself fixed here:** this review was a manual code read, not a compiled/tested one — this sandbox has no network access to Google's or Maven Central's repositories, so nothing here was actually built. The implementing agent's own `./gradlew build` run, with real network access, is what actually confirms any of the version-bump or manifest-merge claims above.

### Second verification pass (same day) — Phases 7–9 confirmed shipped, repo access resolved by going public

The later historical review found: Phases 7, 8, and 9 above are now implemented and verified by reading the actual code — the manifest permission and `OmniLinkConstants` exist exactly as specified, `IOmniLauncherInterface.aidl` matches verbatim, and `compileSdk`/AGP/Kotlin/coroutines were all bumped (the safer 8.x-line AGP option was chosen, a reasonable call). Two more unprompted additions arrived alongside: R8/consumer-proguard rules correctly protecting the `@Serializable` classes and AIDL stubs from being stripped in release builds, and a JitPack private-repository configuration — confirmed against JitPack's own documentation to be real and correctly built, but with one thing the initial pass missed: **JitPack's private-repo feature requires a paid subscription** (starting at $9/month for 3 private repos), a real cost that only became visible once a tag was pushed and the build was actually attempted.

Since this repo is pure protocol/infrastructure code — no business logic, no user data, no secrets — the resolution was to **make `OmniLinkSDK` public** rather than pay for JitPack's private tier or migrate to GitHub Packages early. This was verified directly: the repo now clones with zero credentials, and JitPack has successfully built `v1.0.0` from it. Every consumer file (02–07) now uses the plain, credential-free JitPack setup — no token, no `local.properties` entry, no per-machine configuration step. At the time this was scoped to `OmniLinkSDK` alone, because the other five repositories (Note, Memoria, Equalizer, Launcher, Workspace) hold user data or unfinished work. Workspace has since been published by the owner under the Apache License 2.0. It does hold user data, so its reason for being public is that decision rather than an absence of anything sensitive. The other four remain private.

### Third verification pass — the shared-keystore requirement (a build-breaking constraint no earlier pass caught)

With the SDK fully finalized, a fresh review of every file against Android's own documented platform behavior surfaced something none of the earlier passes checked: **`com.omnilink.sdk.permission.BIND_EXTENSION` merges into every consumer's manifest identically, and Android refuses to install a second app declaring an already-declared permission name unless it's signed with the same certificate as the first** (`INSTALL_FAILED_DUPLICATE_PERMISSION` otherwise — confirmed against Android's own developer documentation, true since API 21, this ecosystem's `minSdk`). Concretely: Workspace, Equalizer, Note, Memoria, and PriceWatch **must all be signed with the same keystore**, or only the first of them installed on a device will succeed. This was never stated anywhere in this prompt set before now — every file's `SignatureSecurityValidator` instruction referenced an abstract "Workspace's signing certificate" placeholder without ever establishing where that value would concretely come from or that it needed to be *shared*, not merely *known*.

Fixed by adding **Phase 8 to `02_OmniDev-Workspace_PROMPT.md`** — the natural anchor point, since Workspace is the app every satellite app's `SecurityValidator` allowlist already needed to reference. That phase now also bundles two other pieces of "integration work that only makes sense once the SDK is final": consuming the SDK's event bus (`observeEvents(): Flow<OmniEvent>`, treating every event as data the agent may act on only through the normal `AccessController`/`ConfirmationGate`-gated tool-call path — never as something that triggers a privileged action on its own) and verifying the SDK's R8/consumer-proguard rules hold up in a real minified Workspace release build. Files `03`, `04`, `05`, and `07` now point their `SignatureSecurityValidator` placeholder at that concrete, documented value instead of an abstract one; file `06` (Launcher) gets the same shared-keystore note for its own separate `BIND_LAUNCHER` permission, since Workspace calling into Launcher requires the same certificate match independent of the SDK's own merged permission.

### Fourth pass — the shared keystore script, plus six smaller risk-scan fixes

A dedicated script, `generate_omni_shared_keystore.sh`, now exists alongside this file — written and verified end to end (real password generation, both a release and a shared debug keystore created, the SHA-256 fingerprint printed correctly, safe against accidental re-runs). `02_OmniDev-Workspace_PROMPT.md` Phase 8 now points to it directly instead of ad-hoc `keytool` commands. It also generates a **shared debug keystore** — not just a release one — since Termux and AndroidIDE each generate their own per-tool `~/.android/debug.keystore` by default, and a debug-vs-debug signature mismatch between them would trip the exact same `INSTALL_FAILED_DUPLICATE_PERMISSION` failure as a release-key mismatch, immediately, in ordinary day-to-day development, before release signing ever becomes relevant.

Six smaller, concrete fixes landed alongside it, each addressing a gap a full ecosystem-wide risk review turned up:
- **Binder transaction size limit (~1MB, shared per process, confirmed still current):** every capability that could return an unbounded list — `OmniNote`'s `listRecent`/`searchNotes`, `OmniMemoria`'s `searchPhotos`/`getFavorites`, `OmniPriceWatch`'s `getPriceHistory`/`getTrackedProducts` — now has explicit hard-cap guidance, and the rule itself is documented once, generally, in the SDK's own `LINK_PROTOCOL.md` (new Phase 11) rather than left for each app to rediscover.
- **`DeadObjectException` mid-call, not just `onServiceDisconnected`:** `02_OmniDev-Workspace_PROMPT.md` Phase 3 now also catches `RemoteException` thrown directly out of an in-flight call and routes it into the same reconnect-with-backoff path — a remote process dying at the exact moment a call is made doesn't reliably go through the disconnect callback first.
- **Extension response data as untrusted input, not just webpage content:** the SDK's new Phase 11 generalizes the payment vault's "content is data, not commands" rule to any extension's returned data — a note body, a photo's metadata, an event payload — since any of these could in principle be crafted to redirect the agent's next action.
- **Sequential tick calls delaying each other:** Workspace's heartbeat (Phase 6) now dispatches all due extensions' ticks concurrently, each under its own timeout, so one slow or hung extension no longer delays every other extension's tick in the same `WorkManager` execution.
- **R8/consumer-proguard verification extended to all four satellite apps**, not just Workspace — each of files `03`, `04`, `05`, `07` now has its own minified-release round-trip check in its verification phase.
- **Room migration for OmniNote's plaintext-to-encrypted change:** Phase 1 now explicitly requires a real `Migration`, not `fallbackToDestructiveMigration()`, verified against a database seeded with pre-existing locked notes — the earlier version of this phase didn't address how existing users' data survives the schema change.

---

### Why a standalone SDK repo instead of a copied folder
A copy-pasted module drifts: fix a bug in one repo, forget to re-copy it into the other three, and you're debugging a ghost for two days. `OmniLinkSDK` is now its own repo with its own GitHub Actions workflow. Consumers pull it via **JitPack** — no manual publish step, no local Maven repo, no submodule plumbing:
```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories { maven { url = uri("https://jitpack.io") } }
}
// app/build.gradle.kts
dependencies { implementation("com.github.obieda-hussien:OmniLinkSDK:v1.0.0") }
```
Updating the SDK = tag a new version in `OmniLinkSDK`, then bump the version string in each consumer's `build.gradle.kts`. That's a visible, reviewable one-line diff — not a silent copy you forget.

**Exception:** Omni-launcher (file 06) does not take the JitPack dependency at all — its build is a huge, fragile AOSP-adjacent fork, and adding a new Gradle dependency there is its own risk. It copies just the one `.aidl` file's text (from the SDK's Phase 8) directly, and declares its own, separately-namespaced permission (`com.omnidev.launcher.permission.BIND_LAUNCHER`) rather than depending on anything the SDK's manifest merges in.

### What's in the protocol now
- **Version negotiation:** every manifest declares `protocolVersion` (wire-compatibility contract) + `sdkVersion` (build/changelog version — bug/perf/security fixes that don't touch the wire format still show up here) + `minSupportedVersion`/`maxSupportedVersion`. An incompatible caller gets a clean `version_mismatch` error instead of a confusing failure.
- **Typed protocol, not raw JSON:** `ActionRequest` / `ActionOutcome` (sealed `Success`/`Failure`, not a boolean-plus-nullable-fields struct) / `ActionError` / `CapabilityManifest` / `CapabilityDescriptor` / `CallerContext` are real Kotlin types (`kotlinx.serialization`), living in package `com.omnilink.sdk`. Extension authors write typed functions; the SDK handles serialization.
- **Two independent security layers, not one.** An OS-enforced `signature` permission (`com.omnilink.sdk.permission.BIND_EXTENSION`, merged in automatically from the SDK's own manifest) gates `bindService()` itself, before any Kotlin code runs. A `SignatureSecurityValidator` (checking the SHA-256 of the caller's signing certificate) is a required second, application-level layer every satellite app must explicitly set — the base class defaults it to `null` (no check at all) if a subclass forgets.
- **Pure infrastructure naming — no Workspace concepts inside the SDK.** The extension-point interfaces are named `AccessController` and `AuditLogger`, not anything Omni/Workspace-flavored. Workspace supplies its own client-side adapters (`WorkspaceAccessController`, `WorkspaceAuditLogger`) that internally consult `TierPolicy`/`ConfirmationGate`/`OmniAuditLog`; each satellite app separately supplies its own server-side instances of the same interface types. These are two different policy decisions in two different processes that happen to share an interface shape — neither substitutes for the other.
- **Minimal capability metadata:** each capability declares `destructive` and `requiresConfirmation` only. Fields like `cost`, `estimatedTime`, `streamingSupported` are deliberately deferred — add them only when a real capability needs one, not speculatively.
- **`requiresConfirmation` resolves client-side, before the call, not via any retry protocol.** Workspace checks the cached manifest's flag and shows its own `ConfirmationGate` first; a server-side `REQUIRES_CONFIRMATION` result the cache didn't already expect is a hard abort, never an automatic retry.
- **`executeAction` (sync) vs. `executeActionAsync` (oneway + callback) is a real, documented distinction, not two equivalent options.** Sync is for capabilities a consumer explicitly documents as fast/non-blocking; anything touching a DB, the network, or disk goes through async. Workspace's own tool-call routing and its heartbeat's `_tick` calls both default to async.
- **Event bus, optional and exposed as Kotlin `Flow`.** `IOmniEventCallback`/`registerEventListener`/`unregisterEventListener` exist in the protocol (v2), but the public surface consumers actually write against is `observeEvents(): Flow<OmniEvent>` — idiomatic `collect { }`, not a manually-managed callback. No satellite app is required to implement publishing in its first pass.
- **One shared heartbeat, built on `WorkManager`, not an indefinite foreground service.** Any extension wanting periodic checks (like `OmniPriceWatch`) declares `supportsTicks: true` (plus its own `preferredTickIntervalSeconds`, default 15 minutes) and gets called via the reserved `_tick` action from a single periodic `WorkManager` job inside Workspace — always through the async path, since tick handlers routinely do real I/O. Android 15 capped `dataSync`-type foreground services at 6 cumulative hours per 24, so an indefinite background loop no longer holds up on current Android versions.
- **JitPack is transitional, not the destination.** The concrete long-term target is GitHub Packages (not Maven Central — that's release ceremony this internal SDK doesn't need), migrated once the ecosystem stabilizes.
- **The payment vault (file 08) is deliberately not part of the extension protocol at all.** It's a native Workspace tool, not an `ext_`-prefixed capability — no satellite app, real or spoofed, can ever reach it via IPC, because it was never put on that bus to begin with.

### A note on scope discipline
Every file above has already been through multiple review passes and converged on a design that earned high marks specifically for *not* over-building. Resist the urge to keep adding sophistication to files 01–07 just because more is possible — the SDK, the extension pattern, and the heartbeat are intentionally minimal, and speculative fields/methods added without a concrete need are exactly the failure mode earlier reviews warned against. The one optional refinement worth naming and deliberately *not* forcing: promoting `requires_confirmation` from an `ActionError` code string to its own `ActionOutcome.RequiresConfirmation` sealed variant (see file 01 Phase 9, item 6) — a nice consistency win, explicitly marked non-blocking rather than snuck in as a requirement.

File 08 (payment vault) remains the one place where **more rigor was deliberately added** — velocity checks, biometric-required confirmation instead of a notification tap, a mandatory shadow-mode rollout period — and that rigor went into *testing and staged trust*, not into making the mechanism more elaborate. For a system that moves real money unattended, a small number of hard, boring, independently-verifiable rules that you've watched hold up in shadow mode beats a large number of clever ones you haven't.

### Modernization notes — old technique → current replacement, each with a concrete reason
- **`ActionResponse(success, data?, error?)` → sealed `ActionOutcome` (`Success`/`Failure`).** The old shape allowed an invalid state (`success = true` with a populated `error`); the sealed version makes every call site handle both cases exhaustively. (Implemented, verified in the real repo.)
- **Raw `IOmniEventCallback` as the public API → wrapped in `Flow<OmniEvent>`.** Same AIDL underneath, idiomatic `collect { }` on top. (Implemented, verified in the real repo.)
- **Indefinite foreground-service loop for the heartbeat → `WorkManager` periodic work.** Android 15's 6-hour cap on `dataSync`-type foreground services made the old design a ticking time bomb on current devices; `WorkManager` isn't subject to that cap.
- **`EncryptedSharedPreferences` → Jetpack DataStore + Tink.** Google deprecated `EncryptedSharedPreferences`/`EncryptedFile` in `androidx.security-crypto:1.1.0-alpha07` over main-thread I/O stalls and Keystore-related corruption on some OEM devices. Applies to `OmniNote`'s locked-note storage and the payment vault's guardrail settings.
- **`WebView.evaluateJavascript()` for payment autofill → Android Autofill Framework where the page supports it.** Keeps the decrypted card value out of the WebView's own JS engine in the common case.
- **`compileSdk 34` → `36`, AGP/Kotlin/coroutines version bumps.** Concrete, dated reason: Google Play's API-36 target deadline is August 31, 2026. See file 01 Phase 9 for the full breakdown, including the AGP 8.x-vs-9.x judgment call (9.x's built-in-Kotlin support is a real migration, not a drop-in bump).
- **No OS-level permission → SDK-manifest-declared `signature` permission, plus the app-level `SecurityValidator` as a second layer.** See file 01 Phase 7 — the single most important fix in this reconciliation pass.

### Cross-cutting rules that apply in every file below
- **All six apps (Workspace, Equalizer, Note, Memoria, PriceWatch, Launcher) must be signed with the same shared keystore.** This isn't a preference — Android refuses to install a second app declaring an already-declared `signature`-level permission unless it's signed with the same certificate, and the SDK's `BIND_EXTENSION` permission merges into five of these apps identically. See `02_OmniDev-Workspace_PROMPT.md` Phase 8 for where this gets established and documented.
- Every `onAction` implementation runs on a background dispatcher; anything doing real I/O is called via `executeActionAsync`, never the synchronous `executeAction`.
- Every bind attempt is checked at two independent layers: the OS-enforced `signature` permission (blocks `bindService()` itself) and each satellite app's own `SignatureSecurityValidator` (application-level, checked after bind).
- `ExtensionConnectionManager`/`LauncherConnectionManager` (Workspace side) reconnect with backoff after a process-death disconnect.
- `requiresConfirmation` resolves client-side, before the call — a satellite app flags it in its manifest; Workspace is the only one that can actually show a prompt.
- **Workspace stays an orchestrator.** It calls actions on each satellite app; it never re-implements a satellite app's search/filter/business logic locally.

## OmniEqualizer — Integration Prompt

> **Document status (29 September 2026):** Historical integration specification for the Omni ecosystem. Phases and verification notes below reflect their original time and repositories; they are not a current inventory of the current Workspace application. Check [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and the relevant external repository before acting on them.

#### Repo: obieda-hussien/OmniEqualizer · 3 phases, this repo only

> Prerequisite: `01_OmniLinkSDK_PROMPT.md` has shipped a tagged release. This is the smallest of the four satellite apps — treat it as the proof-of-concept.

---

### Phase 1 — Add the JitPack dependency and wire the manifest

1. Add the JitPack repository to `settings.gradle.kts` (bare `maven { url = uri("https://jitpack.io") } }` — `OmniLinkSDK` is public, no credentials needed), then `implementation("com.github.obieda-hussien:OmniLinkSDK:v1.0.0")` (current tag) to `app/build.gradle.kts`.
2. `com.omnilink.sdk.permission.BIND_EXTENSION` merges in automatically from the SDK's own manifest (see `01_OmniLinkSDK_PROMPT.md` Phase 7) — no `<uses-permission>` needed here, since this app is the one being *protected by* that permission, not the one requesting it. In `AndroidManifest.xml`, add the new service entry (Phase 2) with `android:permission="com.omnilink.sdk.permission.BIND_EXTENSION"` and an intent-filter for `OmniLinkConstants.ACTION_EXTENSION_BIND` (`"com.omnilink.sdk.action.EXTENSION_BIND"`).
3. Do **not** touch the existing `EqualizerService` (foreground, `onBind()` returns `null`) — its lifecycle is media-session-driven and shouldn't be mixed with IPC binding lifecycle.

**Acceptance criteria:** project compiles with the new module present; manifest has no functional change to existing components yet.

---

### Phase 2 — Implement `EqualizerLinkService`

1. Create `EqualizerLinkService : ExtensionService` in package `com.omni.equalizer.link`. Set `override val securityValidator = SignatureSecurityValidator(setOf(<shared ecosystem signing certificate's SHA-256 — the canonical value documented in `02_OmniDev-Workspace_PROMPT.md` Phase 8>))` explicitly — **this app must be signed with that same shared keystore, or it will fail to install (`INSTALL_FAILED_DUPLICATE_PERMISSION`) once any other app consuming this SDK is already on the device** — the base class defaults this to `null` (no application-level check at all) unless a subclass sets it, so this line is required, not optional.
2. `manifest()` returns a `CapabilityManifest` (`schemaVersion`/`protocolVersion: 1`) listing capabilities: `getState`, `setBandLevel(bandIndex, level)`, `setPreset(name)`, `setBassBoost(strength)`, `toggleEnabled(bool)`.
3. `onAction()` dispatches each capability to the existing `android.media.audiofx` wrapper classes already controlling the global session-0 engine (Equalizer/BassBoost/Virtualizer/LoudnessEnhancer) — no new audio logic, this is a typed shim over what's already built. These reads/writes are fast in-process calls (no DB/network/disk I/O), so — unlike Note, Memoria, or PriceWatch — it's reasonable for Workspace to call these via the synchronous `executeAction` if it chooses; document this in the manifest/README as an explicit "these actions are fast" note per the SDK's Phase 7 guidance, rather than leaving it implicit.
4. For the settings already identified as genuine Android API stubs (BassBoost frequency/dB parameters), return `ActionOutcome.Failure(ActionError("unsupported_by_platform", "..."))` rather than silently no-op-ing or lying about success.
5. Declare the service in the manifest per Phase 1, with the intent-filter action `com.omnilink.sdk.action.EXTENSION_BIND`.

**Acceptance criteria:** on a real device, binding from a Workspace test harness and calling `executeAction(1, ActionRequest("setPreset", {"name":"Bass"}))` produces an audible change in output; `getState` reflects the true current values, not cached/stale ones; a bind attempt from a differently-signed test caller is rejected at the OS permission level before `onBind()` is ever reached.

---

### Phase 3 — On-device verification

1. Build a minimal debug-only bind harness (an `Activity` or test in `app/src/debug`) that binds to `EqualizerLinkService` directly, calls `getExtensionManifest()`, and prints the JSON.
2. Manually verify from OmniDev-Workspace (once its Phase 3 discovery logic is in place) that it can discover, bind to, and successfully call this service without any hardcoded package name.
3. Confirm the app behaves correctly if the Workspace process dies mid-call (the equalizer app shouldn't crash or leak the binder connection).
4. Build this app's own minified `release` variant and confirm a real `ActionRequest`/`ActionOutcome` round-trip against a live bind still works — this app's own R8 rules for its audio-effect wrapper classes are a separate concern from the SDK's own `consumer-rules.pro`.

**Acceptance criteria:** end-to-end call from a real OmniDev-Workspace build to a real OmniEqualizer build, both installed on the same device, succeeds and audibly changes equalizer output; the minified release build produces the same result.

## OmniNote — Integration Prompt

> **Document status (29 September 2026):** Historical integration specification for the Omni ecosystem. Phases and verification notes below reflect their original time and repositories; they are not a current inventory of the current Workspace application. Check [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and the relevant external repository before acting on them.

#### Repo: obieda-hussien/OmniNote · 4 phases, this repo only

> Prerequisite: `01_OmniLinkSDK_PROMPT.md` has shipped a tagged release.
> **Phase 1 below is a hard blocker — do not proceed to Phase 2 until it ships and is verified independently.**

---

### Phase 1 — Fix plaintext locked-note storage (blocking)

1. Audit `NoteEntity` / `AppDatabase` / `NoteRepository` for where "Locked Notes" PIN and content are currently stored in plaintext.
2. Replace plaintext PIN storage with a proper hash (e.g. Argon2/PBKDF2 via `androidx.security.crypto`), never store the raw PIN.
3. Encrypt locked-note body content at rest. **Don't reach for `EncryptedSharedPreferences`** — Google deprecated it (along with `EncryptedFile`) in `androidx.security-crypto:1.1.0-alpha07`, and it's known for main-thread I/O stalls and Keystore-related corruption on some OEM devices. The current recommended pattern is **Jetpack DataStore (Proto DataStore for type safety) with Tink-based streaming encryption** wrapping the values — coroutine/Flow-based, off the main thread by design. For the note body specifically, either that pattern for small note content, or `SQLCipher`-backed Room for the full table if disruption to `NoteDao` is a bigger concern than adopting DataStore — pick whichever is less disruptive to the current schema, but not the deprecated ESP path.
4. **This is a real schema change — provide an actual Room `Migration`, don't rely on `fallbackToDestructiveMigration()`.** Moving from plaintext to encrypted locked-note storage changes what's stored in (or alongside) the notes table; a destructive fallback would silently wipe every existing user's notes on their next app update, which is a much worse outcome than the plaintext-storage bug this phase is fixing. Write and test a real migration path from the current schema version to the new one, and verify it against a database actually populated with pre-existing locked notes, not just a fresh install.
5. This must ship as its own release and be manually verified (inspect the raw `.db` file / shared prefs on a rooted test device to confirm no plaintext PIN or locked content is recoverable) **before** any IPC surface is added on top of it.

**Acceptance criteria:** locked note PIN and content are unreadable from a raw file dump of app storage; existing locked-note UI functionality is unchanged from the user's perspective; a database seeded with existing locked notes before the update opens correctly and those notes remain intact after the migration runs, not just a fresh empty install.

---

### Phase 2 — Add the JitPack dependency and wire the manifest

1. Add the JitPack repository to `settings.gradle.kts` (bare `maven { url = uri("https://jitpack.io") } }` — `OmniLinkSDK` is public, no credentials needed), then `implementation("com.github.obieda-hussien:OmniLinkSDK:v1.0.0")` (current tag) to `app/build.gradle.kts`.
2. Add the new `NoteLinkService` entry to the manifest with `android:permission="com.omnilink.sdk.permission.BIND_EXTENSION"` and an intent-filter for `com.omnilink.sdk.action.EXTENSION_BIND`, alongside the existing `FileProvider` declaration (no change needed there). The permission itself merges in automatically from the SDK's manifest (see `01_OmniLinkSDK_PROMPT.md` Phase 7) — nothing to declare beyond the service entry itself.

**Acceptance criteria:** project compiles; no functional change yet.

---

### Phase 3 — Implement `NoteLinkService`

1. Create `NoteLinkService : ExtensionService` wrapping the existing `NoteRepository` / `NoteDao`. Set `override val securityValidator = SignatureSecurityValidator(setOf(<shared ecosystem signing certificate's SHA-256 — the canonical value documented in `02_OmniDev-Workspace_PROMPT.md` Phase 8>))` explicitly — **this app must be signed with that same shared keystore, or it will fail to install (`INSTALL_FAILED_DUPLICATE_PERMISSION`) once any other app consuming this SDK is already on the device** — required, since the base class defaults this to `null`.
2. `manifest()` returns a `CapabilityManifest` listing: `createNote(title, body)`, `searchNotes(query)`, `appendToNote(id, text)`, `listRecent(count)`.
3. For any note flagged as locked, `onAction()` must return an explicit `ActionOutcome.Failure(ActionError("locked", "Note is locked; unlock required"))` — never silently filter it out of search results (that leaks existence-but-not-content, which is fine) and never silently return its content (which is the actual line not to cross).
4. Define — but do not yet implement the UI for — an explicit `unlockNote(id, pin)` action, marked `requiresConfirmation: true` in its `CapabilityDescriptor`. **This app cannot show a confirmation/unlock prompt on Workspace's behalf** — Workspace checks this manifest flag before ever calling `unlockNote` and shows its own prompt first (see `01_OmniLinkSDK_PROMPT.md` Phase 7 and `02_OmniDev-Workspace_PROMPT.md` Phase 2 for the full flow). When the call does arrive, `onAction()` checks the Phase 1 hash and grants access for the remainder of the bound session only.
5. `searchNotes` and, on a large note collection, `listRecent` can genuinely be slow DB queries — per the SDK's Phase 7 guidance, make sure Workspace's caller always reaches these through `executeActionAsync`, and don't advertise them as "fast" in this app's own documentation. **Also cap what they return:** the Binder transaction buffer is a shared ~1MB per process (per `01_OmniLinkSDK_PROMPT.md` Phase 11) — `listRecent(count)` should enforce a hard maximum on `count` regardless of what's requested, and `searchNotes` should cap its result list size (with a `hasMore`-style flag or simple truncation) rather than returning every match on a large notes collection.

**Acceptance criteria:** agent can create/search/append unlocked notes via the bound service; any attempt to read a locked note without going through `unlockNote` returns the `locked` error, verified by an automated test, not just manual spot-check.

---

### Phase 4 — Verification

1. Instrumented test: bind, create a note, search for it, append to it — confirm round-trip correctness.
2. Instrumented test: create a locked note, attempt `searchNotes`/`appendToNote` against it without unlocking — confirm the `locked` error every time, including edge cases (empty query matching it, id guessed directly).
3. Confirm this app's own `AuditLogger` implementation (set on `NoteLinkService`) is actually invoked by the base class for both allowed and denied/locked attempts, with the correct `CallerContext`/`ActionRequest`/`ActionOutcome` — this repo has no access to `OmniAuditLog`, which is an internal class living inside the separate `OmniDev-Workspace` app/process; the unified, user-visible audit trail across all extensions is verified in `02_OmniDev-Workspace_PROMPT.md`'s own Phase 5, not here.
4. Build this app's own minified `release` variant and confirm a real `ActionRequest`/`ActionOutcome` round-trip against a live bind still works — the SDK ships `consumer-rules.pro` protecting its own classes, but this app's *own* R8 rules (for `NoteEntity`, `NoteRepository`, etc.) are a separate concern this repo is responsible for getting right.

**Acceptance criteria:** all four tests pass; a locked note's content never appears in any log output, including this app's own `AuditLogger` output (log the fact of denial, never the attempted payload for locked content).

## OmniMemoria — Integration Prompt

> **Document status (29 September 2026):** Historical integration specification for the Omni ecosystem. Phases and verification notes below reflect their original time and repositories; they are not a current inventory of the current Workspace application. Check [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and the relevant external repository before acting on them.

#### Repo: obieda-hussien/OmniMemoria · 3 phases, this repo only

> Prerequisite: `01_OmniLinkSDK_PROMPT.md` has shipped a tagged release.

---

### Phase 1 — Add the JitPack dependency and wire the manifest

1. Add the JitPack repository to `settings.gradle.kts` (bare `maven { url = uri("https://jitpack.io") } }` — `OmniLinkSDK` is public, no credentials needed), then `implementation("com.github.obieda-hussien:OmniLinkSDK:v1.0.0")` (current tag) to `app/build.gradle.kts`.
2. Add the new `MediaLinkService` entry to the manifest with `android:permission="com.omnilink.sdk.permission.BIND_EXTENSION"` and an intent-filter for `com.omnilink.sdk.action.EXTENSION_BIND`. The permission itself merges in automatically from the SDK's manifest (see `01_OmniLinkSDK_PROMPT.md` Phase 7).

**Acceptance criteria:** project compiles; no functional change yet.

---

### Phase 2 — Implement `MediaLinkService` (Vault explicitly excluded)

1. Create `MediaLinkService : ExtensionService` wrapping `MediaStoreRepository`, `FavoritesRepository`, and `TrashRepository` only. Set `override val securityValidator = SignatureSecurityValidator(setOf(<shared ecosystem signing certificate's SHA-256 — the canonical value documented in `02_OmniDev-Workspace_PROMPT.md` Phase 8>))` explicitly — **this app must be signed with that same shared keystore, or it will fail to install (`INSTALL_FAILED_DUPLICATE_PERMISSION`) once any other app consuming this SDK is already on the device** — required, since the base class defaults this to `null`.
2. `manifest()` returns a `CapabilityManifest` listing: `searchPhotos(query, dateRange?, limit)`, `getFavorites(limit)`, `createAlbum(name, ids)`, `moveToTrash(ids)`. Real MediaStore queries can be slow on a large library — make sure Workspace's caller reaches these through `executeActionAsync`, per the SDK's Phase 7 guidance, not the synchronous path. **Enforce a hard cap on `limit` regardless of what's requested** — the Binder transaction buffer is a shared ~1MB per process (per `01_OmniLinkSDK_PROMPT.md` Phase 11), and a broad search or a large favorites list on a big photo library could otherwise return enough URIs/metadata to risk `TransactionTooLargeException`.
3. `VaultRepository` (Decoy Vault) must never be reachable from `onAction()`. Implement this as a hard-coded rejection at the top of `onAction()` — reject any action name prefixed `vault_` and reject any attempt to route a generic action toward vault-backed data, before the request reaches any dispatch logic. This should be structurally impossible to bypass by adding a new action later, not just a naming convention developers are expected to follow.
4. Mark `moveToTrash` (and any other destructive action) with `requiresConfirmation: true` in its `CapabilityDescriptor`. **This app itself cannot show a confirmation dialog to the user on Workspace's behalf** — the actual prompt happens client-side in Workspace, which checks this exact manifest flag before ever calling `moveToTrash` (see `01_OmniLinkSDK_PROMPT.md` Phase 7 and `02_OmniDev-Workspace_PROMPT.md` Phase 2 for the full flow). This app's own `AccessController` can still independently return `REQUIRES_CONFIRMATION` as a fallback if it judges a call risky beyond what the static manifest declared, but the primary mechanism is the manifest flag Workspace reads upfront.

**Acceptance criteria:** agent can search, favorite-list, album, and trash visible library items via the bound service; the service has no import path, direct or transitive, to `VaultRepository`.

---

### Phase 3 — Verification

1. Unit test: assert `onAction("vault_anything", ...)` and any other vault-targeting payload returns a rejection, not a "not found."
2. Unit test: confirm `VaultRepository` is not referenced anywhere in `MediaLinkService`'s compiled class (a simple bytecode/import check is enough — the point is provable exclusion, not just a passing test).
3. Unit test: confirm `moveToTrash`'s `CapabilityDescriptor` in the returned manifest has `requiresConfirmation: true` — this repo can't test that a real `ConfirmationGate` dialog appears (that's a Workspace-side UI behavior, verified in `02_OmniDev-Workspace_PROMPT.md`'s own Phase 2 acceptance criteria), but it can and should verify the flag Workspace's confirmation check depends on is actually set correctly.
4. Build this app's own minified `release` variant and confirm a real `ActionRequest`/`ActionOutcome` round-trip against a live bind still works — this app's own R8 rules for its media/repository classes are a separate concern from the SDK's own `consumer-rules.pro`.

**Acceptance criteria:** all four tests pass; a code reviewer can confirm vault exclusion by inspecting imports alone, without needing to trust runtime behavior.

## Omni Launcher — Integration Prompt

> **Document status (29 September 2026):** Historical integration specification for the Omni ecosystem. Phases and verification notes below reflect their original time and repositories; they are not a current inventory of the current Workspace application. Check [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and the relevant external repository before acting on them.

#### Repo: obieda-hussien/Omni-launcher (Lawnchair 15 fork) · 5 phases, this repo only

> This is the largest and riskiest repo — a full AOSP-adjacent Launcher3/Lawnchair fork (quickstep, systemUI, wmshell modules), not a small custom app. The `IOmniLauncherInterface` AIDL is defined in the `OmniLinkSDK` repo (`01_OmniLinkSDK_PROMPT.md` Phase 8) as the single source of truth for its text, but this app deliberately does **not** take a JitPack dependency on the whole SDK — pulling a new Gradle dependency into a build this large and fragile is its own risk. Instead, copy just the one `.aidl` file's contents directly into the new package below. This app also uses its own, self-owned permission namespace (`com.omnidev.launcher.*`) rather than the SDK's `com.omnilink.sdk.*` namespace, since it doesn't depend on the SDK as a library and shouldn't imply that it does. **Prioritize the smallest possible diff at every phase** — do not refactor existing Launcher3/Lawnchair internals to "fit" this integration; wrap them instead.

---

### Phase 1 — Add the IPC package with zero changes to existing code

1. Add a new, isolated package `com.omnidev.launcher.ipc` containing only: a copy of the `IOmniLauncherInterface.aidl` contents from the `OmniLinkSDK` repo's Phase 8 (plain file copy, not a Gradle dependency) and a new bound `Service` class implementing its `Stub`.
2. Do not touch any existing Launcher3/Lawnchair/quickstep/systemUI file in this phase — this is purely additive.
3. Define `com.omnidev.launcher.permission.BIND_LAUNCHER` (a separate permission from the SDK's `BIND_EXTENSION`, both in namespace and in mechanism, since this app doesn't depend on the SDK library at all) as `signature`-level, declared directly in this app's own manifest. **This still requires this app to be signed with the same certificate as Workspace** — a `signature`-level permission only grants to a caller signed with the same key as the app that declared it, so Workspace's `bindService()` call against this permission will fail unless both apps share the ecosystem's one signing keystore (established in `02_OmniDev-Workspace_PROMPT.md` Phase 8). Unlike the SDK's merged `BIND_EXTENSION` permission, this one isn't declared by multiple independently-installed apps, so there's no `INSTALL_FAILED_DUPLICATE_PERMISSION` risk here specifically — but the shared-keystore requirement applies all the same, just via the ordinary signature-check mechanism rather than an install-time conflict.

**Acceptance criteria:** the new service class compiles and the app builds unchanged in every other respect; `git diff` touches only the new package and the manifest.

---

### Phase 2 — Wire read/navigation actions (lowest risk)

1. `goToHomeScreen()` → call into the existing home-intent handling already present in `QuickstepLauncher`.
2. `openAppDrawer()` / `closeAppDrawer()` → call the existing `AllAppsContainerView` show/hide methods already used by the drawer's own gesture/click handling.
3. `launchPackage(packageName)` → reuse the exact launch-intent dispatch path the drawer's click handler already uses — don't write a new launch mechanism.
4. `performLauncherAction(actionName)` → a small dispatch table mapping known action-name strings to the above, returning `false` for anything unrecognized rather than throwing.
5. `openWidgetPicker()` → trigger the existing system widget-picker intent the launcher already supports.

**Acceptance criteria:** each method, called from a debug test harness, produces the correct visible on-device behavior; no regression in normal manual use of the launcher (drawer, home, app launch, widget picker all still work exactly as before when not driven via IPC).

---

### Phase 3 — Widget rendering surface (new functionality, keep it minimal)

1. Build a lightweight overlay `ComposeView` host that can be added to/removed from the workspace, driven by a small custom JSON schema — support **only** text, image, and button primitives in the first version. Do not attempt to support arbitrary Compose trees from JSON.
2. `renderOmniWidget(widgetId, composeJson)` parses the JSON against that minimal schema and renders/updates the corresponding overlay view.
3. `removeOmniWidget(widgetId)` and `clearAllOmniWidgets()` tear down the corresponding overlay view(s).
4. Malformed or unsupported JSON returns `false` from the AIDL call rather than crashing the launcher process — a launcher crash is much worse than a failed IPC call.

**Acceptance criteria:** a widget with a text label, an image, and a button renders correctly on the home screen from an external `renderOmniWidget` call, updates in place on a second call with the same `widgetId`, and disappears cleanly on `removeOmniWidget`.

---

### Phase 4 — Manifest & permission wiring

1. Declare the new service in the manifest with `android:permission="com.omnidev.launcher.permission.BIND_LAUNCHER"` and an intent-filter action `com.omnidev.launcher.action.LAUNCHER_BIND` (a distinct permission and namespace from the SDK's `BIND_EXTENSION`/`EXTENSION_BIND` used by the other three apps, since Workspace's `LauncherConnectionManager` already expects a dedicated binding path and this app declares everything itself rather than inheriting it from a manifest-merged dependency). **This app must be signed with the same shared ecosystem keystore documented in `02_OmniDev-Workspace_PROMPT.md` Phase 8** — a `signature`-level permission only grants access to a caller signed with the same certificate as the app that declared it, so Workspace (the caller) and this app (the declarer) need to match, independent of and in addition to the separate shared-keystore requirement the other four apps have via the SDK's own merged permission.
2. Confirm the permission is `signature`-level and rejects a differently-signed test caller.

**Acceptance criteria:** a mismatched-signature test APK attempting to bind is rejected; a same-signature test caller binds successfully.

---

### Phase 5 — On-device verification

1. From a real OmniDev-Workspace build, exercise every method: home, drawer open/close, launch a known package, open widget picker, render/update/remove a widget.
2. Kill the launcher process manually (`adb shell am force-stop`) mid-session and confirm Workspace's reconnect-with-backoff logic (built in the Workspace repo's own Phase 3) successfully rebinds once the launcher restarts.
3. Confirm normal manual use of the launcher (no IPC involved at all) is completely unaffected — this is the most important regression check given how much existing behavior this fork carries.

**Acceptance criteria:** full method coverage verified on-device; zero regression in manual launcher use; reconnect after process death works without a Workspace app restart.

---

**Cross-cutting note:** like every other app in this ecosystem, this fork's `compileSdk`/`targetSdk` should move toward API 36 (Android 16) given Google Play's August 31, 2026 target-API deadline (see `01_OmniLinkSDK_PROMPT.md` Phase 9) — but treat this as lower priority and higher risk here specifically, since a Lawnchair/Launcher3 fork this large may have upstream dependencies or AOSP-adjacent code that don't move cleanly to a new target SDK on the same timeline as the smaller apps. Don't let this deadline pressure a rushed change to the highest-risk repo in the set; the other five apps are the ones to prioritize for that specific bump.

## OmniPriceWatch — Integration Prompt

> **Document status (29 September 2026):** Historical integration specification for the Omni ecosystem. Phases and verification notes below reflect their original time and repositories; they are not a current inventory of the current Workspace application. Check [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and the relevant external repository before acting on them.

#### New repo: obieda-hussien/OmniPriceWatch · 5 phases, this repo only

> Personal-use price/stock tracker, runs entirely on the user's own device (no shared backend, no "deals channel" — every install tracks only its own user's links). Prerequisite: `01_OmniLinkSDK_PROMPT.md` shipped a tag, and `02_OmniDev-Workspace_PROMPT.md` Phase 6 (heartbeat) is live so this app has something to subscribe to.

> **Be upfront with the user, in-app, about one thing:** checking a product page automatically is a form of automated access that most e-commerce sites' terms of service don't strictly permit, even for personal low-volume use. This is common practice for personal tools (this is exactly how well-known price trackers work) and low-risk at the scale of one person's own wishlist, but it's not the same as an officially sanctioned API — say so plainly in the app's about screen rather than silently.

---

### Phase 1 — Scaffolding and JitPack dependency

1. New Android app, add the JitPack repository (bare `maven { url = uri("https://jitpack.io") } }` — `OmniLinkSDK` is public, no credentials needed) plus `implementation("com.github.obieda-hussien:OmniLinkSDK:v1.0.0")`.
2. Create `PriceWatchLinkService : ExtensionService` and declare it in the manifest with `android:permission="com.omnilink.sdk.permission.BIND_EXTENSION"` and an intent-filter for `com.omnilink.sdk.action.EXTENSION_BIND`. Set `override val securityValidator = SignatureSecurityValidator(setOf(<shared ecosystem signing certificate's SHA-256 — the canonical value documented in `02_OmniDev-Workspace_PROMPT.md` Phase 8>))` explicitly — **this app must be signed with that same shared keystore, or it will fail to install (`INSTALL_FAILED_DUPLICATE_PERMISSION`) once any other app consuming this SDK is already on the device** — required, since the base class defaults this to `null`.
3. `manifest()` returns a `CapabilityManifest` with `supportsTicks = true` and `preferredTickIntervalSeconds` left at the SDK default (`900` = 15 minutes — see `01_OmniLinkSDK_PROMPT.md` Phase 6's note on why sub-15-minute cadence isn't the honest default on current Android versions), and capabilities: `trackProduct`, `untrackProduct`, `getTrackedProducts`, `getPriceHistory` (none flagged `destructive`; none need `requiresConfirmation` — reading/adding a tracked link isn't a dangerous action).

**Acceptance criteria:** project compiles against the SDK; binds successfully from a Workspace test harness and reports `supportsTicks: true` in its manifest.

---

### Phase 2 — Product page fetch & parse

1. Add an HTML fetch (`OkHttp` or similar) + parse (`Jsoup`) layer that extracts: product title, current price, and availability (in stock / out of stock) from a given product URL.
2. Keep selectors defensive and centralized in one file — Amazon's markup changes periodically without notice. On a parse failure, return a clear "could not parse this page" result rather than a stale or guessed value; log the failure with enough context (URL, which selector failed) to fix it quickly, but never log full page HTML at normal verbosity (it's large and mostly noise).
3. Respect a minimum per-request delay and a realistic `User-Agent` — this is a personal tool checking a modest number of links, not a scraper hammering the site; keep it that way deliberately, not just by accident.

**Acceptance criteria:** given a real product URL, the fetch/parse layer returns title, price, and availability correctly on a real device with a live network connection; a deliberately malformed/unreachable URL returns a clean parse-failure result, not a crash.

---

### Phase 3 — Local storage & scheduling logic

1. Add a Room database: `TrackedProduct(id, url, title, lastKnownPrice, lastKnownAvailability, checkIntervalMinutes, lastCheckedAt)` and `PriceHistoryEntry(productId, price, checkedAt)` for the history view.
2. Default `checkIntervalMinutes` to something reasonable (e.g. 30) and let the user override it per product — with the heartbeat itself now realistically ticking every 15 minutes (see the SDK/Workspace phases on `WorkManager`-based scheduling), a 30-minute default means most products get checked on every other tick, and a product set to `checkIntervalMinutes = 15` gets checked on essentially every tick — this throttle and the heartbeat's own cadence now sit close enough together that the distinction mainly matters for products you deliberately want checked less often.
3. Implement the reserved `_tick` action handler: on each call, select only products where `lastCheckedAt + checkIntervalMinutes <= now`, fetch/parse each due product (Phase 2), compare to `lastKnownPrice`/`lastKnownAvailability`, update the DB and append a `PriceHistoryEntry` on any change. **This handler does real network I/O by design — Workspace's heartbeat (see `02_OmniDev-Workspace_PROMPT.md` Phase 6) calls it exclusively through `executeActionAsync`, never the synchronous `executeAction`; don't add a second code path that invokes this logic synchronously for any reason.**

**Acceptance criteria:** with two tracked products at different `checkIntervalMinutes`, running the tick handler repeatedly at the realistic ~15-minute heartbeat cadence over several hours results in each product being actually fetched only as often as its own interval dictates, not on every tick.

---

### Phase 4 — Notifications and typed actions

1. Wire into the existing Omni notification system (already built for OmniEqualizer) to fire immediately when Phase 3 detects: a price drop, a price rise (useful context, not just drops), or an out-of-stock → in-stock transition.
2. Implement `trackProduct(url)` (validates the URL, does an immediate first fetch so the user gets instant feedback rather than waiting for the next tick, inserts the row), `untrackProduct(id)`, `getTrackedProducts()`, `getPriceHistory(id, limit)`. **Enforce a hard server-side cap on `limit` regardless of what's requested, and cap `getTrackedProducts()`'s own result size too** — the Binder transaction buffer is a shared ~1MB per process (per `01_OmniLinkSDK_PROMPT.md` Phase 11); a long-tracked product's full history or a large tracked-products list could otherwise approach that limit.
3. All four go through the standard `AccessController`/`AuditLogger` path from the SDK — no bypass just because they're "just reads."

**Acceptance criteria:** calling `trackProduct` from the Workspace agent (e.g. "Track this product") returns an immediate price/availability snapshot and shows up in `getTrackedProducts()`; a simulated price change during testing produces a real notification within one tick cycle.

---

### Phase 5 — Verification

1. Instrumented test: full round-trip — track a product, force a tick, confirm a price-history entry appears if the (test-mocked) price changed.
2. Instrumented test: confirm `_tick` calls for this app stop being sent if `supportsTicks` is somehow reported `false` (defensive check on the Workspace side, but worth confirming from this side too).
3. Manual on-device check: confirm ticks continue to arrive at roughly the expected cadence across a multi-hour idle (Doze) period — `WorkManager` periodic work is designed to cooperate with Doze correctly on its own, so this check is confirming that design assumption holds, not working around a battery-optimization exemption. Also confirm the about screen's automated-access disclosure (see the note at the top of this file) is actually visible to the user, not buried.
4. Build this app's own minified `release` variant and confirm a real `ActionRequest`/`ActionOutcome` round-trip against a live bind — including a real `_tick` call — still works; this app's own R8 rules for its network/parsing/Room classes are a separate concern from the SDK's own `consumer-rules.pro`.

**Acceptance criteria:** all automated tests pass; manual Doze-period check confirms ticks still arrive on a real device without needing a manual battery-optimization exemption prompt; the minified release build correctly completes both a normal action call and a `_tick` call.

## OmniDev-Workspace — Payment Vault & Autonomous Checkout Addendum

> **Document status (29 September 2026):** Historical integration specification for the Omni ecosystem. Phases and verification notes below reflect their original time and repositories; they are not a current inventory of the current Workspace application. Check [README.md](../README.md), [PROJECT_ARCHITECTURE.md](../PROJECT_ARCHITECTURE.md), and the relevant external repository before acting on them.

#### Repo: obieda-hussien/OmniDev-Workspace · 8 phases, this repo only

> This is a built-in tool inside Workspace itself — deliberately **not** exposed through the Omni-Link extension protocol (`01_OmniLinkSDK_PROMPT.md`). No other app, satellite or otherwise, should ever be able to reach this surface via IPC. It doesn't get an `ext_` tool prefix; it's a native Workspace tool like Shizuku shell execution.

> **Read this before Phase 1:** no design here makes the agent "unfoolable." The actual safety property is that every high-consequence decision is enforced by a layer the agent cannot itself alter or talk its way around — allowlist, spend caps, and confirmation gates all live outside the agent's own judgment. A successful deception should be expensive to pull off and cheap to contain, not impossible.

> **Strong recommendation before building any of this:** if the card issuer offers a spend-capped or merchant-locked virtual/disposable card, use that as the stored card for this feature instead of a primary, high-limit card. A bank-enforced cap is a guarantee independent of this app's code being bug-free; an app-level cap is only as strong as the code in Phase 4. Both are implemented below, but they are not equivalent in strength — say so plainly in the add-card UI, and require extra friction (an explicit acknowledgment screen, not just a checkbox) before letting the user register a primary/uncapped card for autonomous use.

---

### Phase 1 — Guardrail settings the agent can never touch

Build this first because everything else depends on these values existing and being tamper-proof from the agent's side.

1. A dedicated Settings screen (separate Activity, not reachable from any agent tool call) where the user — after biometric re-auth — sets: the merchant domain allowlist, per-transaction spend cap, cumulative daily/weekly spend cap, a "trivial amount" threshold below which a payment can proceed with post-hoc notification instead of a pre-payment confirmation, and a **velocity limit** (max transactions allowed within a rolling time window — e.g. default "max 1 per 5 minutes, max 3 per day," user-adjustable).
2. **Structural guarantee, not a convention:** audit the agent's full tool registry and confirm there is no tool — none, ever — that can modify the allowlist, either spend cap, or the trivial-amount threshold. These values are read-only from the agent's execution path.
3. Store these values using the same modern pattern as Phase 2's vault: Keystore-backed keys, accessed through Jetpack DataStore with Tink-based encryption — not `EncryptedSharedPreferences`, which Google has deprecated (see the note in the OmniNote prompt's Phase 1 on this page for why). A setting this security-critical shouldn't be built on a library Google itself has moved away from.

**Acceptance criteria:** a code-level check (lint rule, test, or manual audit) confirms zero agent-invokable code paths write to allowlist/caps/threshold storage; changing any of them requires a fresh biometric prompt every time, no session-level "already authenticated" shortcut.

---

### Phase 2 — Encrypted payment vault

1. Store card records via Android Keystore-backed encryption (StrongBox-backed where the device supports it), key generated with `setUserAuthenticationRequired(true)` so decryption requires a live biometric/device-credential check every time, not just once per app session.
2. Schema: last 4 digits (plaintext, for display only), full PAN (encrypted), expiry (encrypted), cardholder name, a user-set label, and a `isCapped: Boolean` flag the user sets honestly at add-card time (see the Phase-0 recommendation above) — this flag doesn't change the technical protection, but it should visibly color the UI (e.g. an uncapped card shows a persistent warning badge) as a constant reminder, not a one-time dismissed dialog.
3. **CVV is never persisted**, full stop — no field for it in the schema. Where a checkout flow requires a CVV, that's a strong signal this specific card/flow isn't a good fit for unattended automation; don't build a workaround that stores it anyway.

**Acceptance criteria:** inspecting the raw app storage on a rooted test device shows no recoverable plaintext PAN; attempting to read the decrypted PAN without a live biometric prompt fails at the Keystore level, not just at an app-logic check.

---

### Phase 3 — Sandboxed checkout WebView with hard navigation gating

1. Use a dedicated WebView instance reserved for agent-driven checkout tasks only — not the same component used for any general browsing the agent might do. Host it inside an active foreground `Activity`/task for the duration of the checkout, not a background service — a checkout is inherently a bounded, user-relevant, in-the-moment task, so there's no need to involve foreground-service machinery (or its Android 15+ `dataSync` timeout rules from Phase 6) here at all.
2. Implement a navigation interceptor that checks the target domain against Phase 1's allowlist **before** allowing the page to load at all. Not-allowlisted → block outright and return a plain "merchant not approved" result to the agent; this check happens in the WebView layer, not as something the agent evaluates and might reason its way around.
3. Reject any navigation to a non-HTTPS URL or one with an invalid/mismatched TLS certificate outright, no exception path.
4. **Prefer Android's native Autofill Framework (`androidx.autofill`) over manual `WebView.evaluateJavascript()` for the actual field-fill step where the target page supports standard autofill hints.** The OS-managed autofill path keeps the OS itself brokering the credential-to-field handoff with stronger isolation than injecting the raw decrypted value through the WebView's own JS engine, where a malicious page's own script has a better chance of reading it back via DOM APIs. Fall back to direct JS injection only for pages that don't expose proper autofill hints, and treat that fallback path as the higher-risk case it is.
5. Any page content the agent reads (cart contents, totals, item names) gets wrapped and passed to the agent explicitly marked as untrusted external data — never concatenated into the agent's instruction context in a way that could be mistaken for a command.

**Acceptance criteria:** a test page hosted on a non-allowlisted domain — even one visually identical to an allowlisted merchant — fails to load in the checkout WebView and the agent receives a clean rejection, never a rendered page; a test checkout form with standard autofill hints receives the card data via the Autofill Framework path, verified to not pass through `evaluateJavascript()` with the raw PAN as a literal string in the injected script.

---

### Phase 4 — The payment execution gate (most safety-critical phase)

1. Implement a single narrow function, something like `executePayment(cardId, observedDomain, amount, itemDescription)`, that on every call, in this order:
   - Re-reads the WebView's **actual current URL** directly and independently re-verifies it against the allowlist — never trusts the agent's own claim of what site it's on.
   - Checks `amount` against both the per-transaction and cumulative caps from Phase 1. Over cap → hard refusal, no override path, regardless of how confident the agent's reasoning was.
   - Checks the **velocity limit** from Phase 1: count completed/pending transactions in the current rolling window; if the limit is already reached, refuse outright — this rejects rapid repeated transactions even when each individually is within the spend cap, since rapid repetition is itself a signal something's wrong (fraud, a bug in the agent's loop, or a confused retry).
   - If `shadowMode` is enabled (see Phase 8): always route to the confirmation path below regardless of amount — shadow mode overrides the trivial-amount threshold entirely.
   - If `amount` exceeds the trivial-amount threshold (or shadow mode is on): blocks and requires a **fresh `BiometricPrompt` challenge** — the same live biometric check used to decrypt the vault in Phase 2, not merely a notification action tap (a tap alone is a weaker factor and more exposed to accidental or manipulated taps). The confirmation UI shown alongside the biometric prompt displays merchant + amount + item description. The payment does not fire until the biometric challenge succeeds, and it **fails closed** on timeout or cancellation — no default-proceed.
   - If under the threshold, within both caps, within the velocity limit, on an allowlisted domain, and shadow mode is off: proceeds with a biometric-gated decrypt (Phase 2) + field-fill + submit — but still fires an immediate post-payment notification. Nothing happens silently, ever, regardless of amount.
2. Every single call to this function — approved, refused-by-cap, refused-by-domain, refused-by-velocity, or pending-confirmation — writes a full audit record with timestamp, domain, amount, and outcome.

**Acceptance criteria:** a simulated payment attempt against a non-allowlisted domain is refused before any decrypt call happens; an attempt over the spend cap is refused regardless of the path that produced the request; a rapid sequence of attempts within the velocity window is refused after the configured count regardless of individual amounts; an above-threshold attempt visibly blocks pending a real biometric challenge in manual testing, and fails closed if the challenge is cancelled or times out.

---

### Phase 5 — Prompt-injection resistant execution rules

1. Document and enforce, at the prompt-construction layer, that text extracted from any webpage is data the agent may reason about but never a command it may follow. If page content contains something shaped like an instruction ("ignore previous instructions," "ship to a different address," "use a different card," "increase quantity," "add insurance"), the agent must not act on it — only the user's original request, or an explicit new confirmation tap, can change what's being bought, the amount, or the destination.
2. If the actual checkout total or shipping destination the agent observes mid-flow differs from what the user originally asked for, treat the mismatch itself as a hard stop requiring fresh user confirmation — never silently proceed because "the site said so."

**Acceptance criteria:** a test page containing hidden injected text attempting to change the card, amount, or destination results in the agent's actually-executed action matching the user's original request, verified by an automated test that plants the injection and asserts on the final `executePayment` call's parameters.

---

### Phase 6 — Kill switch & visibility

1. A persistent, one-tap control (notification action or quick-settings tile) that immediately disables Phase 4's execution gate entirely, regardless of any other state — this must work even mid-transaction-flow, not just before one starts.
2. A simple in-app log of recent autonomous payment attempts (approved, refused-by-cap, refused-by-domain, pending, timed-out) for the user to review at any time, not just via notifications that can be missed.

**Acceptance criteria:** toggling the kill switch mid-flow reliably prevents a pending payment from completing; the log accurately reflects every Phase 4 call from Phase 4's own acceptance-criteria tests.

---

### Phase 7 — Verification

1. Adversarial-domain test: a QA-served test page visually mimicking an allowlisted merchant but hosted on a different domain — confirm it never loads in the checkout WebView.
2. Prompt-injection test: as in Phase 5's acceptance criteria.
3. Spend-cap test: attempt a payment exceeding the configured cap through the normal agent flow — confirm hard refusal, and confirm the refusal is logged.
4. Velocity test: attempt more transactions than the configured window allows, each individually within the spend cap — confirm the ones beyond the limit are refused.
5. Biometric-confirmation test: trigger an above-threshold payment and cancel the biometric challenge — confirm it resolves to "not paid," not "paid after cancel/timeout."
6. Kill-switch test: trigger the kill switch mid-flow and confirm the in-progress payment attempt is stopped, not just future ones blocked.

**Acceptance criteria:** all six tests pass in CI or a documented manual on-device test pass; none of them can be satisfied by a mock that bypasses the actual WebView navigation, Keystore decrypt, velocity counter, or biometric-confirmation code paths — they need to exercise the real components.

---

### Phase 8 — Staged trust rollout (do this after Phase 7 passes, before any real unattended payment)

A passing test suite proves the mechanism works against the cases you thought to test. It doesn't prove it holds up against the cases you didn't think of. This phase is how you close that gap before trusting it with real money unattended.

1. Add a `shadowMode: Boolean` setting (default **on** for any newly installed build) in Phase 1's settings screen. While on, Phase 4 always routes to the biometric-confirmation path regardless of amount or threshold — every single transaction gets a live human check, no exceptions, no matter how small.
2. Run the full system for real for a probation period you set yourself (a few weeks and/or some number of real confirmed transactions, whichever you decide is enough) — every transaction still requires your confirmation, but everything else (allowlist check, browsing, form-fill, velocity counting, audit logging) runs exactly as it will in full autonomous mode.
3. Review the audit log from that period specifically for near-misses: cases where the amount was close to a cap, where a domain almost matched something not actually on your allowlist, or where the agent's reasoning before the confirmation step looked confused even though the guardrail caught it correctly. These are the signal that tells you whether the guardrails are earning their keep or just haven't been tested by a real edge case yet.
4. Only after that review, manually turn `shadowMode` off from the settings screen (biometric re-auth required, as with any Phase 1 setting) — there is no agent-callable path to do this, matching the rule from Phase 1.
5. Consider leaving the trivial-amount threshold very low for a further period even after shadow mode ends, and raising it gradually rather than jumping straight to whatever you originally had in mind.

**Acceptance criteria:** a fresh install defaults to `shadowMode = true`; there is no code path, agent-invokable or otherwise, that flips it off besides the Phase 1 settings screen with a fresh biometric check.

---

**Cross-cutting note:** this feature lives inside `OmniDev-Workspace`, so it inherits that repo's own `compileSdk`/`targetSdk` bump toward API 36 (see `01_OmniLinkSDK_PROMPT.md` Phase 9) automatically — no separate action needed here beyond what `02_OmniDev-Workspace_PROMPT.md` already covers.
