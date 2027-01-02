# Google connections

What Omni can do with a connected Google account: one section per product, covering Gmail, Calendar, Contacts and their mutations, Drive, Docs, Sheets and Slides, Forms, Tasks, Photos and the further read connections. After the products come the capability and consent matrix, the setup steps on Android, the capability boundaries, and the mutations implementation plan as an appendix. These fifteen documents were written at different times; together they record what is connected, what each connection is allowed to do, and what is still planned.

## Google and Gmail linked accounts

The Google and Gmail panel is available in Linked accounts on Norm, Pro, OEM,
and Admin builds. The account must be present on the Android device and Google
Play services must be available.

### Register a build

Enable the Gmail API in the Google Cloud project, configure the OAuth consent
screen, and register an Android OAuth client for each application ID and
signing-certificate SHA-1 you distribute. For a consent screen in Testing, add
the Google accounts that will test the integration. Published builds requesting
sensitive or restricted scopes may require Google verification. The Android
build does not embed an OAuth client secret.

- [Android client registration](https://developers.google.com/android/guides/client-auth)
- [Gmail API scopes](https://developers.google.com/workspace/gmail/api/auth/scopes)

### Verify on a device

1. Open Linked accounts and select Google and Gmail. Authorize a device account
   with Read mail only. Use the Agent to list the linked accounts, list message
   IDs matching a query, and read a selected message.
2. Connect a second account with Send mail only. Confirm that reading from that
   account is denied and sending requires approval showing the account, recipient,
   subject, and body. Decline one send and approve a test addressed to yourself.
3. Disconnect an account from Omni and verify that subsequent tool calls for it
   are denied. To revoke Google's grant as well, remove Omni from the Google
   Account's third-party connections.

### When the consent screen closes

A screen that closes without an authorization result cannot establish whether
the user dismissed the flow, Google Play services interrupted it, or Google's
OAuth setup rejected the build. Check the exact error or status code shown by
OmniDev. Status 10 means the application configuration must be checked: compare
the application ID and signer SHA-1 of the APK actually installed (shown under
**Show OAuth build details**) with the
Android OAuth client. Also verify the account is an allowed test user if the
consent screen is in Testing. Try Read mail alone to isolate the requested
scopes; neither a dismissed result nor an error adds Gmail permissions.

## Google Calendar access

Calendar is a separate, default-off Google authorization; connecting Gmail or
Drive does not enable it. In Linked accounts, choose Google Calendar, enter
the exact Google account already on Android, and request read access. The
approved account is verified against Google's verified email identity. Turning
Calendar access off deletes the app's account-specific local grant. Google-side
consent can also be removed independently in Google Account settings.

Omni requests the narrow
[`calendar.events.owned.readonly` scope](https://developers.google.com/workspace/calendar/api/auth)
and Google email identity. Each read checks the local grant, obtains an access
token at runtime, rechecks the grant at the request boundary, and drops the token
without putting it in an app file, log, or tool response. The local grant contains
an account hash and random generation marker in no-backup app storage. Calendar
access is not a service account, password, token-import, or background-sync path.

The single action is `google_calendar list_upcoming`, with the exact account
specified. It reads the primary calendar only, expands recurring events in a
seven-day window, and returns up to 10 start/end times and short titles. It
redacts private/confidential titles, omits descriptions, locations, invitees,
links and IDs, and never follows pagination tokens. Event output is untrusted
data. No event mutation, sharing, invitation, or notification is supported.

To validate live access, enable Calendar API in the existing Google Cloud
project and ensure that the Android OAuth registration covers the app edition's
package and signing certificate. Use an eligible consent/test account on a
disposable build; production approval depends on Google's configuration and
review requirements. Verify that Cancel never turns Calendar on, an ungranted
account returns no events, private titles are hidden, and turning access off
blocks subsequent calls. Local policy tests do not certify live OAuth.

## Google Contacts read access

Google Contacts is off by default and separately authorized in **Settings → Linked accounts**.
Select the exact Google account already on the device and complete Google consent.
This does not enable contacts through Gmail, Drive, Calendar, or other Google services.
A local off switch removes Omni's grant; Google consent can be revoked in the Google account.

`google_contacts` supports only `search_contacts` with an exact approved `account`
and an explicit `query` of 2–80 characters. It searches saved People API contacts
only; it returns at most five contacts, with a bounded name and one email each.
Google performs prefix matching on its own contact fields; Omni does not download
the full address book, list Android contacts, return phone numbers, or create,
modify, export, or message contacts.

The service uses `contacts.readonly` plus Google email verification and checks the
selected account on every search. The local grant contains only an account digest
and a random nonce in app no-backup storage; this path does not store access tokens
or separately cache address-book data. Results are delivered to the requesting tool
run as untrusted data and may be visible in that run's normal model/chat history.

Maintainers must enable the Google People API and configure an Android OAuth client
for the package name and signing certificate before live use. Test consent, account
switching, and local disable on a device with Play services using a disposable account.
See [Google People API search](https://developers.google.com/people/api/rest/v1/people/searchContacts).

## Google Contacts permissions in Omni

Search and write are separate default-off local grants. Enable the appropriate permission for the exact Google account in Linked accounts. Disabling a grant stops the corresponding Omni operations; manage broader Google OAuth consent in the Google account.

- Search returns up to five matching saved contacts, with one name/email and the stable People resource name when present. A resource name alone never authorizes any write.
- Create proposes one name and one email and requires preview approval. Omni checks for an existing exact email in Google's bounded, cache-backed search without exposing other matches. This is a best-effort check, not global uniqueness.
- Update targets one selected saved contact by exact account and resource name. The preview shows the old and replacement name and email. Omni refuses linked/ambiguous records and contacts with more than one saved email. Only the name and email fields are patched. The selected CONTACT source's version is sent with the PATCH, so Google rejects a contact changed after review. For uncertain outcomes, inspect Google Contacts before requesting another write. Omni never resubmits automatically.
- Delete is not exposed. Google's [updateContact](https://developers.google.com/people/api/rest/v1/people/updateContact) documents the CONTACT source ETag and stale-write rejection. The [deleteContact](https://developers.google.com/people/api/rest/v1/people/deleteContact) contract only documents a resource name and empty body; it does not document an atomic ETag precondition or the ability to delete only the reviewed version. A fresh read alone does not close that race.

## Google Drive in Linked accounts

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

## Google Docs, Sheets and Slides in Linked accounts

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

## Google Forms drafts

Create is a separate linked-account permission from reading forms. It asks Google for the per-file Drive scope and a verified Google identity, but the tool only has a fixed draft-create endpoint and its matching status readback. It never handles responses, edits, publish settings, sharing, or deletion. Turn off draft creation in Omni to remove the local grant; broader Google consent can separately be managed through the Google Account.

The form title and account shown at approval are the exact ones used. Omni always specifies `unpublished=true` in the [Forms create method](https://developers.google.com/workspace/forms/api/reference/rest/v1/forms/create) rather than relying on provider defaults. It reports success only if the form ID and exact title match and Google explicitly confirms the form is both unpublished and not accepting responses. If necessary, it performs one readback of the same ID; it never runs a second create request. Missing/ambiguous state means check the Forms account before retrying, as the draft may already exist.

## Google Tasks access

Google Tasks has separate, default-off authorization in Linked accounts,
independent of Calendar, Drive, and Gmail. Select the exact Google account
already added to Android and grant read access. Turning Tasks access off deletes
the local grant but does not revoke Google-side consent. The app persists no
Tasks access token or task data and verifies the selected Google identity.
The no-backup grant stores an account hash and random revision marker.

The only actions are `google_tasks list_lists` and `google_tasks list_tasks`.
Both require the exact selected email. The latter also requires an exact unique
list title from `list_lists`; it does not accept an arbitrary URL or provider ID.
Outputs are bounded to the first 20 results without following pagination and
omit task notes, task and list IDs, links, and account information. Incomplete
tasks return their title and due date if available. Google Tasks does not expose
the actual scheduled time through this API. The app does not mutate Tasks or
access it in the background.

The Google Tasks API must be enabled in the project backing the Android OAuth
client. Confirm the package, signing certificate, test user, and
[`tasks.readonly` permission](https://developers.google.com/workspace/tasks/reference/rest/v1/tasks/list)
before trying live access on a signed device build. This integration does not use
service account credentials or require entering a Google password in Omni.

## Choose photos in Chat

Open Chat → **Conversation tools** → **Choose photos**. Android opens its image-only system picker (or the AndroidX document-picker fallback). If Android exposes Google Photos as its cloud media provider, the selection can include photos available through that provider. Which providers and photos are visible is controlled by Android and the device, not by Workspace.

Only the one selected image URI is provided to Workspace. Cancel adds nothing. The URI is not granted persistence by Workspace, is accepted only for the originating chat, and is copied into the existing local draft-attachment store. The user must still send the draft to submit it. **Attach files** is unchanged.

This is not direct Google Photos OAuth, library browsing by agents, sync, uploads, or access to album history. No Google credential or new Android storage permission is requested. Direct integration would require enabling Google's Picker API and configuring the Android OAuth client, requesting only `photospicker.mediaitems.readonly`, creating an expiring user-initiated session, using Google's picker URL, then listing items only once that same session reports a selection. Keep that separate from linked account toggles until the full flow is testable.

References: [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photopicker), [Google Photos Picker API sessions](https://developers.google.com/photos/picker/guides/sessions).

Device verification: open Choose photos, select or cancel on Android 11 and a current Android version, confirm only a manually selected image appears as an unsent draft, confirm a conversation switch discards the old result, and try a cloud item if a cloud photo provider is configured.

## Create a blank Google Slides presentation

A distinct per-account grant enables only creation. The app asks for exact title/account approval on every attempt. Disabling this grant stops new Slides creates without disabling Slides reads or other Google integrations. No writes are attempted when the grant is absent or changed during approval.

The request uses the [Slides create endpoint](https://developers.google.com/workspace/slides/api/reference/rest/v1/presentations/create) with the app-scoped `drive.file` OAuth scope and the exact title only. A success must include a valid presentation ID and the title approved. No title or token is persisted in grant storage. The app does not retry an ambiguous create automatically. Check Slides before submitting a new action after an unverified result.

This does not edit slides, choose a destination folder, publish, share, or delete. Validate enabled Google Slides API and Android OAuth registration using a test account before shipping.

## Additional read connections

Connections manages each Google feature separately. Requests use the Google
account the user linked inside Omni, not a signed-in browser profile. None of
the following lets an agent turn on a connection or save a Google token.

- Google Forms: read the title and up to 15 prompt titles from one exact form
  ID. Requires the separate Forms body read scope, not access to responses.
- YouTube: read the authorized account's own channel names and IDs. No upload,
  publish or library write path is implemented.
- Google Chat: list up to 10 joined spaces. Does not read messages. An account
  or Workspace administrator may restrict API access.
- See the separate Tasks, Contacts, and Editors guides for those boundaries.
- Choose photos in the chat attachment menu opens the Android image picker.
  This imports an explicitly selected image into the current draft. Google
  Photos appears only when supported by the Android cloud media provider;
  Omni does not connect to or scan the Photos library.

Enable each Google service API in the OAuth client's Cloud project. On-device
consent must use the actual installed package and SHA-1. Turning a permission
off locally stops its Omni tool but is not server-side revocation.

## Google capability and consent matrix

This page tracks implemented operations in the draft, not proof of live OAuth or an installed APK.
Enabling one service, account, or action never enables another. A Google OAuth scope may cover
more than Omni's independent local switch permits. Turning a local switch off stops future
dispatch in Omni; it does not necessarily revoke consent at Google.

| Service | Read | Mutations in this draft | Not yet exposed |
|---|---|---|---|
| Gmail | Search and read messages | Compose/send and reply; separately consented trash and restore of a single message | Permanent deletion and bulk changes |
| Drive | Search filenames and read supported text | Create folders, rename, move a file into trash, share an owned file with a named recipient | Public links, ownership transfer and permanent deletion |
| Docs | Read one document | Create blank; append bounded plain text with source revision check | Arbitrary formatted edits, edits requiring access to ungranted files |
| Sheets | Read an explicit range | Create blank; write RAW values to 20 cells on a stable target sheet | Formulas, bulk or structural writes |
| Slides | Preview one presentation | Create a blank presentation | Slide content edits, publication, grants beyond app-scoped files |
| Calendar | Up to 10 upcoming primary events; private titles masked; bounded eligible deletion IDs under the delete grant | Create a private guest-free event; separately approved deletion of one eligible event with version protection | Invites, recurring/shared events and bulk deletion |
| Tasks | List named lists and incomplete tasks | Create, complete, or separately approve deletion of one eligible personal leaf task | Assigned tasks, bulk clear or automatic deletion |
| Contacts | Bounded search by name | Create or replace one personal contact name/email, guarded by Google contact version | Deletion, linked/complex contacts, device address book |
| Forms | Read exact form title and bounded item titles/IDs, not responses | Create one unpublished draft; delete one standalone text question with a separate off-by-default switch, manual approval, and a revision-bound update | Publication, response access, bulk deletion, deleting whole forms, and general edits |
| Google Chat | List joined spaces | Send one approved plain-text message to a configured named space | DMs, attachments, edit/delete |
| YouTube | List channels on the linked account | None exposed; private resumable upload transport only | Upload UI, publishing, editing and deletion |
| Photos | OS user-selected photo only when present | None | Library-wide access, edits and deletion |

Drive restore and one-time scoped trash automation are in a separate draft branch, not in this matrix's
code base. Destructive actions have no automatic or inherited grant here. Verify the exact provider
result or label it unknown; never replay a failed or ambiguous mutation automatically.

Forms question deletion uses the existing app-scoped OAuth grant, checks the unpublished state again,
and sends one index-based request tied to the approved revision. It does not modify publish settings.
See the [Google Forms batchUpdate contract](https://developers.google.com/workspace/forms/api/reference/rest/v1/forms/batchUpdate).

## Google connections on Android

In advanced Omni builds, open **Settings → Connections → Google connection setup**.
The page shows the installed Android package and the current APK signing certificate
SHA-1. It can copy both without copying an account identity, token, or secret.

The current Google integrations request on-device authorization through
Google Play services `AuthorizationClient`. An Android OAuth client is registered
against the package and signing certificate. A Client ID pasted into settings
cannot switch the project used by these calls. The builder's `serverClientId`
is for a **separate offline server flow**, not an override for the Android client.

- For an official APK, its maintainer configures the Android client in the
  Google Cloud project that owns the installed package and certificate.
- For a self-signed build, the builder registers their own Android package and
  certificate with their Google Cloud project. Do not remove an existing
  production registration to work around a duplicate pair.
- Enable the Google API for each intended service in that project, and configure
  data-access scopes and consent. For an External app in Testing, add the
  intended account as a test user. The account must also be available on Android.
- Return to Omni and authorize each service independently. Registering the
  identity grants no Gmail, Drive, Calendar, Tasks, Contacts, Docs, Sheets,
  Slides, Forms, YouTube, or Chat permission in Omni by itself. Picker-based
  capabilities do not need to be converted to this OAuth flow.

References: [installed signing certificate](https://developers.google.com/android/guides/client-auth),
[Android authorization builder](https://developers.google.com/android/reference/com/google/android/gms/auth/api/identity/AuthorizationRequest.Builder),
[duplicate Android client registration](https://firebase.google.com/docs/android/troubleshooting-faq#how_do_i_resolve_this_error_an_oauth2_client_already_exists_for_this_package_name_and_sha-1_in_another_project).

## Google connections: capability boundaries

Do not treat Google sign-in as permission to use an account. Each service has
an explicit local grant, scoped to one verified Google account and to its
implemented operations. Request only the scopes needed for that service and
do not include previously granted scopes in a token request for a different
service. Keep Lite free of account integrations.

### Order of implementation

| Service | First useful access | Separate permission for later |
| --- | --- | --- |
| Gmail | Read selected or searched mail | Send after preview and approval |
| Drive | Opt-in search and read; a restricted Google read scope | Edit, upload, share, or delete |
| Calendar | Read upcoming events on the primary calendar | Create, edit, delete, or send invitations |
| Docs, Sheets, Slides | Read an explicitly selected document, range, or deck | Write the exact selected resource |
| Tasks | List tasks and due dates | Create, complete, or delete a task |
| Contacts | Look up a contact by name | Export, edit, or delete contacts |
| Forms | Read an explicitly selected form and, separately, responses | Modify a form or submit a response |
| YouTube | Read the authorized channel and videos | Upload or publish with explicit approval |
| Google Chat | Read selected spaces/messages | Send or update a message with explicit approval |
| Google Photos | User-selected items through Google Photos Picker | Upload to app-owned content; no all-library read |

Rows describe design scope, not what is currently shipped. Do not show a
connect button for an operation that is not implemented.

### Verification

- A disabled service never silently re-links or launches a consent screen
  from an agent call; manual in-app authorization is required.
- Before a read, validate the selected account, exact scope, and enabled local
  grant. Discard a result if access was turned off or re-linked in flight.
- Use fixed Google API hosts, bounded reads/fields, and no raw OAuth response,
  bearer token, or credential in logs, model context, or tool output.
- Disable access locally without disconnecting other services. Explain that
  a device switch is not the same as revoking the whole app from Google.
- Register the actual application ID and signing SHA-1 of the installed
  package, enable the service API in Google Cloud, and add allowed test users
  when the project is in Testing. Restricted scopes can have additional
  Google verification requirements. Do not turn on new scopes by default.
- Test cancel/failure, wrong account, denied scope, grant disabled while the
  request is running, direct requests with no grant, and live consent on a
  correctly signed test APK. A passing unit test is not proof of live consent.

Primary references: [Google OAuth scopes](https://developers.google.com/identity/protocols/oauth2/scopes),
[OAuth consent configuration](https://developers.google.com/workspace/guides/configure-oauth-consent),
[Drive scopes](https://developers.google.com/workspace/drive/api/guides/api-specific-auth),
[Calendar scopes](https://developers.google.com/workspace/calendar/api/auth),
and [Google Photos authorization](https://developers.google.com/photos/overview/authorization).

## Google mutations implementation plan

**Goal:** Add controllable Google writes, publication, deletion and sharing to Omni.
**Architecture:** Separate local account-specific grants by service and operation, request minimal Google OAuth scopes, and bind on-device approval to the exact request. Existing read grants never authorize mutation. External writes are never automatically retried after an ambiguous response.
**Tech stack:** Kotlin/Java, Compose, Google Play services authorization, OkHttp, JUnit, Android 11 CI.

- [ ] Drive phase: unit-test exact destination/recipient/operation parsing; wire a distinct drive.file consent in Linked accounts for each operation category; expose folder creation and rename, reversible trash and named-recipient file sharing. No ownership transfer, public links, permanent deletion, or folder sharing in this phase. Require explicit approval on each mutation. Verify response IDs and test blocked scopes, canceled approval, and OAuth on Admin.
- [ ] Editors phase: per-resource Docs, Sheets, Slides edits using drive.file where applicable; validate bounds and revision/conditional updates; test stale edits.
- [ ] Calendar, Tasks, Contacts and Forms: separately granted per-service create/update and removal where Google permits; invitations and publication separately confirmed, never inferred from create access.
- [ ] Creator and collaboration: upload selected files as private using Android document picker and streaming; verify target channel and actual publishing status; require separate publish/remove approval. Restrict Google Chat send to an exact selected space, with confirmed content.
- [ ] CI + device verification: exact-head Android, API30 and security gate; sandbox Google account smoke test; verify revoke path and no secret logging.
