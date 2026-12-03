package com.omnidev.workspace.data.tools

/** Keep a bounded number of heavyweight renderers while preserving tab metadata. */
internal object BrowserRendererBudget {
    const val MAX_LIVE = 3

    data class Candidate(
        val id: String,
        val lastUsed: Long,
        val active: Boolean,
        val attached: Boolean,
        val loading: Boolean,
        val busy: Boolean
    )

    fun evictionCandidate(live: List<Candidate>): String? =
        live.asSequence().filterNot { it.active || it.attached || it.loading || it.busy }
            .minWithOrNull(compareBy<Candidate> { it.lastUsed }.thenBy { it.id })?.id
}
