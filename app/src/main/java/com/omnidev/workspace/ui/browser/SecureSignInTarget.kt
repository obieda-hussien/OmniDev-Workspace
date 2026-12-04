package com.omnidev.workspace.ui.browser

import java.net.URI
import java.util.Locale

/** Pass only an HTTPS origin to the user-selected browser, never a session URL or cookies. */
internal object SecureSignInTarget {
    data class Launch(val origin: String, val provider: String, val ephemeral: Boolean)

    fun originOnly(address: String): String? {
        val uri = runCatching { URI(address) }.getOrNull() ?: return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        if (!uri.scheme.equals("https", ignoreCase = true) ||
            uri.rawUserInfo != null || uri.port !in -1..65535 || uri.port == 0
        ) return null
        val port = if (uri.port == 443) -1 else uri.port
        return runCatching { URI("https", null, host, port, "/", null, null).toASCIIString() }.getOrNull()
    }

    fun plan(address: String, privateTab: Boolean, provider: String?, supportsEphemeral: Boolean): Launch? {
        val origin = originOnly(address) ?: return null
        if (provider.isNullOrBlank() || privateTab && !supportsEphemeral) return null
        return Launch(origin, provider, privateTab)
    }
}
