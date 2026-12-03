package com.omnidev.workspace.data.integration

import java.io.IOException

/** A single bounded, text-free checkpoint for the paired owner's latest text-submission attempt. */
internal class TelegramTextCheckpoint(private val store: Store) {
    interface Store {
        fun read(): String?
        /** Must not return before the write is committed, and must throw on failure. */
        fun write(value: String)
    }

    sealed interface Decision {
        data object Start : Decision
        data object Unavailable : Decision
        data object AlreadyChecked : Decision
        data class PriorReceipt(val telegramMessageId: Long) : Decision
        data class Uncertain(val ownerMessageId: Long) : Decision
    }

    data class State(val ownerMessageId: Long, val result: Long) {
        val uncertain: Boolean get() = result == PENDING
        val rejected: Boolean get() = result == REJECTED
        val acknowledged: Boolean get() = result == ACKNOWLEDGED
    }

    /** Synchronize all instances in the service's single application process, not just one wrapper. */
    fun begin(ownerMessageId: Long): Decision = synchronized(lock) {
        runCatching {
            require(ownerMessageId > 0)
            val prior = read()
            when {
                prior?.uncertain == true -> Decision.Uncertain(prior.ownerMessageId)
                prior != null && prior.ownerMessageId > ownerMessageId -> Decision.AlreadyChecked
                prior != null && prior.ownerMessageId == ownerMessageId ->
                    if (prior.result > 0) Decision.PriorReceipt(prior.result) else Decision.AlreadyChecked
                else -> {
                    write(ownerMessageId, PENDING)
                    Decision.Start
                }
            }
        }.getOrDefault(Decision.Unavailable)
    }

    fun status(): State? = synchronized(lock) { read() }

    fun complete(ownerMessageId: Long, telegramMessageId: Long): Boolean =
        telegramMessageId > 0 && close(ownerMessageId, telegramMessageId)

    fun reject(ownerMessageId: Long): Boolean = close(ownerMessageId, REJECTED)
    fun acknowledge(ownerMessageId: Long): Boolean = close(ownerMessageId, ACKNOWLEDGED)

    private fun close(ownerMessageId: Long, result: Long): Boolean = synchronized(lock) {
        runCatching {
            if (read() != State(ownerMessageId, PENDING)) false
            else {
                write(ownerMessageId, result)
                true
            }
        }.getOrDefault(false)
    }

    private fun read(): State? {
        val raw = store.read() ?: return null
        val parts = raw.split(':', limit = 2)
        val owner = parts.firstOrNull()?.toLongOrNull()?.takeIf { it > 0 }
        val result = parts.getOrNull(1)?.toLongOrNull()?.takeIf { it >= ACKNOWLEDGED }
        if (owner == null || result == null || raw != "$owner:$result") {
            throw IOException("Invalid Telegram delivery checkpoint")
        }
        return State(owner, result)
    }

    private fun write(ownerMessageId: Long, result: Long) {
        val value = "$ownerMessageId:$result"
        store.write(value)
        if (store.read() != value) throw IOException("Telegram delivery checkpoint was not committed")
    }

    companion object {
        private const val PENDING = 0L
        private const val REJECTED = -1L
        private const val ACKNOWLEDGED = -2L
        private val lock = Any()
    }
}
