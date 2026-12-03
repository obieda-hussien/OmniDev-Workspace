# Google Calendar access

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
