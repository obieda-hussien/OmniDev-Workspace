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
     * which is the defect the planning ending fixed.
     */
    fun ceilingReport(used: Int, phase: String? = null, reason: String? = null): String = buildString {
        append("Stopped at the call ceiling: this run used all $used provider requests it was allowed.")
        val forWhat = phase?.trim()?.takeIf { it.isNotEmpty() }
        if (forWhat != null) append(" The request it could not make was the one for $forWhat.")
        val known = reason?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        if (known != null) append(" The last thing it knew: $known.")
        append(" What is above is what it finished; nothing after this point was attempted.")
    }

    /**
     * What a run says when planning produced no plan it could use.
     *
     * The run never reached its first action in this segment, so the sentence says what was lost first,
     * why it was lost second, and what survived last. It never claims the device is unchanged: a resumed
     * task may already have completed steps that changed it, and the only honest claim is about what this
     * run attempted after the point it stopped.
     */
    fun planningReport(reason: String, detail: String? = null): String {
        val why = when (reason) {
            "PLAN_GENERATION_INVALID" ->
                "the model answered the planning request twice with something that is not a usable plan"
            "PLANNING_PROVIDER_UNAVAILABLE" -> "the request that builds the plan failed"
            "PLANNING_CONTEXT_LIMIT" -> "the planning request does not fit this model's context window"
            "PLANNING_TOKEN_BUDGET" -> "there was not enough token budget left to plan"
            "PLAN_COMMIT_REJECTED" -> "the plan could not be saved"
            "UNRESOLVED_SIDE_EFFECT" ->
                "an earlier action's outcome is still unknown, so the plan cannot be rebuilt"
            else -> "planning ended with $reason"
        }
        // The detail is the planner's own code (MALFORMED_JSON, or the validator's issue codes), never
        // the model's text, so it can be shown: it is the difference between "the model did not answer
        // with the object" and "it did and the plan was rejected".
        val known = detail?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
        val cause = if (known != null) "$why ($known)" else why
        return "Stopped before this run could plan: $cause. Nothing after this point was attempted."
    }

    /** The message the conversation keeps for a run that stopped at the ceiling. */
    fun ceilingMessage(used: Int, phase: String? = null, reason: String? = null): ChatMessage = ChatMessage(
        role = MessageRole.ASSISTANT,
        content = ceilingReport(used, phase, reason),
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
