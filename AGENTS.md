# Agent contribution protocol

This file applies to authorized contributors to OmniDev Workspace. Read CONTRIBUTING.md, the numbered root prompt for the assigned repository, and the current code before editing. Historical prompts are the work queue and require reconciliation against the checked-out commit.

## Leadership and handoff

The coordinating assistant and Codex lead OmniDev Workspace. They assign areas, review contributor branches, resolve integration conflicts and perform merges after all latest-head CI gates pass. Obieda retains final authority and his assistant's review follows the lead review.

opencode and Antigravity are implementation contributors. Work only in the area and files assigned by the lead, never merge any pull request, and hand the branch, evidence and remaining limitations to the lead. Antigravity receives work when its runtime is available.

Use repository-local Git identity user.name obieda-hussien and user.email bis.2410423@eia.edu.eg for authorized commits. Credentials are supplied at runtime and must never be committed.

## Delivery and review

- Use one branch per agent and topic. Names are agent/codex-<topic>, agent/opencode-<topic>, or agent/antigravity-<topic>.
- Never push directly to main. Every change lands through a pull request.
- Claim one area at a time in the PR description, with exact files, interfaces, prompt number and acceptance checks. Search open PRs before claiming it.
- One writer owns each file at a time. Obtain a handoff through the review loop before touching a file claimed by another contributor.
- Keep work within one repository per session. Satellite implementation belongs in its own repository.
- Every CI gate must be green on the latest PR head before merge. Review the diff and test evidence before merge. Obieda and the coordinating reviewer retain acceptance and merge review.
- Keep failing scope and security guards intact. Fix the implementation. Identify device-only checks honestly.
- Do not expose tokens, session data, signing keys or personal messages in commits, PRs or logs.

## File ownership and initial allocation

Paths below are relative to app/src/main/java/com/omnidev/workspace unless otherwise stated. Initial allocations are coordination assignments, not evidence that an external agent has started.

| Area | Contributor | Owned files and boundaries |
|---|---|---|
| Messaging and runtime | Codex with coordinating reviewer | data/integration/Telegram*.kt, data/integration/WhatsAppBridge*.kt, data/autopilot/**, domain/autopilot/**, domain/taskstate/**, domain/engine/**, whatsapp-bridge/** |
| OmniLink consumer integration | opencode | data/ipc/**, data/tools/OmniLink*.kt, corresponding IPC/AIDL contracts and integration tests. SDK protocol changes require a separately justified SDK PR. |
| Workspace task UI | Antigravity | ui/chat/**, ui/settings/** and task presentation surfaces. Coordinate ViewModel and runtime interface changes with runtime owner. |
| Satellite consumers | Separately claimed by repo | OmniEqualizer, OmniNote, OmniMemoria and Omni-launcher. Each claim names one repository and exact files before implementation. |

Tests follow the owner of the behavior under test. Shared files need explicit handoff before editing, including app/build.gradle.kts, manifests, Room database/entities/DAOs/migrations, dependency catalogs, DI registries, tool registries, strings, root prompts and workflows. Do not infer ownership of a shared file from its directory.

## Existing PR reservations

- #478 owns process-recovery instrumentation and its emulator scripts. Keep it in runtime verification. Its .github/scripts/run-ui-regressions.sh change is an explicit shared-file reservation.
- #479 owns messaging transport contracts, Telegram subscription handling and owner-scoped WhatsApp bridge ingestion. Keep it in messaging/runtime.
- #476 is a separate Compose dependency migration. Do not fold it into task UI work or bypass its compile gate.

Review current open PRs again when claiming work because this snapshot can change.

## Queue and integration baseline

Read 00_INTEGRATION_ORDER.md first, then prompts 01 through 08 for the appropriate repository. Completed SDK phases do not create new SDK work. Consumer gaps must cite source evidence. PaymentVault is a Workspace-native addendum and is excluded from extension IPC.

The Oct 1 Codex task about Omni-launcher made no code change and ended with an unanswered scope question. It reserves no files. Current launcher code must still be reconciled independently. 07_OmniPriceWatch_PROMPT.md is queued design input. No PriceWatch repository is established in this review.

Before handing off, record changed files, checks, remaining acceptance work and the next owner in the PR. Contributors implement scoped changes. The coordinating reviewer reviews integration and resolves overlap before merge.
