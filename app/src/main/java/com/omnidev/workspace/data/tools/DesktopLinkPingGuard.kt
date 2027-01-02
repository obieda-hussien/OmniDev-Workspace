package com.omnidev.workspace.data.tools

import java.util.concurrent.ConcurrentHashMap

/**
 * Per-peer rate limit for `desktop_link ping`.
 *
 * Ping is deliberately not gated: putting a dialog in front of a reachability check costs the user
 * more than the check is worth, and it teaches people to dismiss dialogs. Instead it is limited per
 * peer and written to the audit log, so a repeat is refused and every attempt is visible rather than
 * invisible.
 */
internal object DesktopLinkPingGuard {

    const val COOLDOWN_MS = 30_000L

    private val lastAttemptMs = ConcurrentHashMap<String, Long>()

    /** Records the attempt and reports whether it is outside the cooldown. */
    fun tryAcquire(peerId: String, nowMillis: Long): Boolean {
        val previous = lastAttemptMs[peerId]
        if (previous != null && nowMillis - previous < COOLDOWN_MS) return false
        lastAttemptMs[peerId] = nowMillis
        return true
    }

    fun remainingMillis(peerId: String, nowMillis: Long): Long {
        val previous = lastAttemptMs[peerId] ?: return 0L
        return (COOLDOWN_MS - (nowMillis - previous)).coerceAtLeast(0L)
    }

    internal fun clearForTest() = lastAttemptMs.clear()
}
