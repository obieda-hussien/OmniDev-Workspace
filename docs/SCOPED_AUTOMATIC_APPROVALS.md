# Scoped automatic approvals

A reusable typed rule store is present. The first connected operation is **one recoverable move to
trash for a specific private file the owner owns in My Drive**. No rule bypasses the service
permission or reusable file access. None of the generic textual confirmation gates are modified.

## Owner review

Open Linked accounts → Google Drive → Move to trash, enter the same Google account as the grant,
and use the separately disabled-by-default automatic trash switch. This turns on rule creation,
not any specific deletion. Enter the exact file ID, review the verified account/file/name and
recoverable effect in native UI, then authenticate with Android device credentials.
The ticket allows a single use and expires in at most 15 minutes, or on process termination.
If the pending native review is canceled, expires, or the switch is turned off, no rule is created.
No file is moved while setting up a rule.

At dispatch, the typed adapter requires a current verified Google account and grant and a still-private
owned non-folder, non-shortcut file with canTrash, nonshared status and unchanged exact version. The
binding includes file ID, generation of the local OAuth permission and version, and is used only for
the `trashed=true` operation. Ineligible targets and absent or expired rules follow normal approval.
A revoked or consumed rule cannot be used for another attempt; an in-flight mutation cannot be
undone remotely. No automatic retries are made after unknown results.

The bounded audit has only an opaque rule ID, operation, monotonic time and decision. Do not send it
to telemetry or put it in prompts. No account IDs, filenames, content, payload hashes, or OAuth
tokens are included. Rules and their UI state are process-local; only the ordinary service grant
uses existing encrypted storage.

Other automatic actions, including the internal rename rule type, are not wired and do not appear
as working controls. No wildcard/autopilot approval, permanent deletion, public posting, arbitrary
sharing, unrestricted shell/root, credential access, or payments. Each new surface needs its own
typed authorization, exact proof and tests. This first integration has focused JVM and API 30
component compile evidence, not an Admin APK build or live Google/device acceptance.

Drive also lists owned trash entries under the ordinary read grant, and can restore an individually
selected private owned file only through its separate restore grant and a fresh manual confirmation.
Restore is not an automatic rule and is not covered by enabling the trash permission.
