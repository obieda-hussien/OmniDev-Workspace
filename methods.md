# Method log (approved fixes; use count). Kept on the agent-state branch.
### Codex Cloud Gradle OOM (daemon disappears in compileNormDebugKotlin)
- Fix: gradle.properties with org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m, kotlin.daemon.jvm.options=-Xmx1g, kotlin.compiler.execution.strategy=in-process, org.gradle.workers.max=1, org.gradle.daemon=false in ~/.gradle and /workspace/.omnidev/gradle (GRADLE_USER_HOME). Set in the published env install script.
- Limits: Codex plan quota; 8 GiB container. Use count: 1 (flags version passed, 1761 tests). Persistent version under verification. Updated 2026-12-08.
### Antigravity (agy) sign-in survives a wipe
- Fix: vault login "Antigravity CLI refresh token (agy)" (refresh token only, the full 588-byte profile exceeds the 512-byte vault limit). Restore: tools vault write-file, then ~/omni-chain/restore-agy-token.sh <path>. User allowed sandbox use once.
- Use count: 1 (agy -p answered after rebuild). Updated 2026-12-08.
### Durable agent state
- Fix: orphan branch agent-state of obieda-hussien/OmniDev-Workspace holds queue.jsonl, methods.md, harness scripts; ~/omni-chain/state-sync.sh push|pull. Use count: 1. Updated 2026-12-08.
### Method: muse-active-learning (consulted when stuck)
- What: upstream skill for recall-then-search-then-ask when blocked. Files: skills/muse-active-learning/ (SKILL.md, LOCAL-RULES.md, templates/). LOCAL-RULES.md overrides: suggest only, no install/run without user or main yes, auto-promotion and AGENTS router disabled.
- Source: github.com/shuo4476-ship-it/muse-active-learning, MIT, created 2026-12-06. Use count: 0 (installed 2026-12-08 on the user's instruction).
### Codex Cloud Gradle OOM: persistence outcome (2026-12-08 9:45 PM)
- Flags in the prompt: PASS (6m11s, 1,761 tests, 1,760 passed). Persistent settings via published install script block, then via activate.sh + start skill: FAIL twice (fresh tasks at 9:08 and 9:29 PM, no flags): properties files absent before and after activation, Gradle daemon disappeared in :app:compileNormDebugKotlin. The task container evidently keeps the older cached setup; republishing did not change it.
- Decision (main, 9:24 PM): stop spending quota. Split: Codex Cloud does neural-core, docs and builds with explicit flags in the prompt; CI builds the APK. Never claim Codex builds the app by default.
