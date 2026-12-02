package com.omnidev.workspace.data.vault

import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A model-visible selector, never a payment credential or authorization to use one. */
internal class VaultCardSelector private constructor(
    val issuer: String,
    val lastFour: String,
    val field: Field
) {
    enum class Field(val key: String, val label: String) {
        NUMBER("card_number", "Card number"),
        HOLDER("cardholder", "Cardholder"),
        EXPIRY("expiry", "Expiry"),
        CVV("cvv", "Security code")
    }

    fun match(records: List<FinanceVaultRecord>): FinanceVaultRecord? =
        records.singleOrNull {
            it.kind == FinanceVaultRecord.Kind.PAYMENT_CARD && it.hasCardDetails &&
                it.issuer.trim().equals(issuer, ignoreCase = true) && it.lastFour == lastFour
        }

    override fun toString(): String = "VaultCardSelector(redacted)"

    companion object {
        fun parse(issuer: String?, lastFour: String?, field: String?): VaultCardSelector? {
            val name = issuer?.trim() ?: return null
            val suffix = lastFour?.trim() ?: return null
            if (!FinanceVaultRecord.isValid(name, suffix)) return null
            val selected = Field.entries.singleOrNull {
                it.key == field?.trim()?.lowercase(Locale.ROOT)
            } ?: return null
            return VaultCardSelector(name, suffix, selected)
        }
    }
}

/** In-memory, expiring handoff to trusted local UI. No tool may consume it. */
internal class VaultCardRequestQueue {
    class Request internal constructor(val selector: VaultCardSelector, internal val createdAt: Long) {
        override fun toString(): String = "VaultCardRequest(redacted)"
    }

    private val state = MutableStateFlow<Request?>(null)
    val pending = state.asStateFlow()

    @Synchronized
    fun offer(selector: VaultCardSelector, now: Long): Boolean {
        if (now < 0 || now > Long.MAX_VALUE - TTL) return false
        if (state.value?.let { active(it, now) } == true) return false
        state.value = Request(selector, now)
        return true
    }

    @Synchronized
    fun consumeFromLocalUi(request: Request, now: Long): VaultCardSelector? {
        if (state.value !== request) return null
        state.value = null
        return request.selector.takeIf { active(request, now) }
    }

    @Synchronized
    fun cancelFromLocalUi(request: Request) {
        if (state.value === request) state.value = null
    }

    private fun active(request: Request, now: Long) =
        now >= request.createdAt && now - request.createdAt < TTL

    companion object {
        internal const val TTL = 120_000L
    }
}

internal object VaultCardRequests {
    val queue = VaultCardRequestQueue()
}
