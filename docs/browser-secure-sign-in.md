# Secure sign-in in Browser Viewer

For third-party sign-in, use **Secure sign-in · Passkey / 2FA** in Browser Viewer. This opens a user-operated Custom Tab, backed by a browser. A passkey provider or Android controls the biometric/PIN prompt; Omni never receives the prompt result or the PIN, password or verification code. Sites may offer a passkey, authenticator code, security key or another enrolled method independently. Omni does not report sign-in success based on opening the tab.

Only a validated HTTPS origin reaches the browser. Login paths, query strings, fragments, cookies and WebView state are not copied. Restart the website sign-in at that address. The external browser session does not sign Omni's WebView in.

Private tabs require a Custom Tabs provider that advertises ephemeral browsing. If none is available, no ordinary browser tab is opened; you can open a private browser window yourself. No feature bypasses a website challenge or MFA. First-party WebView WebAuthn is separate and requires the relying party to associate its domain with the app.

References: [Android passkey integration choices](https://developer.android.com/identity/passkeys/architecture) and [AndroidX Custom Tabs provider capabilities](https://developer.android.com/reference/androidx/browser/customtabs/CustomTabsClient).

## Device acceptance checklist

- On Android 11 and a recent Android build, open a benign HTTPS page and verify both regular and private sign-in menu entries, confirm the destination remains correct, and ensure no private browsing fallback.
- In the selected browser, manually test a supported passkey and a manually entered TOTP for a test account. Verify website success in the browser and separately confirm that no session is copied to the embedded tab.
- Test an unavailable browser/provider and a navigation change while the confirmation dialog is open. Neither case should launch the wrong destination.
- No live account or handset should be marked verified from the host/JVM tests.
