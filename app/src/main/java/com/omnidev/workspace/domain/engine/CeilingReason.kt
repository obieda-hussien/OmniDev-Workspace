package com.omnidev.workspace.domain.engine

/**
 * The last thing a run knew about why it could not finish, at the moment the ceiling refused its next
 * request.
 *
 * The refusal used to carry only counts, so the reason was dropped at the last moment and the person
 * read a sentence about a limit instead of a sentence about the failure. Planning's ending already
 * learned this lesson; this is the same fix one layer down.
 *
 * The sources are the ones the run already holds, and the first that is set wins, because it is the
 * closest to the cause:
 * 1. planning's own diagnostic, when a plan could not be produced or revised,
 * 2. the last step's failure notice, including a call that was refused before dispatch,
 * 3. the last thing the run refused to accept from the model.
 *
 * Nothing here reads provider text into the sentence: the diagnostics are the runtime's own codes.
 */
internal object CeilingReason {
    fun of(planningDiagnostic: String?, stepNotice: RuntimeNotice?, lastRejection: String?): String? =
        listOfNotNull(
            text(planningDiagnostic)?.let { "planning said $it" },
            notice(stepNotice)?.let { "the last step failed: $it" },
            text(lastRejection)?.let { "the last answer it refused was about $it" },
        ).firstOrNull()

    private fun text(value: String?): String? =
        value?.trim()?.takeIf { it.isNotEmpty() }?.take(200)

    private fun notice(notice: RuntimeNotice?): String? = when (notice) {
        null -> null
        is RuntimeNotice.ToolFailure -> text(listOfNotNull(notice.subject, notice.detail).joinToString(": "))
        is RuntimeNotice.Exhausted -> notice(notice.lastFailure) ?: "the recovery budget was spent"
        RuntimeNotice.UserAction -> "Android is waiting for the user"
        RuntimeNotice.Authentication -> "a connected account needs a sign-in"
        RuntimeNotice.Unavailable -> "a remote service answered with a temporary error"
        RuntimeNotice.Permission -> "Android refused the step for a missing permission"
        RuntimeNotice.Capability -> "this device does not have what the step needs"
        else -> null
    }
}
