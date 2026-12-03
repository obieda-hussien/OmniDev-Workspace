# Google mutations implementation plan

**Goal:** Add controllable Google writes, publication, deletion and sharing to Omni.
**Architecture:** Separate local account-specific grants by service and operation, request minimal Google OAuth scopes, and bind on-device approval to the exact request. Existing read grants never authorize mutation. External writes are never automatically retried after an ambiguous response.
**Tech stack:** Kotlin/Java, Compose, Google Play services authorization, OkHttp, JUnit, Android 11 CI.

- [ ] Drive phase: unit-test exact destination/recipient/operation parsing; wire a distinct drive.file consent in Linked accounts for each operation category; expose folder creation and rename, reversible trash and named-recipient file sharing. No ownership transfer, public links, permanent deletion, or folder sharing in this phase. Require explicit approval on each mutation. Verify response IDs and test blocked scopes, canceled approval, and OAuth on Admin.
- [ ] Editors phase: per-resource Docs, Sheets, Slides edits using drive.file where applicable; validate bounds and revision/conditional updates; test stale edits.
- [ ] Calendar, Tasks, Contacts and Forms: separately granted per-service create/update and removal where Google permits; invitations and publication separately confirmed, never inferred from create access.
- [ ] Creator and collaboration: upload selected files as private using Android document picker and streaming; verify target channel and actual publishing status; require separate publish/remove approval. Restrict Google Chat send to an exact selected space, with confirmed content.
- [ ] CI + device verification: exact-head Android, API30 and security gate; sandbox Google account smoke test; verify revoke path and no secret logging.
