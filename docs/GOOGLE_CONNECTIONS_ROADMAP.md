# Google connections: capability boundaries

Do not treat Google sign-in as permission to use an account. Each service has
an explicit local grant, scoped to one verified Google account and to its
implemented operations. Request only the scopes needed for that service and
do not include previously granted scopes in a token request for a different
service. Keep Lite free of account integrations.

## Order of implementation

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

## Verification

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
