package com.omnidev.workspace.data.auth

import java.lang.ref.WeakReference

/** Owns the single pending browser authorization until callback, cancellation or expiry. */
internal class OAuthCallbackSession {
    private var pending: OAuthPkceTransaction? = null
    private var accepted: WeakReference<OAuthCallbackValidator.VerifiedCode>? = null

    @Synchronized
    fun begin(clientId: String, nowMillis: Long, scopes: List<String> = emptyList()): String {
        val transaction = OAuthPkceTransaction.create(nowMillis)
        val url = OAuthAuthorizationRequest.github(clientId, OAuthManager.CALLBACK_URI, transaction, scopes)
        cancel()
        pending = transaction
        return url
    }

    @Synchronized
    fun accept(callback: String, nowMillis: Long): OAuthCallbackValidator.VerifiedCode? {
        val transaction = pending ?: return null
        if (nowMillis >= transaction.expiresAtMillis) {
            cancel()
            return null
        }
        val outcome = OAuthCallbackValidator.verify(callback, OAuthManager.CALLBACK_URI, transaction, nowMillis)
            ?: return null
        pending = null
        val verified = outcome as? OAuthCallbackValidator.VerifiedCode ?: return null
        accepted = WeakReference(verified)
        return verified
    }

    @Synchronized
    fun cancel() {
        pending?.revoke()
        pending = null
        accepted?.get()?.revoke()
        accepted = null
    }
}
