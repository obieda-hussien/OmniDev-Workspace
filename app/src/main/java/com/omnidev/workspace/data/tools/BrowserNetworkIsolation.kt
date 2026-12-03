package com.omnidev.workspace.data.tools

import java.net.URI
import java.util.Locale

/** Network filtering is based on DNS labels, never URL path or query substrings. */
internal object BrowserNetworkIsolation {
    private val label = Regex("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?")

    fun normalizeDomain(value: String): String? {
        val host = value.trim().lowercase(Locale.ROOT).removeSuffix(".")
        if (host.length !in 1..253 || !host.contains('.') || host.split('.').any { !label.matches(it) }) return null
        return host
    }

    fun isBlocked(host: String?, domains: Set<String>): Boolean {
        val normalized = host?.let(::normalizeDomain) ?: return false
        return domains.any { normalized == it || normalized.endsWith(".$it") }
    }

    fun siteHost(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        if (uri.scheme?.lowercase(Locale.ROOT) !in setOf("https", "http")) return null
        if (uri.rawUserInfo != null) return null
        return uri.host?.let(::normalizeDomain)
    }

    fun shouldBlock(host: String?, topLevelUrl: String, domains: Set<String>, siteExceptions: Set<String>): Boolean {
        val site = siteHost(topLevelUrl)
        return (site == null || site !in siteExceptions) && isBlocked(host, domains)
    }

    /** Never keep paths, query strings, fragments or userinfo in the agent's diagnostic log. */
    fun diagnosticOrigin(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme !in setOf("https", "http")) return null
        val host = uri.host?.lowercase(Locale.ROOT) ?: return null
        val port = uri.port.takeIf { it in 1..65535 }
        return "$scheme://$host" + (port?.let { ":$it" } ?: "")
    }
}
