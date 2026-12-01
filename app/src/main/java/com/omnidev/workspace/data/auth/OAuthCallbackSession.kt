package com.omnidev.workspace.data.auth

/** Owns the single pending browser authorization until callback, cancellation or expiry. */
internal class OAuthCallbackSession {
    private var pending: OAuthPkceTransaction? = null

    @Synchronized
    fun begin(clientId: String, nowMillis: Long, scopes: List<String> = emptyList()): String {
        val transaction = OAuthPkceTransaction.create(nowMillis)
        val url = OAuthAuthorizationRequest.github(clientId, OAuthManager.CALLBACK_URI, transaction, scopes)
        pending?.revoke()
        pending = transaction
        return url
    }

    @Synchronized
    fun accept(callback: String, nowMillis: Long): OAuthCallbackValidator.VerifiedCode? {
        val transaction = pending ?: return null
        val verified = OAuthCallbackValidator.verify(callback, OAuthManager.CALLBACK_URI, transaction, nowMillis)
            ?: return null
        pending = null
        return verified
    }

    @Synchronized
    fun cancel() {
        pending?.revoke()
        pending = null
    }
}
