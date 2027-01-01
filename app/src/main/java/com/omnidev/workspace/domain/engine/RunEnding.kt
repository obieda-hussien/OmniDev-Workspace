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
    /**
     * The run used every provider request it was allowed. It is not [INTERRUPTED]: nothing went wrong
     * and nothing timed out, the run kept the limit it was given, and the label has to say that.
     */
    const val CEILING_REACHED = "Stopped at the call ceiling"

    /** The session's run-status label for a run that stopped. */
    fun status(terminal: TerminalOutcome?): String = if (terminal != null) FAILED else INTERRUPTED

    /**
     * What a run stopped at the ceiling says. One sentence, and it says what survived.
     *
     * [used] is the number of requests the run made - the same number the row shows - rather than the
     * ceiling, so the sentence and the row cannot drift apart by an invariant nothing asserts.
     *
     * [phase] names the request that was refused and [reason] is what the run already knew about why it
     * could not finish. A sentence that reports only a limit leaves the person with nothing to act on,
     * which is the defect the planning ending fixed. The reason carries its kind and its knowledge, not
     * a sentence, so the ending can word it in the conversation's own language.
     */
    fun ceilingReport(
        used: Int,
        phase: String? = null,
        reason: CeilingReason? = null,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): String = RuntimeCopy.text(RuntimeNotice.CeilingReached(used, phase, reason), language)

    /**
     * What a run says when planning produced no plan it could use.
     *
     * The run never reached its first action in this segment, so the sentence says what was lost first,
     * why it was lost second, and what survived last. It never claims the device is unchanged: a resumed
     * task may already have completed steps that changed it, and the only honest claim is about what this
     * run attempted after the point it stopped.
     */
    fun planningReport(
        reason: String,
        detail: String? = null,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): String = RuntimeCopy.text(RuntimeNotice.PlanningFailed(reason, detail), language)

    /** What a run says when the model answered nothing repeatedly; see [RuntimeNotice.EmptyAnswers]. */
    fun emptyAnswersReport(
        count: Int,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): String = RuntimeCopy.text(RuntimeNotice.EmptyAnswers(count), language)

    /** The message the conversation keeps for a run that stopped at the ceiling. */
    fun ceilingMessage(
        used: Int,
        phase: String? = null,
        reason: CeilingReason? = null,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): ChatMessage = ChatMessage(
        role = MessageRole.ASSISTANT,
        content = ceilingReport(used, phase, reason, language),
    )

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
