package com.omnidev.workspace.data.autopilot

import android.content.Context
import com.omnidev.workspace.data.background.BackgroundChatRuntime
import com.omnidev.workspace.data.background.BackgroundChatTaskStore
import com.omnidev.workspace.data.db.OmniDevDatabase
import com.omnidev.workspace.data.db.entities.ChatSessionEntity
import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole
import com.omnidev.workspace.data.repository.ChatRepository
import com.omnidev.workspace.domain.engine.OmniMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

object HeadlessRunStarter {
    private const val MAX_TASK_CHARS = 4_000
    private const val MAX_EVENT_CHARS = 160

    /** Receives only the caller's metadata-only event line, which must omit message bodies and sender names. */
    fun buildPrompt(taskPrompt: String, eventLine: String): String {
        if (taskPrompt.isBlank()) return ""
        val event = eventLine.lineSequence().first().trim().take(MAX_EVENT_CHARS)
        return taskPrompt.trim().take(MAX_TASK_CHARS) + "\n\nEvent: " + event
    }

    suspend fun start(
        context: Context,
        sessionId: Long?,
        taskPrompt: String,
        eventLine: String
    ): String? = start(sessionId, taskPrompt, eventLine) { context.applicationContext }

    internal suspend fun start(
        sessionId: Long?,
        taskPrompt: String,
        eventLine: String,
        applicationContext: () -> Context
    ): String? = startPrompt(sessionId, taskPrompt, buildPrompt(taskPrompt, eventLine), applicationContext)

    internal suspend fun startWakeBatch(
        context: Context,
        taskPrompt: String,
        events: List<NotificationWakeEvent>,
    ): String? {
        val first = events.first()
        val eventLine = AutopilotWakeRun.eventLine(
            first.packageName,
            first.conversationLabel,
            first.senderLabel,
        )
        val prompt = buildPrompt(taskPrompt, eventLine) +
            "\n\nUse the tools an in-app run uses. Anything that needs the owner's approval is refused " +
            "while he is away: report what you would have done instead of assuming it happened." +
            events.joinToString(separator = "\n", prefix = "\nHandle the notifications in the order listed by timestamp below.\n") {
                it.timestampMs.toString()
            }
        return startPrompt(null, taskPrompt, prompt) { context.applicationContext }
    }

    private suspend fun startPrompt(
        sessionId: Long?,
        taskPrompt: String,
        prompt: String,
        applicationContext: () -> Context,
    ): String? {
        if (taskPrompt.isBlank()) return null

        return withContext(Dispatchers.IO) {
            val app = applicationContext()
            val database = OmniDevDatabase.getInstance(app)
            val repository = ChatRepository(database.chatSessionDao(), database.chatMessageDao())
            val id = sessionId?.let { repository.getHistorySession(it) }
                ?.takeIf { it.source == ChatSessionEntity.SOURCE_APP }
                ?.id
                ?: repository.createSession(taskPrompt.trim().take(50))
            val message = ChatMessage(role = MessageRole.USER, content = prompt)
            check(repository.saveMessage(id, message) >= 0) { "Could not save the event run prompt." }
            val run = BackgroundChatTaskStore.arm(
                context = app,
                sessionId = id,
                userMessageId = message.messageId,
                userTimestamp = message.timestamp,
                // A wake runs with the action tools an in-app run has; the gates still decide execution.
                // Chat, not Agent: the Chat list is the set the wake guard was written against, and
                // this version of the autopilot reads, writes files, remembers and sends a granted
                // reply. Driving the screen comes back when there is an approval queue to hold it.
                mode = OmniMode.CHAT.name,
                scopePath = "",
                ownerUi = false,
                eventTriggered = true
            )
            BackgroundChatRuntime.ensureStarted(app, pendingKickToken = run.token)
            BackgroundChatRuntime.kick(run.token)
            run.token
        }
    }
}
