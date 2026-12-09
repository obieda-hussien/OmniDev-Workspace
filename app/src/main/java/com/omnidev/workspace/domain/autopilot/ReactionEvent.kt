package com.omnidev.workspace.domain.autopilot

import com.omnidev.workspace.domain.taskstate.TaskRecord
import com.omnidev.workspace.domain.taskstate.TaskStateStore
import org.json.JSONArray
import org.json.JSONObject

/**
 * Validated Telegram `message_reaction` update from the configured owner in the owner chat.
 * Reactions are passive task context: they never represent text commands or trigger execution.
 */
internal data class ReactionEvent(
    val updateId: Long,
    val chatId: Long,
    val messageId: Long,
    val userId: Long,
    val emoji: String,
    val oldEmoji: String?,
    val date: Long
) {
    /** Deterministic dedupe key derived from the Telegram `update_id`. */
    val eventKey: String get() = "telegram-reaction:$updateId"

    companion object {
        const val ENTITY_TYPE = "telegram_reaction"

        /**
         * Parses a Telegram update JSON object into a [ReactionEvent].
         * Rejects reactions from any user other than [ownerUserId] or any chat other than [ownerChatId],
         * bot/anonymous reactions, non-private chats, and blank or removed reactions.
         */
        fun parse(update: JSONObject, ownerChatId: Long, ownerUserId: Long): ReactionEvent? {
            if (ownerChatId <= 0 || ownerUserId <= 0) return null
            val updateId = update.optLong("update_id", -1L)
            if (updateId < 0) return null
            val reaction = update.optJSONObject("message_reaction") ?: return null
            val chat = reaction.optJSONObject("chat") ?: return null
            val chatId = chat.optLong("id")
            val chatType = chat.optString("type")
            if (chatId <= 0 || chatId != ownerChatId) return null
            if (chatType.isNotEmpty() && chatType != "private") return null
            val messageId = reaction.optLong("message_id")
            if (messageId <= 0) return null
            val user = reaction.optJSONObject("user") ?: return null
            if (user.optBoolean("is_bot")) return null
            val userId = user.optLong("id")
            if (userId <= 0 || userId != ownerUserId) return null
            val date = reaction.optLong("date")
            if (date <= 0) return null

            val oldEmojis = extractEmojis(reaction.optJSONArray("old_reaction"))
            val newEmojis = extractEmojis(reaction.optJSONArray("new_reaction"))
            val emoji = (newEmojis.firstOrNull { it !in oldEmojis } ?: newEmojis.lastOrNull())
                ?.takeIf { it.isNotBlank() }
                ?: return null
            val oldEmoji = oldEmojis.firstOrNull { it != emoji } ?: oldEmojis.firstOrNull()

            return ReactionEvent(
                updateId = updateId,
                chatId = chatId,
                messageId = messageId,
                userId = userId,
                emoji = emoji,
                oldEmoji = oldEmoji,
                date = date
            )
        }

        /**
         * Records [reaction] on the newest active (non-terminal) task for [sessionId] via
         * [TaskStateStore.recordEvent]. Returns false when no active task exists or when the
         * reaction's [ReactionEvent.eventKey] was already recorded.
         */
        suspend fun recordForActiveTask(
            store: TaskStateStore,
            sessionId: Long,
            reaction: ReactionEvent,
            pageSize: Int = 30
        ): Boolean {
            require(pageSize > 0) { "pageSize must be positive" }
            val active = findActiveTask(store, sessionId, pageSize) ?: return false
            return store.recordEvent(
                taskId = active.taskId,
                entityType = ENTITY_TYPE,
                entityId = reaction.messageId.toString(),
                from = reaction.oldEmoji.orEmpty(),
                to = reaction.emoji,
                reason = "Owner reacted ${reaction.emoji} on message ${reaction.messageId}",
                at = reaction.date * 1000L,
                eventKey = reaction.eventKey
            )
        }

        private suspend fun findActiveTask(
            store: TaskStateStore,
            sessionId: Long,
            pageSize: Int
        ): TaskRecord? {
            var offset = 0
            while (true) {
                val page = store.tasksForSession(sessionId, pageSize, offset)
                if (page.isEmpty()) return null
                page.firstOrNull { !it.status.terminal }?.let { return it }
                if (page.size < pageSize) return null
                offset += page.size
            }
        }

        private fun extractEmojis(array: JSONArray?): List<String> {
            if (array == null || array.length() == 0) return emptyList()
            val emojis = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val type = item.optString("type")
                if (type.isNotEmpty() && type != "emoji") continue
                val emoji = item.optString("emoji").trim()
                if (emoji.isNotBlank()) emojis += emoji
            }
            return emojis
        }
    }
}
