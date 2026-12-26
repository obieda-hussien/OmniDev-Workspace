package com.omnidev.workspace.domain.engine

/**
 * How a run ended, as a type instead of a string built at each call site.
 *
 * It is resolved once, at the run boundary, and then only read. Every writer that used to decide the
 * label for itself - the final answer, the error path, a team run, a cancellation - proposes an outcome;
 * the first one resolved for that run stands, and a later writer cannot flip it. Before this, a run that
 * had completed could be recorded as stopped because a cleanup path ran afterwards and wrote its own
 * label, and the conversation kept the wrong one.
 */
data class RunOutcome(val kind: Kind, val detail: String? = null) {
    /**
     * [label] is the stored session status, unchanged from what the app already wrote. [rank] orders the
     * endings when two writers disagree: a generic interruption never replaces a specific one, and the
     * person's own stop outranks everything.
     */
    enum class Kind(val label: String, val rank: Int) {
        /**
         * The stream ended without a final answer, so the chat path records a normal finish. It is the
         * weakest claim here: it must never outrank an ending the runtime actually decided, which is why
         * it ranks below an interruption.
         */
        UNCONFIRMED_COMPLETED(RunEnding.COMPLETED, 0),
        INTERRUPTED(RunEnding.INTERRUPTED, 1),
        /**
         * The ceiling is a decided ending, so it outranks the generic interruption a cleanup path
         * writes; a failure the runtime can name is more specific still, and a verified completion
         * means the ceiling did not stop the run.
         */
        CEILING_REACHED(RunEnding.CEILING_REACHED, 2),
        FAILED(RunEnding.FAILED, 3),
        /** A verified completion is the run's ending; a failure that arrives after it is post-run. */
        COMPLETED(RunEnding.COMPLETED, 4),
        STOPPED_BY_USER(RunEnding.STOPPED_BY_USER, 5)
    }

    val label: String get() = kind.label

    companion object {
        fun completed() = RunOutcome(Kind.COMPLETED)

        /**
         * The chat path's fallback for a run that never emitted a final answer. It says "nothing stopped
         * this", not "the runtime verified it", and it loses to every ending that was actually decided.
         */
        fun assumedCompleted() = RunOutcome(Kind.UNCONFIRMED_COMPLETED)
        fun interrupted(detail: String? = null) = RunOutcome(Kind.INTERRUPTED, detail)
        fun ceilingReached() = RunOutcome(Kind.CEILING_REACHED)
        fun stoppedByUser() = RunOutcome(Kind.STOPPED_BY_USER)

        /** A known cause is a failure the runtime can explain; without one the run was interrupted. */
        fun of(terminal: TerminalOutcome?): RunOutcome =
            if (terminal == null) interrupted() else RunOutcome(Kind.FAILED, terminal.kind.name.lowercase())
    }
}

/**
 * The run boundary. One resolution per run, and the first one wins.
 *
 * Keyed by run, not by session: a new run in the same conversation must be able to record its own
 * outcome even though the previous run in that session already resolved one.
 */
class RunOutcomeLedger(private val keep: Int = 8) {
    private val outcomes = LinkedHashMap<Long, RunOutcome>()
    private var newest = Long.MIN_VALUE

    /**
     * Resolves [proposed] for [runId] and returns the outcome that stands, or null when the run is no
     * longer one this boundary knows about. Callers store what this returns, so a late writer writes the
     * standing label rather than its own.
     *
     * The first resolution decides between equal endings, and a more specific ending replaces a less
     * specific one: an explicit failure or the person's own stop outranks a generic interruption. Without
     * that, which label he sees would depend on whether the final answer or the error event arrived
     * first, and an honestly failed run could read as "stopped by guard/timeout".
     */
    @Synchronized
    fun resolve(runId: Long, proposed: RunOutcome): RunOutcome? {
        val standing = outcomes[runId]
        if (standing != null) {
            val strongest = if (proposed.kind.rank > standing.kind.rank) proposed else standing
            outcomes[runId] = strongest
            return strongest
        }
        // A run older than the newest one seen here has been superseded or evicted. A late write for it
        // must not resurrect a label, or the window would quietly turn this back into last-writer-wins.
        if (runId < newest) return null
        newest = runId
        outcomes[runId] = proposed
        while (outcomes.size > keep) outcomes.remove(outcomes.keys.first())
        return proposed
    }

    @Synchronized
    fun standing(runId: Long): RunOutcome? = outcomes[runId]
}
