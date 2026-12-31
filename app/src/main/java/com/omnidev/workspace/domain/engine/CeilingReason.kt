package com.omnidev.workspace.domain.engine

/**
 * The last thing a run knew about why it could not finish, at the moment the ceiling refused its next
 * request.
 *
 * The reason carries no words of its own: it says which kind of knowledge it is and what that knowledge
 * was. The sentence that shows it is built in the conversation's language, so an Arabic ending cannot
 * end up with an English clause inside it - the defect that made this a type instead of a string.
 *
 * The sources are the ones the run already holds, and the first that is set wins, because it is the
 * closest to the cause:
 * 1. planning's own diagnostic, when a plan could not be produced or revised,
 * 2. the last step's failure notice, including a call that was refused before dispatch,
 * 3. the last thing the run refused to accept from the model.
 *
 * Nothing here reads provider text into the sentence: the diagnostics are the runtime's own codes.
 */
sealed interface CeilingReason {
    /** Planning's own diagnostic, which is a code rather than prose. */
    data class Planning(val detail: String) : CeilingReason

    /** The last step's failure, as the notice it already is, so it words itself in each language. */
    data class LastStep(val notice: RuntimeNotice) : CeilingReason

    /** The step the run was on when it stopped moving, as the notice that words itself per language. */
    data class UnfinishedStep(val notice: RuntimeNotice.UnfinishedStep) : CeilingReason

    /** The last thing the run refused to accept from the model. */
    data class AnswerRefused(val subject: String) : CeilingReason

    companion object {
        fun of(
            planningDiagnostic: String?,
            stepNotice: RuntimeNotice?,
            refusal: CeilingReason?,
        ): CeilingReason? = listOfNotNull(
            text(planningDiagnostic)?.let(::Planning),
            stepNotice?.let(::LastStep),
            refusal,
        ).firstOrNull()

        private fun text(value: String?): String? =
            value?.trim()?.takeIf { it.isNotEmpty() }?.take(200)
    }
}
