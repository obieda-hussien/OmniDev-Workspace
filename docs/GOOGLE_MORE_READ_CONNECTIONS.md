# Additional read connections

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
