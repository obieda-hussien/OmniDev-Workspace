# Google Tasks access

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
