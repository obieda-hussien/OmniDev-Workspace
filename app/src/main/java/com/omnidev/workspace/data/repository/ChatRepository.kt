package com.omnidev.workspace.data.repository

import com.omnidev.workspace.data.db.dao.ChatMessageDao
import com.omnidev.workspace.data.db.dao.ChatSessionDao
import com.omnidev.workspace.data.db.entities.ChatMessageEntity
import com.omnidev.workspace.data.db.entities.ChatSessionEntity
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.ui.chat.AgentConsoleEntry
import com.omnidev.workspace.ui.chat.AgentConsoleSerializer
import com.omnidev.workspace.ui.chat.SessionTranscriptSnapshot
import com.omnidev.workspace.ui.chat.SessionTranscriptTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import com.omnidev.workspace.data.db.entities.ChatHistoryMetadataEntity
import com.omnidev.workspace.domain.history.ChatMetadataModel
import kotlinx.coroutines.yield
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

/**
 * Repository that persists chat sessions and their messages to Room.
 *
 * Provides a clean API for [ChatViewModel] to:
 * - Create new sessions and save messages to them.
 * - Load past sessions for the history drawer.
 * - Restore a previous session's message history, including per-message agent console entries.
 */
class ChatRepository(
    private val sessionDao: ChatSessionDao,
    private val messageDao: ChatMessageDao
) {
    private val groundedRecall = GroundedChatRecall(sessionDao, messageDao)

    suspend fun recallHistory(query: String, limit: Int = 8, sessionId: Long? = null) =
        groundedRecall.search(query, limit, sessionId)

    suspend fun readHistoryPage(sessionId: Long, beforeId: Long? = null, limit: Int = 20) =
        groundedRecall.page(sessionId, beforeId, limit)

    suspend fun readHistoryChunk(sessionId: Long, rowId: Long, offset: Int = 0) =
        groundedRecall.chunk(sessionId, rowId, offset)

    /** Connected-app and messaging runs must not browse another conversation's archive. */
    suspend fun isExternalHistoryScope(activeSessionId: Long?): Boolean =
        activeSessionId?.let { sessionDao.getById(it)?.source != ChatSessionEntity.SOURCE_APP } ?: false

    suspend fun listHistorySessions(query: String, limit: Int, offset: Int) =
        sessionDao.listHistorySessions(query.take(100), limit.coerceIn(1, 30), offset.coerceIn(0, 10_000))

    suspend fun getHistorySession(sessionId: Long) = sessionDao.getById(sessionId)

    companion object {
        /**
         * Maximum number of characters stored per message. Truncation prevents unbounded
         * database growth from very long AI responses; the full text is always visible in
         * the live UI — only the persisted copy is capped.
         */
        private const val DEFAULT_SESSION_TITLE = "New conversation"
        private const val MAX_STORED_MESSAGE_CHARS = 100_000
        private const val MAX_STORED_SOURCE_CONTEXT_CHARS = 250_000
        private val externalSessionMutex = Mutex()
    }

    private val json = Json { ignoreUnknownKeys = true }
    private fun metadata(message: ChatMessage): String = json.encodeToString(message.copy(
        content = "", toolCalls = emptyList(), toolResults = emptyList(), thinkingContent = null,
        attachments = message.attachments.map { it.copy(base64Data = null) }))
    private fun decodeMetadata(raw: String): ChatMessage? =
        runCatching { json.decodeFromString<ChatMessage>(raw) }.getOrNull()

    suspend fun updateRun(rowId: Long, message: ChatMessage, entries: List<AgentConsoleEntry>, titleSessionId: Long? = null) = withContext(Dispatchers.Default) {
        if (rowId < 0) return@withContext
        val content = message.content.take(MAX_STORED_MESSAGE_CHARS)
        val console = AgentConsoleSerializer.serialize(entries)
        if (message.titleReplyComplete && titleSessionId != null) {
            messageDao.finishTitleReply(rowId, content, console, metadata(message))
            sessionDao.refreshHistoryMetadata(titleSessionId)
        } else messageDao.updateChatRun(rowId, content, console, metadata(message))
    }

    suspend fun replaceLastTurn(sessionId: Long, expectedUserId: String, replacement: ChatMessage): Boolean =
        withContext(Dispatchers.Default) {
            val replaced = messageDao.replaceLastTurn(expectedUserId, ChatMessageEntity(
                sessionId = sessionId, role = replacement.role.name,
                content = replacement.content.take(MAX_STORED_MESSAGE_CHARS), timestamp = replacement.timestamp,
                messageId = replacement.messageId, replyToMessageId = replacement.replyToMessageId,
                metadataJson = metadata(replacement)
            ))
            if (replaced) sessionDao.refreshHistoryMetadata(sessionId)
            replaced
        }

    suspend fun updateMetadata(sessionId: Long, message: ChatMessage) =
        withContext(Dispatchers.Default) {
            messageDao.updateMetadata(sessionId, message.messageId, metadata(message))
        }

    /** Observe all sessions ordered newest-first (for the navigation drawer). */
    fun observeMessages(sessionId: Long) = messageDao.observeBySession(sessionId)

    // A stream checkpoint changes the table frequently. Media delivery only needs
    // media rows, not a second full transcript and its console/source payloads.
    fun observeMediaMessages(sessionId: Long) =
        messageDao.observeMediaBySession(sessionId).distinctUntilChanged()

    fun observeSessions(): Flow<List<ChatSessionEntity>> = sessionDao.observeAll()
    fun observeHistoryMetadata() = sessionDao.observeHistoryMetadata()

    /** Cancellable, lazy backfill. Each batch is bounded; no transcript-wide model call. */
    suspend fun refreshHistoryMetadata() = withContext(Dispatchers.IO) {
        while (true) {
            currentCoroutineContext().ensureActive()
            val ids = sessionDao.pendingHistoryMetadata(ChatMetadataModel.VERSION, 20)
            if (ids.isEmpty()) break
            sessionDao.refreshHistoryMetadataBatch(ids)
            yield()
        }
    }

    suspend fun setHistoryTopic(id: Long, topic: String?) {
        require(topic == null || ChatMetadataModel.Topic.values().any { it.id == topic })
        sessionDao.setHistoryTopic(id, topic)
    }

    /**
     * Creates a new session with the given title and returns its generated ID.
     */
    suspend fun createSession(title: String): Long {
        val result = ChatMetadataModel.analyze(listOf(title), ChatSessionEntity.SOURCE_APP, "")
        return sessionDao.createWithMetadata(ChatSessionEntity(title = result.title),
            ChatHistoryMetadataEntity(0, topic = result.topic, generatedTitle = result.title,
                serviceTags = result.serviceTags, titleOrigin = "automatic"))
    }

    /**
     * Resolve a durable conversation owned by an external application.
     *
     * [conversationId] is client-stable (for example one AndroidIDE project chat). Reusing it
     * continues the same Workspace history row, including Agent Console data.
     */
    suspend fun listExternalSessions(
        packageName: String,
        search: String = "",
        beforeUpdatedAt: Long? = null,
        limit: Int = 50
    ): List<ChatSessionEntity> =
        sessionDao.listExternalSessions(
            packageName = packageName,
            beforeUpdatedAt = beforeUpdatedAt,
            search = search.trim(),
            limit = limit.coerceIn(1, 100)
        )

    suspend fun getExternalSession(
        packageName: String,
        conversationId: String
    ): ChatSessionEntity? =
        sessionDao.getByExternalConversation(packageName, conversationId)

    suspend fun loadExternalMessagePage(
        sessionId: Long,
        beforeMessageId: Long? = null,
        limit: Int = 100
    ): List<ChatMessageEntity> =
        messageDao.getPageBySession(
            sessionId = sessionId,
            beforeMessageId = beforeMessageId,
            limit = limit.coerceIn(1, 200)
        ).asReversed()

    suspend fun getOrCreateExternalSession(
        packageName: String,
        appName: String,
        conversationId: String,
        topicTitle: String,
        replaceExistingTitle: Boolean = false
    ): Long = externalSessionMutex.withLock {
        val existing = sessionDao.getByExternalConversation(packageName, conversationId)
        if (existing != null) {
            sessionDao.touchExternalSession(
                id = existing.id,
                appName = appName,
                title = if (replaceExistingTitle && topicTitle.isNotBlank()) topicTitle else existing.title,
                timestamp = System.currentTimeMillis()
            )
            return@withLock existing.id
        }

        sessionDao.insert(
            ChatSessionEntity(
                title = topicTitle.ifBlank { DEFAULT_SESSION_TITLE },
                source = ChatSessionEntity.SOURCE_EXTERNAL_APP,
                sourceAppPackage = packageName,
                sourceAppName = appName,
                externalConversationId = conversationId
            )
        )
    }

    /**
     * Updates the session title and last-updated timestamp.
     */
    suspend fun touchSession(sessionId: Long, title: String) {
        sessionDao.touchProvidedTitle(sessionId, title, System.currentTimeMillis())
    }

    /**
     * Persists the latest run status into the session title so it is visible in history.
     * Existing status suffixes are replaced; the original title is preserved.
     */
    suspend fun updateSessionRunStatus(sessionId: Long, statusLabel: String) {
        sessionDao.setRunStatus(sessionId, statusLabel, System.currentTimeMillis())
    }

    /**
     * Persists a [ChatMessage] to the given session, optionally with agent console entries.
     * Content is truncated to [MAX_STORED_MESSAGE_CHARS] chars to keep DB size manageable.
     * The full text is always visible in the live in-memory UI state.
     *
     * The [ChatMessage.messageId] is preserved exactly as-is so callers can later look up
     * the message by its stable UUID (e.g. to resolve a reply reference).
     *
     * @param consoleEntries Agent console entries to persist alongside this message (assistant only).
     */
    suspend fun saveMessage(
        sessionId: Long,
        message: ChatMessage,
        consoleEntries: List<AgentConsoleEntry> = emptyList(),
        sourceContextJson: String = ""
    ): Long = withContext(Dispatchers.Default) {
        val rowId = messageDao.insert(
            ChatMessageEntity(
                sessionId = sessionId,
                role = message.role.name,
                content = message.content.take(MAX_STORED_MESSAGE_CHARS),
                timestamp = message.timestamp,
                consoleEntriesJson = AgentConsoleSerializer.serialize(consoleEntries),
                messageId = message.messageId,
                replyToMessageId = message.replyToMessageId,
                metadataJson = metadata(message),
                sourceContextJson = sourceContextJson.take(MAX_STORED_SOURCE_CONTEXT_CHARS)
            ), completedTitleReply = message.titleReplyComplete
        )
        if (rowId >= 0 && (message.role == MessageRole.USER || message.titleReplyComplete)) sessionDao.refreshHistoryMetadata(sessionId)
        rowId
    }

    /**
     * Loads all messages for a session and converts them to [ChatMessage] domain objects.
     * Also returns a map from message timestamp → agent console entries for assistant messages
     * that had console data saved.
     *
     * @return Pair of (messages, messageConsoleEntries map keyed by message timestamp).
     */
    suspend fun loadMessages(sessionId: Long): Pair<List<ChatMessage>, Map<Long, List<AgentConsoleEntry>>> =
        decodeMessages(messageDao.getBySession(sessionId))

    /**
     * Read the entire saved archive for one session directly from Room. Never export the
     * UI's virtualized/streaming list or use timestamp-keyed console maps (timestamps can tie).
     */
    suspend fun loadSessionExport(sessionId: Long): SessionTranscriptSnapshot? =
        withContext(Dispatchers.IO) {
            val session = sessionDao.getById(sessionId) ?: return@withContext null
            val rows = messageDao.getBySession(sessionId).sortedWith(compareBy({ it.timestamp }, { it.id }))
            val turns = rows.map { row ->
                currentCoroutineContext().ensureActive()
                val console = if (row.consoleEntriesJson.isBlank()) emptyList()
                    else AgentConsoleSerializer.deserialize(row.consoleEntriesJson)
                SessionTranscriptTurn(
                    role = runCatching { MessageRole.valueOf(row.role) }.getOrDefault(MessageRole.SYSTEM),
                    content = row.content,
                    timestamp = row.timestamp,
                    attachmentNames = decodeMessage(row).attachments.map { it.fileName },
                    consoleEntries = console,
                    consoleUnavailable = row.consoleEntriesJson.isNotBlank() && console.isEmpty()
                )
            }
            SessionTranscriptSnapshot(session.title, session.createdAt, turns)
        }

    /** Reuse the rows Room already emitted; never query the whole transcript twice. */
    internal suspend fun decodeMessages(entities: List<ChatMessageEntity>): Pair<List<ChatMessage>, Map<Long, List<AgentConsoleEntry>>> =
        withContext(Dispatchers.Default) {
            val messages = ArrayList<ChatMessage>(entities.size)
            val consoles = LinkedHashMap<Long, List<AgentConsoleEntry>>()
            for (entity in entities) {
                currentCoroutineContext().ensureActive()
                messages += decodeMessage(entity)
                if (entity.consoleEntriesJson.isNotBlank()) {
                    consoles[entity.timestamp] = AgentConsoleSerializer.deserialize(entity.consoleEntriesJson)
                }
            }
            messages to consoles
        }

    /** Metadata is decoded once per row, including legacy or malformed rows. */
    private fun decodeMessage(entity: ChatMessageEntity): ChatMessage {
        val meta = decodeMetadata(entity.metadataJson)
        return ChatMessage(
            role = runCatching { MessageRole.valueOf(entity.role) }.getOrDefault(MessageRole.USER),
            content = entity.content,
            timestamp = entity.timestamp,
            messageId = entity.messageId.ifBlank { entity.id.toString() },
            replyToMessageId = entity.replyToMessageId,
            executionRequest = meta?.executionRequest,
            attachments = meta?.attachments.orEmpty(),
            userInput = meta?.userInput,
            userMode = meta?.userMode,
            userScopePath = meta?.userScopePath,
            runDetails = meta?.runDetails
        )
    }

    /** Looks up a message by stable identity, preserving its edit/reply metadata. */
    suspend fun getMessageById(messageId: String): ChatMessage? = withContext(Dispatchers.Default) {
        messageDao.getByMessageId(messageId)?.let(::decodeMessage)
    }

    suspend fun searchAllMessages(query: String, limit: Int = 10): List<ChatMessage> =
        withContext(Dispatchers.Default) {
            messageDao.searchAllByContent(query, limit).map(::decodeMessage)
        }

    suspend fun searchMessages(sessionId: Long, query: String): List<ChatMessage> =
        withContext(Dispatchers.Default) {
            messageDao.searchByContent(sessionId, query).map(::decodeMessage)
        }

    /** Deletes a session and all its messages (cascade delete handles messages). */
    suspend fun deleteSession(sessionId: Long) = sessionDao.deleteById(sessionId)

    /** Deletes all sessions (cascade delete handles their messages). */
    suspend fun deleteAllSessions() = sessionDao.deleteAll()

    /** Deletes multiple sessions by their IDs. */
    suspend fun deleteSelectedSessions(ids: Set<Long>) {
        ids.forEach { sessionDao.deleteById(it) }
    }

    /** Toggles the pinned state for the given session. */
    suspend fun togglePin(sessionId: Long) {
        val session = sessionDao.getById(sessionId) ?: return
        sessionDao.setPin(sessionId, !session.isPinned)
    }

    /** Renames the given session. */
    suspend fun renameSession(sessionId: Long, newTitle: String) {
        sessionDao.renameWithOwnership(sessionId, newTitle.take(200))
    }

    /**
     * Finds an existing Telegram session for [telegramChatId], or creates a new one
     * if none exists. Updates the title and timestamp on each call to keep it current —
     * Telegram chat titles can change, and the timestamp keeps the session visible at the top
     * of the sorted history list after each new message.
     * Returns the session's primary-key ID.
     */
    suspend fun findOrCreateTelegramSession(telegramChatId: Long, title: String): Long {
        val existing = sessionDao.getByTelegramChatId(telegramChatId)
        if (existing != null) {
            sessionDao.touchProvidedTitle(existing.id, title, System.currentTimeMillis())
            return existing.id
        }
        return sessionDao.insert(
            ChatSessionEntity(
                title = title,
                source = ChatSessionEntity.SOURCE_TELEGRAM,
                telegramChatId = telegramChatId
            )
        )
    }

    suspend fun findOrCreateDiscordSession(discordChannelId: String, title: String): Long {
        val existing = sessionDao.getByDiscordChannelId(discordChannelId)
        if (existing != null) {
            sessionDao.touchProvidedTitle(existing.id, title, System.currentTimeMillis())
            return existing.id
        }
        return sessionDao.insert(
            ChatSessionEntity(
                title = "💬 Discord: $title",
                source = ChatSessionEntity.SOURCE_DISCORD,
                discordChannelId = discordChannelId
            )
        )
    }

    suspend fun findOrCreateWhatsAppBridgeSession(jid: String, title: String): Long {
        val existing = sessionDao.getByWhatsAppJid(jid)
        if (existing != null) {
            sessionDao.touchProvidedTitle(existing.id, title, System.currentTimeMillis())
            return existing.id
        }
        return sessionDao.insert(
            ChatSessionEntity(
                title = "💬 WhatsApp: $title",
                source = ChatSessionEntity.SOURCE_WHATSAPP_BRIDGE,
                whatsappJid = jid
            )
        )
    }
}
