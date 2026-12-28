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
     */
    fun ceilingReport(used: Int): String =
        "Stopped at the call ceiling: this run used all $used provider requests it was allowed. " +
            "What is above is what it finished; nothing after this point was attempted."

    /**
     * What a run says when planning produced no plan it could use.
     *
     * The run never reached its first action, so the sentence says that first: what was lost is the
     * work, why it was lost is that the model would not produce a plan, and the exception text (if
     * any) comes last. [reason] is the planner's own code, kept because it is the only account of
     * which part of planning failed.
     */
    fun planningReport(reason: String): String = when (reason) {
        "PLAN_GENERATION_INVALID" ->
            "Stopped before doing anything: the model answered the planning request twice with something " +
                "that is not a usable plan. Nothing was changed on the device."
        "PLANNING_PROVIDER_UNAVAILABLE" ->
            "Stopped before doing anything: the request that builds the plan failed. Nothing was changed on the device."
        "PLANNING_CONTEXT_LIMIT" ->
            "Stopped before doing anything: the planning request does not fit this model's context window. " +
                "Nothing was changed on the device."
        "PLANNING_TOKEN_BUDGET" ->
            "Stopped before doing anything: there was not enough token budget left to plan. Nothing was changed on the device."
        "PLAN_COMMIT_REJECTED" ->
            "Stopped before doing anything: the plan could not be saved. Nothing was changed on the device."
        "UNRESOLVED_SIDE_EFFECT" ->
            "Stopped before starting work: an earlier action's outcome is still unknown, so the plan cannot be " +
                "rebuilt. Nothing was attempted after that point."
        else ->
            "Stopped before doing anything: planning ended with $reason. Nothing was changed on the device."
    }

    /** The message the conversation keeps for a run that stopped at the ceiling. */
    fun ceilingMessage(used: Int): ChatMessage = ChatMessage(
        role = MessageRole.ASSISTANT,
        content = ceilingReport(used),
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
