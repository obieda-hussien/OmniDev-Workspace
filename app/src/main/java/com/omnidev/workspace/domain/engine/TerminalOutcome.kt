package com.omnidev.workspace.domain.engine

/**
 * Why a run ended without finishing, as a type instead of a string.
 *
 * [sentence] is the only part that reaches the conversation: one plain sentence about what could
 * not be done. [kind], [subject] and [detail] exist so the console log can record what stopped the
 * run without any of it being shown to a person.
 */
data class TerminalOutcome(
    val kind: Kind,
    val sentence: String,
    val subject: String? = null,
    val detail: String? = null,
) {
    enum class Kind {
        /** A retryable remote failure that retrying did not clear. */
        TRANSIENT_TOOL_FAILURE,

        /** A tool failed for a reason a retry cannot fix. */
        TOOL_FAILURE,

        /** Every recovery strategy for the unfinished step was spent. */
        RECOVERY_EXHAUSTED,

        /** Planning produced no plan this run could execute, so no work was started. */
        PLANNING_FAILED,

        /** The model answered with nothing, repeatedly, so no work could start. */
        MODEL_EMPTY,
    }

    /**
     * The console line for this outcome: the kind and the short fields that name what failed.
     * Never the sentence and never the user's own text, which the fields above already exclude.
     */
    fun diagnostics(): String = buildString {
        append("run ended: ").append(kind.name.lowercase().replace('_', ' '))
        subject?.trim()?.takeIf { it.isNotEmpty() }?.let { append("; subject=").append(it) }
        detail?.trim()?.takeIf { it.isNotEmpty() }?.let { append("; detail=").append(it) }
    }

    companion object {
        /** The outcome for a tool failure notice, or null when the notice is not about a tool. */
        fun of(notice: RuntimeNotice?, sentence: String): TerminalOutcome? {
            val failure = notice as? RuntimeNotice.ToolFailure ?: return null
            return TerminalOutcome(
                kind = if (failure.transient) Kind.TRANSIENT_TOOL_FAILURE else Kind.TOOL_FAILURE,
                sentence = sentence,
                subject = failure.subject,
                detail = failure.detail,
            )
        }

        /**
         * The outcome for a spent recovery budget. A tool failure keeps its own kind and subject;
         * otherwise the budget itself is the reason.
         */
        fun exhausted(notice: RuntimeNotice?, sentence: String): TerminalOutcome =
            of(notice, sentence) ?: TerminalOutcome(
                kind = Kind.RECOVERY_EXHAUSTED,
                sentence = sentence,
                detail = "recovery budget spent after three strategies",
            )
    }
}
