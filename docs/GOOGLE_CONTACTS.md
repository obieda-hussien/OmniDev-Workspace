# Google Contacts read access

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
