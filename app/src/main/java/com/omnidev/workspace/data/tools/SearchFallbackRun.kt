package com.omnidev.workspace.data.tools

/**
 * One substitution per run.
 *
 * A run gets a single second path for a public search that could not reach its service. Two would
 * mean a failing search could keep re-sending queries to a public provider, and the console would no
 * longer show a single clear record of what left the device in its place.
 */
class SearchFallbackRun {

    private var used = false

    /** True once, for the first failure that asks. Every later ask is refused. */
    fun claim(): Boolean {
        if (used) return false
        used = true
        return true
    }

    /** True when this run has already spent its substitution. */
    val spent: Boolean get() = used
}
