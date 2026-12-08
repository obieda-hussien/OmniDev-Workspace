# Method log (approved fixes; use count). Kept on the agent-state branch.
### Codex Cloud Gradle OOM (daemon disappears in compileNormDebugKotlin)
- Fix: gradle.properties with org.gradle.jvmargs=-Xmx1536m -XX:MaxMetaspaceSize=512m, kotlin.daemon.jvm.options=-Xmx1g, kotlin.compiler.execution.strategy=in-process, org.gradle.workers.max=1, org.gradle.daemon=false in ~/.gradle and /workspace/.omnidev/gradle (GRADLE_USER_HOME). Set in the published env install script.
- Limits: Codex plan quota; 8 GiB container. Use count: 1 (flags version passed, 1761 tests). Persistent version under verification. Updated 2026-12-08.
### Antigravity (agy) sign-in survives a wipe
- Fix: vault login "Antigravity CLI refresh token (agy)" (refresh token only, the full 588-byte profile exceeds the 512-byte vault limit). Restore: tools vault write-file, then ~/omni-chain/restore-agy-token.sh <path>. User allowed sandbox use once.
- Use count: 1 (agy -p answered after rebuild). Updated 2026-12-08.
### Durable agent state
- Fix: orphan branch agent-state of obieda-hussien/OmniDev-Workspace holds queue.jsonl, methods.md, harness scripts; ~/omni-chain/state-sync.sh push|pull. Use count: 1. Updated 2026-12-08.
