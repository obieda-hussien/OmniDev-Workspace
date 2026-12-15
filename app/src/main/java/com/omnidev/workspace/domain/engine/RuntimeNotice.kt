package com.omnidev.workspace.domain.engine

/**
 * A runtime event that needs one sentence for the user, kept separate from how it is worded.
 *
 * The runtime decides what happened; the wording lives in the app's translation resources, so a
 * conversation gets its own language without any prose in Kotlin.
 */
sealed class RuntimeNotice {

    /** A tool could not be reached or failed; [subject] is the readable name of what failed. */
    data class ToolFailure(val subject: String, val detail: String?, val transient: Boolean) : RuntimeNotice()

    /** The recovery budget is spent; when a tool failed, its own notice is the better sentence. */
    data class Exhausted(val lastFailure: RuntimeNotice? = null) : RuntimeNotice()

    /** A remote service answered with a temporary error. */
    data object Unavailable : RuntimeNotice()

    /** Android refused the step because a permission is missing. */
    data object Permission : RuntimeNotice()

    /** A capability the step needs is not available on this device. */
    data object Capability : RuntimeNotice()

    /** A mutation may or may not have happened. */
    data object Uncertain : RuntimeNotice()

    /** Anything else that stopped the run. */
    data object Generic : RuntimeNotice()
}
