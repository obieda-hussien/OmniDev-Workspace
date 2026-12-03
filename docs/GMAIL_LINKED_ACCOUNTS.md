# Google and Gmail linked accounts

The Google and Gmail panel is available in Linked accounts on Norm, Pro, OEM,
and Admin builds. The account must be present on the Android device and Google
Play services must be available.

## Register a build

Enable the Gmail API in the Google Cloud project, configure the OAuth consent
screen, and register an Android OAuth client for each application ID and
signing-certificate SHA-1 you distribute. For a consent screen in Testing, add
the Google accounts that will test the integration. Published builds requesting
sensitive or restricted scopes may require Google verification. The Android
build does not embed an OAuth client secret.

- [Android client registration](https://developers.google.com/android/guides/client-auth)
- [Gmail API scopes](https://developers.google.com/workspace/gmail/api/auth/scopes)

## Verify on a device

1. Open Linked accounts and select Google and Gmail. Authorize a device account
   with Read mail only. Use the Agent to list the linked accounts, list message
   IDs matching a query, and read a selected message.
2. Connect a second account with Send mail only. Confirm that reading from that
   account is denied and sending requires approval showing the account, recipient,
   subject, and body. Decline one send and approve a test addressed to yourself.
3. Disconnect an account from Omni and verify that subsequent tool calls for it
   are denied. To revoke Google's grant as well, remove Omni from the Google
   Account's third-party connections.

## When the consent screen closes

A screen that closes without an authorization result cannot establish whether
the user dismissed the flow, Google Play services interrupted it, or Google's
OAuth setup rejected the build. Check the exact error or status code shown by
OmniDev. Status 10 means the application configuration must be checked: compare
the application ID and signer SHA-1 of the APK actually installed (shown under
**Show OAuth build details**) with the
Android OAuth client. Also verify the account is an allowed test user if the
consent screen is in Testing. Try Read mail alone to isolate the requested
scopes; neither a dismissed result nor an error adds Gmail permissions.
