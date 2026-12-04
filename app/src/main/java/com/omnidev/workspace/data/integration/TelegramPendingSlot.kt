package com.omnidev.workspace.data.integration

/** Poll-loop scope only. Never persisted, auto-consumed, or shared across owner links. */
internal class TelegramPendingSlot<T>(private val ttlMs: Long = 120_000L) {
    data class Entry<T>(val chatId: Long, val userId: Long, val id: Long, val value: T, val expires: Long)
    private var entry: Entry<T>? = null

    fun peek(chatId: Long, userId: Long, now: Long): Entry<T>? {
        val current = entry ?: return null
        if (now >= current.expires) {
            entry = null
            return null
        }
        return current.takeIf { it.chatId == chatId && it.userId == userId }
    }

    fun offer(chatId: Long, userId: Long, id: Long, value: T, now: Long): Boolean {
        if (id <= 0 || entry?.let { now < it.expires } == true) return false
        entry = Entry(chatId, userId, id, value, now + ttlMs)
        return true
    }

    fun take(chatId: Long, userId: Long, id: Long, now: Long): Entry<T>? {
        val current = peek(chatId, userId, now)?.takeIf { it.id == id } ?: return null
        entry = null
        return current
    }

    fun clear(): Boolean = (entry != null).also { entry = null }
}
