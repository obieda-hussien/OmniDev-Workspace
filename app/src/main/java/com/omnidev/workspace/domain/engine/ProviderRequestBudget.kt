package com.omnidev.workspace.domain.engine

/**
 * A ceiling on provider requests for one run.
 *
 * It counts requests, not returned turns: a retried turn is two requests, a compacted context is
 * another, a planned task is another, and the critic is another after the answer is finished. That
 * is the quantity a speed ceiling is about, and it is not what [AgentEvent.ModelCall] counts.
 *
 * `null` means no ceiling, which is the default, so nothing in the app changes until a number is
 * chosen deliberately.
 */
class ProviderRequestBudget(private val ceiling: Int?) {
    private var used = 0


    /**
     * Starts the allowance again.
     *
     * The ceiling is a ceiling on one run. A budget that outlives its run is worse than no ceiling at
     * all: after the eighth request of the session, every later run - including a plain question and
     * every resumed segment - is refused before the provider is asked, and ends with a sentence about
     * a limit the person never reached.
     */
    @Synchronized
    fun reset() {
        used = 0
    }

    /** How many provider requests this run has made. */
    @Synchronized
    fun used(): Int = used

    /** The ceiling, or null when there is none. */
    fun ceiling(): Int? = ceiling

    /** True when the next request would be refused. Asking first is what keeps a message honest. */
    @Synchronized
    fun spent(): Boolean = ceiling?.let { used >= it } ?: false

    /**
     * Records one request, or refuses it when the ceiling is already spent. Refusing before the
     * request is made is what makes this a ceiling rather than a report.
     *
     * [phase] is what this request is for. It is passed by the caller rather than stored here: a Team
     * run shares one budget between workers that ask in parallel, and a stored label would be whatever
     * the last worker set.
     */
    /**
     * Refuses the next request when the allowance is spent, without counting it.
     *
     * Pair this with [record]: a request is refused before it is made, and counted only once the
     * provider answered it. A request that never reached the provider produced nothing and must not
     * be charged - a run that spends its allowance on failures ends by telling the person it used
     * requests it never made.
     */
    @Synchronized
    fun checkOrRefuse(phase: String = "the turn") {
        val limit = ceiling ?: return
        if (used >= limit) throw ProviderRequestCeilingReached(limit, used, phase)
    }

    /**
     * Counts a request that reached the provider and came back, or that timed out while it was
     * outstanding. A timed-out call counts: it held the run open and the provider may have worked.
     */
    @Synchronized
    fun record() {
        used += 1
    }

    /** Counts a request as it is made. Kept for a run that shares one budget between workers. */
    @Synchronized
    fun recordOrRefuse(phase: String = "the turn") {
        val limit = ceiling ?: run {
            used += 1
            return
        }
        if (used >= limit) throw ProviderRequestCeilingReached(limit, used, phase)
        used += 1
    }
}

/**
 * The ceiling was reached. It is an [Error], not an [Exception], on purpose: the retry wrapper in
 * the pipeline catches `Exception`, and a refusal it caught would be reported as a failed request
 * and possibly retried. A cap that gets retried is not a cap.
 */
class ProviderRequestCeilingReached(
    val ceiling: Int,
    val used: Int,
    /** What the refused request was for: planning, the turn, context compaction, the critic. */
    val phase: String = "the turn"
) : Error("the run stopped at the model-call ceiling ($used of $ceiling provider requests, $phase)") {
    /** The sentence the run ends with, in the words the ending and the conversation share. */
    fun report(reason: CeilingReason? = null): String = RunEnding.ceilingReport(used, phase, reason)
}
