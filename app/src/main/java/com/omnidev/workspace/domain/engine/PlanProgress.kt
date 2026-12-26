package com.omnidev.workspace.domain.engine

/**
 * Whether a planned run is moving.
 *
 * The failure this exists for: a task with a one-step plan answers with a promise ("I'll open YouTube
 * and search for it") instead of a tool call, the finish gate rejects the promise, and the next turn
 * writes the same promise again. Every guard the runtime had counted something else - repeated tool
 * calls, recoveries, tokens per step - and none of them counted the only thing that was true: the plan
 * had one step, it was still open, and nothing had moved it.
 *
 * The rule reads the plan, not a counter of turns: a turn that leaves the same step open is a turn
 * that did not progress, and [limit] of them in a row ends the run. A run that is slow but moving
 * never trips it, because every tool call and every step transition resets the count.
 */
internal class PlanProgress(private val limit: Int = DEFAULT_LIMIT) {
    private var openStep: String? = null
    private var stalledTurns = 0

    /** True when this turn left the plan exactly where the previous one did, [limit] times running. */
    fun onTurn(stepNow: String?): Boolean {
        if (stepNow == null) {
            // No open step: either there is no plan or the last step is done. Nothing to be stalled on.
            openStep = null
            stalledTurns = 0
            return false
        }
        if (stepNow == openStep) stalledTurns++ else {
            openStep = stepNow
            stalledTurns = 1
        }
        return stalledTurns >= limit
    }

    /** A tool ran, so the run did something observable; whatever it did next starts from zero. */
    fun onToolCall() {
        openStep = null
        stalledTurns = 0
    }

    /** The step the run stopped on, for the sentence that ends it. */
    fun step(): String? = openStep

    companion object {
        /** Two turns: one could be the model re-reading its rejection, two is a pattern. */
        const val DEFAULT_LIMIT = 2
    }
}
