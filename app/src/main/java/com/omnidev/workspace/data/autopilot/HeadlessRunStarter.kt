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
        val scope = WakeScope.of(taskPrompt)
        if (scope.isUnreadable) {
            return "\n\nWhat this task allows: nothing. Nothing in it names a step it may take, " +
                "so every change, command, message and payment is refused and reported."
        }
        val parts = scope.grants.map { (capability, targets) ->
            val named = targets.joinToString(", ") { it.text }
            if (named.isBlank()) {
                capability.describe() + " (no target named, so none is allowed)"
            } else {
                capability.describe() + " (" + named + ")"
            }
        }
        return "\n\nWhat this task allows, and only on the targets it names: " +
            parts.joinToString("; ") + ". A step on anything else is refused and reported."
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
        applicationContext,
    )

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
            "\n\nUse the tools an in-app run uses. The task above is what you are here to do, and it " +
            "is your authority: a step the task calls for, do it without asking anyone. A step the " +
            "task does not call for is refused and reported, so do not take it and do not pretend " +
            "it happened." +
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
                // Agent, like an in-app action run: the owner asked for a wake that acts normally,
                // and nothing is withheld from it for being a wake.
                mode = OmniMode.AGENT.name,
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
