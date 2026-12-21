package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.model.ChatMessage
import com.omnidev.workspace.data.model.MessageRole

/**
 * How a run that stopped before finishing is recorded, and what the conversation shows for it.
 *
 * A typed [TerminalOutcome] means the runtime knows why it stopped: its sentence is the answer and
 * the run is a failure. Without one the run was interrupted, and the checkpoint is the account of
 * what was kept.
 */
object RunEnding {
    const val COMPLETED = "Completed"
    const val FAILED = "Failed"
    const val INTERRUPTED = "Stopped by guard/timeout"
    /** The run stopped because the person stopped it. */
    const val STOPPED_BY_USER = "Stopped by user"

    /** The session's run-status label for a run that stopped. */
    fun status(terminal: TerminalOutcome?): String = if (terminal != null) FAILED else INTERRUPTED

    /** The one message the conversation keeps for a run that stopped. */
    fun message(
        terminal: TerminalOutcome?,
        reason: String?,
        draft: String?,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): ChatMessage = ChatMessage(
        role = MessageRole.ASSISTANT,
        content = terminal?.sentence ?: InterruptionCheckpoint.render(reason, draft, language),
    )
}
