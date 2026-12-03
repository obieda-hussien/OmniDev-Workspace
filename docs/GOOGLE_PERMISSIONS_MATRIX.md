# Google capability and consent matrix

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
