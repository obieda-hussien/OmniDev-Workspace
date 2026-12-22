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

    /**
     * What the armed task allows, in the run's own prompt.
     *
     * The owner's rule is that a step the task calls for is done and a step it does not call for is
     * refused. Saying which steps those are, from the same derivation the gate uses, means the run
     * knows its boundary before it acts instead of learning it from a refusal.
     */
    internal fun authorityLine(taskPrompt: String): String {
        val target = WakeScope.of(taskPrompt).delete
            ?: return "\n\nNo exact file deletion is authorized by this task. Use only reviewed reads."
        return "\n\nThe task authorizes deletion of this exact file: ${target.path}. Other tool effects are refused."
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
    ): String? = startPrompt(
        sessionId,
        taskPrompt,
        buildPrompt(taskPrompt, eventLine) + authorityLine(taskPrompt),
        applicationContext = applicationContext,
    )

    internal suspend fun startWakeBatch(
        context: Context,
        taskPrompt: String,
        events: List<NotificationWakeEvent>,
        beforeKick: suspend (String) -> Unit,
    ): String? {
        val first = events.first()
        val eventLine = AutopilotWakeRun.eventLine(
            first.packageName,
            first.conversationLabel,
            first.senderLabel,
        )
        val prompt = buildPrompt(taskPrompt, eventLine) + authorityLine(taskPrompt) +
            events.joinToString(separator = "\n", prefix = "\nHandle the notifications in the order listed by timestamp below.\n") {
                it.timestampMs.toString()
            }
        return startPrompt(null, taskPrompt, prompt, beforeKick) { context.applicationContext }
    }

    private suspend fun startPrompt(
        sessionId: Long?,
        taskPrompt: String,
        prompt: String,
        beforeKick: suspend (String) -> Unit = {},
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
                // Agent, like an in-app action run: the owner asked for a wake that acts normally,
                // and nothing is withheld from it for being a wake.
                mode = OmniMode.AGENT.name,
                scopePath = "",
                ownerUi = false,
                eventTriggered = true
            )
            beforeKick(run.token)
            BackgroundChatRuntime.ensureStarted(app, pendingKickToken = run.token)
            BackgroundChatRuntime.kick(run.token)
            run.token
        }
    }
}
