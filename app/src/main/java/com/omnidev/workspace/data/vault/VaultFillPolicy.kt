package com.omnidev.workspace.data.vault

import java.util.concurrent.atomic.AtomicBoolean

/** One approval for one card field in one isolated browser document. */
internal object VaultFillPolicy {
    data class Target(val origin: String, val documentUrl: String, val sessionId: String, val field: VaultCardSelector.Field)

    fun target(url: String, sessionId: String, field: VaultCardSelector.Field): Target? {
        val origin = VaultAccessPolicy.canonicalOrigin(url) ?: return null
        if (sessionId.isBlank() || url.length > 2048) return null
        return Target(origin, url, sessionId, field)
    }

    fun autocomplete(field: VaultCardSelector.Field): String = when (field) {
        VaultCardSelector.Field.NUMBER -> "cc-number"
        VaultCardSelector.Field.HOLDER -> "cc-name"
        VaultCardSelector.Field.EXPIRY -> "cc-exp"
        VaultCardSelector.Field.CVV -> "cc-csc"
    }

    class Grant(private val target: Target, private val issuedAt: Long) {
        private val spent = AtomicBoolean(false)
        fun consume(candidate: Target, now: Long): Boolean {
            if (now < issuedAt || now - issuedAt >= 30_000L) {
                spent.set(true)
                return false
            }
            return candidate == target && spent.compareAndSet(false, true)
        }
        fun revoke() { spent.set(true) }
        override fun toString() = "VaultFillGrant(redacted)"
    }
}
