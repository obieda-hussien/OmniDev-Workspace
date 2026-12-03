package com.omnidev.workspace.data.tools

import java.net.URI

internal object PasswordAutofillTarget {
    fun matches(
        visibleSessionId: String,
        visibleUrl: String,
        activeSessionId: String,
        committedUrl: String?,
        incognito: Boolean,
        loading: Boolean,
        rendererVisible: Boolean,
        windowFocused: Boolean,
        protectedInput: Boolean
    ): Boolean {
        if (!rendererVisible || !windowFocused || protectedInput || incognito || loading || visibleSessionId.isBlank() ||
            visibleSessionId != activeSessionId || visibleUrl != committedUrl
        ) return false
        val page = runCatching { URI(visibleUrl) }.getOrNull() ?: return false
        return page.scheme.equals("https", ignoreCase = true) && page.host != null && page.rawUserInfo == null &&
            (page.port == -1 || page.port in 1..65535)
    }
}
