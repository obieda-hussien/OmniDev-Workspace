# Google Docs, Sheets and Slides in Linked accounts

For an advanced edition, open **Settings → Linked accounts → Google Docs, Sheets
& Slides**. Enter a Google account already added in Android, choose a service,
and review the native Google consent. Every service is off by default. Enabling
one does not enable another, Drive, Calendar, or Gmail.

The native integrations use the standalone read-only scopes for
[Docs](https://developers.google.com/workspace/docs/api/auth),
[Sheets](https://developers.google.com/workspace/sheets/api/scopes), and
[Slides](https://developers.google.com/workspace/slides/api/scopes).
Google grants read permission for the selected service on that account.
Omni offers only explicit resource reads, not listing or searching the
account, editing files, or sharing them. Supply the exact resource ID.
For Sheets, select an explicit A1 cell or rectangular range of at most 200
cells, plus an optional literal tab name. Docs previews cover the first
document tab's body text, and Slides previews cover directly placed text
shapes on the first 15 slides; neither is a pixel-perfect copy. Text can
be sent to the selected AI provider in the requested conversation.

Disable a service for an account to stop future local tool reads. Omni
checks the local permission around requests and before releasing results.
This does not disconnect another Google integration, revoke authorization
in the Google Account, or remove content already shared in a chat. Tokens
are not saved by Omni.

To run this feature, maintainers must enable the corresponding APIs in the
Google Cloud project and configure the Android OAuth client for the exact
APK package and signing SHA-1. Google classifies the editor scopes as
sensitive; consent verification and any test-user restrictions still apply.
The code cannot create, enable, or change any Google Cloud configuration.
