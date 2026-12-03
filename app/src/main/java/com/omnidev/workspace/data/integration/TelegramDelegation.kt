package com.omnidev.workspace.data.integration

import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

internal object TelegramDelegation {
    const val MAX_TURNS = 4
    const val MAX_TEXT = 1_000
    const val TIMEOUT_MS = 3 * 60_000L
    const val USAGE = "Use /contact @bot_username your message, or /contact numeric_user_id your message. " +
        "A person must start this bot first. Use /contact_stop to end the conversation."

    private val bot = Regex("@[a-zA-Z][a-zA-Z0-9_]{1,28}bot", RegexOption.IGNORE_CASE)
    private val natural = Regex(
        """(?is)^\s*(?:(?:contact|message|talk to|كلمه|كلمها|كلمي|كلم|ابعت ل)\s+(@[a-z0-9_]+)|(@[a-z0-9_]+)\s+(?:كلمه|كلمها|كلمي|كلم))\s*(.*)$"""
    )
    private val farewell = Regex(
        """(?i)^(?:thanks(?:,? (?:that['’]s all|bye))?|thank you|(?:good)?bye|no thanks|stop|unsubscribe|تمام شكرا|شكرا|شكرًا|تسلم|خلاص|مع السلامة)[.!،؟\s]*$"""
    )

    data class Request(val target: String, val message: String)
    data class Incoming(val chatId: Long, val messageId: Long, val senderId: Long, val text: String)

    data class Session(
        val owner: TelegramOwnerLinkStore.Owner,
        val ownerMessageId: Long,
        val target: String,
        val objective: String,
        val peerId: Long,
        val lastMessageId: Long,
        val expiresAt: Long,
        val turns: List<Pair<String, String>> = emptyList()
    ) {
        fun accepts(message: Incoming): Boolean =
            message.chatId == peerId && message.senderId == peerId && message.messageId > lastMessageId

        fun advance(incoming: Incoming, outgoingId: Long, reply: String): Session =
            copy(lastMessageId = maxOf(incoming.messageId, outgoingId), turns = turns + (incoming.text to reply))
    }

    fun naturalRequest(text: String): String? = natural.matchEntire(text)?.let {
        it.groupValues[1].ifBlank { it.groupValues[2] } + " " + it.groupValues[3]
    }

    fun parse(argument: String, ownUsername: String, ownerId: Long): Request? {
        val parts = argument.trim().split(Regex("\\s+"), limit = 2)
        val target = parts.first()
        val id = target.toLongOrNull()
        if (id == ownerId || target.removePrefix("@").equals(ownUsername.removePrefix("@"), true)) return null
        if (id?.let { it > 0 && target == it.toString() } != true && !bot.matches(target)) return null
        val message = parts.getOrNull(1)?.trim().orEmpty()
        if (message.length > MAX_TEXT || message.startsWith('/')) return null
        return Request(target.lowercase(Locale.ROOT), message.ifBlank { "Hello!" })
    }

    sealed interface Decision {
        data object Close : Decision
        data class Reply(val text: String) : Decision
    }

    fun decision(content: String): Decision? = runCatching {
        val input = JSONTokener(content.trim())
        val json = input.nextValue() as? JSONObject ?: return null
        if (input.nextClean() != '\u0000') return null
        when (json.optString("action")) {
            "close" -> Decision.Close.takeIf { json.length() == 1 }
            "reply" -> {
                val reply = (json.opt("text") as? String)?.trim().orEmpty()
                if (json.length() == 2 && reply.length in 1..MAX_TEXT && !reply.startsWith('/') &&
                    TelegramConversationPolicy.visibleReply(reply) == reply) Decision.Reply(reply) else null
            }
            else -> null
        }
    }.getOrNull()

    private val statusRequest = Regex("""(?i)^(?:قالك\s+(?:اي|إيه|ايه)|رد\s+عليك|what did they say)[؟?.!\s]*$""")

    fun asksForReply(text: String): Boolean = statusRequest.matches(text.trim())

    fun isFarewell(text: String): Boolean = farewell.matches(text.trim())
}
