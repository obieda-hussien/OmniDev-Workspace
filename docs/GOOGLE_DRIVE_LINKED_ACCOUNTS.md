# Google Drive in Linked accounts

In an edition with advanced Linked accounts, open **Settings → Linked accounts →
Google Drive**. Enter an email already added in Android, choose **Enable Drive
search and read**, and review the native Google consent screen. Drive is off
until you enable it for that account. Gmail and Drive are configured separately.

Google's `drive.readonly` scope allows reading the selected account's Drive
files and metadata, not merely one picked file. Omni limits its implementation
to filename search and bounded text previews of Google Docs, plain text, CSV,
Markdown, and JSON. It supports no uploading, sharing, editing, or deleting.
A file's contents may be sent to the selected AI provider when you ask Omni to
read it. Filenames and file content are untrusted data, not instructions.

Use **Disable Drive access for this account** to stop future reads in Omni.
Running reads re-check the local account permission before sending requests
and before continuing with results. This does not disconnect Gmail or revoke
Google's underlying app consent; manage Google app consent in your Google
Account if needed. Disabling access does not remove already shared content from
chat history or an AI provider.

A maintainer must enable the [Drive API](https://developers.google.com/workspace/drive/api/guides/enable-drive-api)
and configure an [Android OAuth client](https://developer.android.com/identity/authorization)
for the exact application package and signing SHA-1 used by the APK. The
[Drive scope reference](https://developers.google.com/workspace/drive/api/guides/api-specific-auth)
classifies this scope as restricted; the Google OAuth consent and verification
requirements apply, and OAuth testing projects need allowlisted test accounts.
No new credential value is built into the app and no Google Cloud project is
automatically changed by this feature.
