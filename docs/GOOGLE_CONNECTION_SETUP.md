# Google connections on Android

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
