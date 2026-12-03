package com.omnidev.workspace.data.integration

import java.util.Locale

/** A local, explicitly configured, one-peer rule. Incoming content is never sent to a model. */
internal object TelegramAutopilot {
    const val MAX_ACTIONS = 12
    const val WINDOW_SEC = 43_200L
    private const val COOLDOWN_SEC = 60L
    private const val FRESH_SEC = 120L

    private val idPattern = Regex("[1-9][0-9]{0,18}")
    private val naturalFollow = Regex("""^(?:تابع|راقب)\s+(?:رسائل\s+)?([1-9][0-9]{0,18})$""")
    private val naturalReply = Regex("""^رد\s+تلقائي(?:ا|ًا)\s+على\s+([1-9][0-9]{0,18}\s*\|.+)$""")
    private val stopWords = setOf("stop", "unsubscribe", "خلاص", "وقف", "إلغاء", "الغاء")

    data class Setup(val peer: Long, val reply: String?)

    data class Rule(
        val setup: Setup,
        val startedSec: Long,
        val armedUpdate: Long,
        val lastActionSec: Long = 0,
        val actions: Int = 0,
    ) {
        fun isOpen(now: Long): Boolean = now >= startedSec && now - startedSec < WINDOW_SEC

        fun canAct(now: Long): Boolean =
            isOpen(now) && actions in 0 until MAX_ACTIONS &&
                (lastActionSec == 0L || now >= lastActionSec && now - lastActionSec >= COOLDOWN_SEC)

        fun accepts(chat: Long, sender: Long, privateChat: Boolean, bot: Boolean, update: Long,
                    now: Long, text: String, sentSec: Long = now): Boolean =
            isOpen(now) && privateChat && !bot && chat == setup.peer && sender == setup.peer &&
                update > armedUpdate && sentSec > startedSec && isFresh(sentSec, now) && text.isNotBlank() && !text.startsWith('/')
    }

    fun naturalRequest(text: String): Pair<Boolean, String>? =
        naturalFollow.matchEntire(text)?.let { false to it.groupValues[1] }
            ?: naturalReply.matchEntire(text)?.let { true to it.groupValues[1] }

    fun parse(argument: String, owner: Long, reply: Boolean): Setup? {
        val parts = argument.split('|', limit = 2)
        val target = parts[0].trim()
        val id = target.takeIf(idPattern::matches)?.toLongOrNull() ?: return null
        if (id == owner) return null
        if (!reply) return Setup(id, null).takeIf { parts.size == 1 }
        val text = parts.getOrNull(1)?.trim() ?: return null
        if (text.length !in 1..320 || text.startsWith('/') || text.any { it.isISOControl() } ||
            Regex("""(?i)https?://|www\.|t\.me/""").containsMatchIn(text)) return null
        return Setup(id, text)
    }

    fun isFresh(sentSec: Long, now: Long): Boolean =
        sentSec > 0 && sentSec <= now && now - sentSec <= FRESH_SEC

    fun optsOut(text: String): Boolean =
        text.trim().trimEnd('.', '!', '?', '؟', '،').trim().lowercase(Locale.ROOT) in stopWords
}
