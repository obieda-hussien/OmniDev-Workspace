# Offline Agent and Team recovery replay

Run `bash scripts/test_offline_recovery.sh` once the pinned Gradle distribution,
Android SDK and dependencies are cached. The Admin JVM test variant includes both
Agent and Team source sets. Runtime calls are fakes; no model API, browser,
Android device, credentials, exported conversation or Telegram session is used.

The authored fixture simulates a truncated text tool call and then blank,
token-heavy provider replies. It checks the production parser and preflight
together (including rejection of a valid peer in the same batch and redaction
of a synthetic canary), the progress budget, the real Agent pipeline's terminal
error, and the Team worker retry classifier's bounded response to that same
failure. Team coverage here is a policy replay, not an end-to-end live swarm.

Read the JUnit report under `app/build/test-results/testAdminDebugUnitTest`.
Do not use this suite to claim a particular model, real target website or
physical device reproduced the bug. Add only authored fixtures and assert
an observable contract (dispatch, blocked output, evidence or recovery limit).
