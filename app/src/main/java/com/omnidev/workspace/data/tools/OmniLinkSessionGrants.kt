package com.omnidev.workspace.data.tools

import java.util.concurrent.ConcurrentHashMap

/**
 * The once-per-session approvals granted for visible, reversible connected-app actions.
 *
 * A grant is keyed by extension and capability and lasts for the life of the app process: it is
 * cleared when the process ends, which is the only session boundary the tool has today. If the app
 * ever gets an explicit run or chat session identifier, this is the place to bind it, and nothing
 * else has to change.
 */
internal object OmniLinkSessionGrants {

    private val granted = ConcurrentHashMap.newKeySet<String>()

    private fun key(extensionId: String, capability: String) = "$extensionId|$capability"

    fun isGranted(extensionId: String, capability: String): Boolean =
        granted.contains(key(extensionId, capability))

    fun grant(extensionId: String, capability: String) {
        granted.add(key(extensionId, capability))
    }

    fun snapshot(): Set<String> = granted.toSet()

    internal fun clearForTest() = granted.clear()
}
