package com.omnidev.workspace.data.auth

import java.security.MessageDigest
import java.util.Locale

/** Maps platform outcomes to safe UI guidance without exposing the returned intent or token. */
internal object GmailConsentOutcome {
    fun issue(
        resultOk: Boolean,
        hasData: Boolean,
        launchFailed: Boolean = false,
        googleStatus: Int? = null
    ): String? = when {
        launchFailed -> "Android could not open the Google consent screen. Check Google Play services and try again."
        googleStatus != null -> googleError(googleStatus)
        !resultOk && !hasData -> "Google did not return an authorization result. If the consent screen closed by itself, check Google Play services and the build's OAuth registration."
        !resultOk -> "Google authorization did not complete. No Gmail access was added."
        !hasData -> "Google returned without a result. Authorize again."
        else -> null
    }

    // Google Play services ConnectionResult, not the OAuth CommonStatusCodes.
    fun playServicesIssue(code: Int): String? = when (code) {
        0 -> null
        1 -> "Google Play services is missing (1). Install it before connecting."
        2 -> "Update Google Play services (2), then try again."
        3 -> "Google Play services is disabled (3). Enable it before connecting."
        18 -> "Google Play services is updating (18). Try again after the update."
        else -> "Google Play services is unavailable ($code). No authorization started."
    }

    fun certificateSha1(certificate: ByteArray): String =
        MessageDigest.getInstance("SHA-1").digest(certificate)
            .joinToString(":") { String.format(Locale.ROOT, "%02X", it.toInt() and 0xff) }

    // Google Play services CommonStatusCodes; a cancellation does not identify who initiated it.
    fun googleError(code: Int): String = when (code) {
        4 -> "Google requires sign-in (4). Check that the selected account is added to Android."
        7 -> "Google could not connect (7). Check the network and try again."
        10 -> "Google rejected this build's OAuth setup (10). Check the Android package and signing SHA-1 in Google Cloud."
        15, 16 -> "Google authorization was interrupted ($code). No Gmail access was added."
        else -> "Google authorization did not complete ($code). Review the Google consent screen and try again."
    }
}
