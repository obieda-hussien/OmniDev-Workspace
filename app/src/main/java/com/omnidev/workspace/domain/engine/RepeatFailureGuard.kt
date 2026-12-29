package com.omnidev.workspace.domain.engine

/**
 * The same call failing the same way twice is not a second attempt.
 *
 * A run that repeated one failing call used to buy a fresh replan every turn - a new invocation id made
 * every failure look like new information - and spent its whole request ceiling two requests at a time.
 * A changed route is a different identity and gets its own chance: only an identical call, failing
 * identically, counts as the repeat.
 */
internal class RepeatFailureGuard(private val limit: Int = 2) {
    private var signature: String? = null
    private var repeats = 0

    /**
     * Records this turn's failure, or [null] when the turn failed nothing or failed temporarily, and
     * reports whether this is the [limit]th identical failure in a row.
     */
    fun observe(failure: String?): Boolean {
        if (failure == null) {
            signature = null
            repeats = 0
            return false
        }
        if (failure == signature) repeats++ else {
            signature = failure
            repeats = 1
        }
        return repeats >= limit
    }
}
