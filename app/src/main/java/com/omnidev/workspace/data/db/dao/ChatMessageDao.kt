package com.omnidev.workspace.data.db.dao

import androidx.room.Dao
import androidx.room.Update
import androidx.room.Insert
import androidx.room.Transaction
import androidx.room.Query
import com.omnidev.workspace.data.db.entities.ChatMessageEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface ChatMessageDao {
    /** Total recorded model cost for one session. Read only, used by the measurement panel. */
    @Query("SELECT COALESCE(SUM(costUSD), 0.0) FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun costForSession(sessionId: Long): Double


    @Query("UPDATE chat_messages SET content = :content, consoleEntriesJson = :console WHERE id = :id")
    suspend fun updateProgress(id: Long, content: String, console: String)

    @Query("UPDATE chat_messages SET content = :content, consoleEntriesJson = :console, metadataJson = :metadata WHERE id = :id")
    suspend fun updateChatRun(id: Long, content: String, console: String, metadata: String)

    @Query("UPDATE chat_history_metadata SET modelVersion = 0 WHERE sessionId = " +
        "(SELECT sessionId FROM chat_messages WHERE id = :rowId) AND :rowId = " +
        "(SELECT m.id FROM chat_messages m WHERE m.sessionId = chat_history_metadata.sessionId " +
        "AND m.role IN ('USER','ASSISTANT') AND m.id > (SELECT MIN(u.id) FROM chat_messages u " +
        "WHERE u.sessionId = m.sessionId AND u.role = 'USER') ORDER BY m.id LIMIT 1)")
    suspend fun invalidateOpeningReply(rowId: Long)

    @Transaction
    suspend fun finishTitleReply(id: Long, content: String, console: String, metadata: String) {
        updateChatRun(id, content, console, metadata)
        invalidateOpeningReply(id)
    }

    @Query("UPDATE chat_messages SET metadataJson = :metadata WHERE sessionId = :sessionId AND messageId = :messageId")
    suspend fun updateMetadata(sessionId: Long, messageId: String, metadata: String)

    @Insert
    suspend fun insertRow(message: ChatMessageEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM chat_sessions WHERE id = :sessionId)")
    suspend fun sessionExists(sessionId: Long): Boolean

    /**
     * Late responses may arrive after a session was deleted. Check and insert in
     * one transaction so deletion cannot race the foreign-key check. -1 means
     * the parent no longer exists; never recreate a user-deleted conversation.
     */
    @Transaction
    suspend fun insert(message: ChatMessageEntity, completedTitleReply: Boolean = false): Long {
        if (!sessionExists(message.sessionId)) return -1L
        val rowId = insertRow(message)
        if (completedTitleReply) invalidateOpeningReply(rowId)
        return rowId
    }

    /** Idempotent worker delivery; a deleted conversation remains deleted. */
    @Transaction
    suspend fun insertOnce(message: ChatMessageEntity): Long {
        if (!sessionExists(message.sessionId)) return -1L
        return getByMessageId(message.messageId)?.id ?: insertRow(message)
    }

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId AND role = 'USER' ORDER BY id DESC LIMIT 1")
    suspend fun latestUser(sessionId: Long): ChatMessageEntity?

    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId AND id > :userRowId " +
        "AND NOT (messageId LIKE 'media-result:%' AND replyToMessageId IS NOT NULL AND replyToMessageId != :userMessageId)")
    suspend fun deleteTurnOutputs(sessionId: Long, userRowId: Long, userMessageId: String)

    @Update
    suspend fun updateRow(message: ChatMessageEntity)

    @Query("UPDATE chat_history_metadata SET modelVersion = 0 WHERE sessionId = :sessionId")
    suspend fun invalidateHistoryMetadata(sessionId: Long)

    /** Replace only the latest user turn. Deletion and edit either both commit or both roll back. */
    @Transaction
    suspend fun replaceLastTurn(expectedUserId: String, replacement: ChatMessageEntity): Boolean {
        val original = latestUser(replacement.sessionId) ?: return false
        if (original.messageId.ifBlank { original.id.toString() } != expectedUserId) return false
        require(replacement.role == "USER")
        deleteTurnOutputs(replacement.sessionId, original.id, original.messageId)
        updateRow(replacement.copy(id = original.id))
        invalidateHistoryMetadata(replacement.sessionId)
        return true
    }

    /** A background media result cannot restore a superseded turn, even during a DB race. */
    @Transaction
    suspend fun insertMediaResult(message: ChatMessageEntity, originMessageId: String?, createdAt: Long): Long {
        if (!sessionExists(message.sessionId)) return -1L
        if (originMessageId != null) {
            val origin = getByMessageId(originMessageId) ?: return -1L
            if (origin.sessionId != message.sessionId || origin.role != "USER") return -1L
        } else if ((latestUser(message.sessionId)?.timestamp ?: 0L) > createdAt) return -1L
        return getByMessageId(message.messageId)?.id ?: insertRow(message)
    }

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    fun observeBySession(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId AND messageId LIKE 'media-result:%' ORDER BY timestamp ASC, id ASC")
    fun observeMediaBySession(sessionId: Long): Flow<List<ChatMessageEntity>>

    @Query("SELECT * FROM chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getBySession(sessionId: Long): List<ChatMessageEntity>

    @Query(
        "SELECT * FROM chat_messages WHERE sessionId = :sessionId " +
            "AND (:beforeMessageId IS NULL OR id < :beforeMessageId) " +
            "ORDER BY id DESC LIMIT :limit"
    )
    suspend fun getPageBySession(
        sessionId: Long,
        beforeMessageId: Long?,
        limit: Int
    ): List<ChatMessageEntity>

    @Query(
        "SELECT id, sessionId, role, substr(content, 1, 4000) AS content, timestamp FROM chat_messages WHERE sessionId = :sessionId " +
            "AND role IN ('USER', 'ASSISTANT') " +
            "AND (:beforeMessageId IS NULL OR id < :beforeMessageId) " +
            "ORDER BY id DESC LIMIT :limit"
    )
    suspend fun getHistoryPageBySession(
        sessionId: Long,
        beforeMessageId: Long?,
        limit: Int
    ): List<ChatMessageSource>

    @Query("SELECT substr(content, 1, 4000) FROM chat_messages WHERE sessionId = :sessionId AND role = 'USER' ORDER BY id DESC LIMIT 1")
    suspend fun latestUserContent(sessionId: Long): String?

    @Query("SELECT * FROM chat_messages WHERE messageId = :messageId LIMIT 1")
    suspend fun getByMessageId(messageId: String): ChatMessageEntity?

    @Query(
        "SELECT * FROM chat_messages WHERE sessionId = :sessionId AND content LIKE '%' || :query || '%' ORDER BY timestamp ASC"
    )
    suspend fun searchByContent(sessionId: Long, query: String): List<ChatMessageEntity>

    @Query(
        "SELECT * FROM chat_messages WHERE content LIKE '%' || :query || '%' ORDER BY timestamp DESC LIMIT :limit"
    )
    suspend fun searchAllByContent(query: String, limit: Int): List<ChatMessageEntity>

    /** Bounded source-message candidates for cross-session recall. Excludes tool/system output. */
    @Query(
        "SELECT id, sessionId, role, substr(content, 1, 4000) AS content, timestamp FROM chat_messages WHERE role IN ('USER', 'ASSISTANT') " +
            "AND content LIKE '%' || :term || '%' ORDER BY timestamp DESC, id DESC LIMIT :limit"
    )
    suspend fun searchHistoryCandidates(term: String, limit: Int): List<ChatMessageSource>

    @Query(
        "SELECT id, sessionId, role, substr(content, :offset + 1, 4000) AS content, " +
            "timestamp, length(content) AS totalChars FROM chat_messages " +
            "WHERE id = :rowId AND sessionId = :sessionId AND role IN ('USER', 'ASSISTANT') LIMIT 1"
    )
    suspend fun readHistoryChunk(sessionId: Long, rowId: Long, offset: Int): ChatMessageChunk?


    @Query("DELETE FROM chat_messages WHERE sessionId = :sessionId")
    suspend fun deleteBySession(sessionId: Long)
}
