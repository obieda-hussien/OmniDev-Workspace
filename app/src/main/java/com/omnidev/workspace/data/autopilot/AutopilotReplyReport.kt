package com.omnidev.workspace.data.autopilot

/**
 * What the wake history says about the reply, and whether the reply consumed the notification.
 *
 * A reply that never went out used to be indistinguishable from one that did: the sender returned an
 * outcome, the runtime threw it away and answered `true` regardless, so the panel read "Finished" for a
 * wake whose reply never left the phone. The verdict now leads the detail when the reply was refused,
 * because the store keeps only the first 180 characters and the run's own line would otherwise push it
 * out of sight.
 *
 * Only the run's own line and the verdict are stored, never the reply body: the history is a record of
 * what happened, not of what was said.
 */
internal object AutopilotReplyReport {
    fun reason(outcome: AutopilotReplySender.Outcome): String = when (outcome) {
        AutopilotReplySender.Outcome.Sent ->
            "Sent reply: current armed task allowed this exact conversation and outgoing text."
        AutopilotReplySender.Outcome.NotAllowed ->
            "Refused reply: the current armed task does not authorize this exact reply."
        AutopilotReplySender.Outcome.NoLiveNotification ->
            "Refused reply: no single live notification for the watched conversation."
        AutopilotReplySender.Outcome.NoReplyAction ->
            "Refused reply: no single supported reply action on the live notification."
    }

    /** The history detail: the run's own line, with the verdict in front when the reply did not go out. */
    fun detail(outcome: AutopilotReplySender.Outcome, runLine: String): String {
        val line = runLine.lineSequence().firstOrNull()?.trim().orEmpty()
        val reason = reason(outcome)
        return if (outcome == AutopilotReplySender.Outcome.Sent) {
            listOf(line, reason).filter { it.isNotEmpty() }.joinToString(" • ")
        } else {
            listOf(reason, line).filter { it.isNotEmpty() }.joinToString(" • ")
        }
    }

    /**
     * Whether this run had a notification to answer at all. Deliberately not [AutopilotReplySender.Outcome.Sent]:
     * a refused reply still mapped the run to a conversation, and whether that should keep a watch armed is a
     * product decision this change does not take. What it does take is the history line, which now says so.
     */
    fun mapped(outcome: AutopilotReplySender.Outcome?): Boolean = outcome != null
}
