package com.omnidev.workspace.data.tools

/**
 * What one search produced, and what its provider wave cost to find out.
 *
 * The distinction matters: a search that reached its providers and matched nothing is an empty
 * observation, while a search that reached none of them proved nothing at all. Reporting the second
 * as "nothing found" would be a reason that is not true, and it would hide a failure the runtime can
 * retry.
 */
internal data class SearchOutcome(
    val hits: List<WebSearchHit>,
    val providersAsked: Int,
    val providersFailed: Int,
) {
    /** True when nothing came back because every provider that was asked failed or timed out. */
    val allProvidersFailed: Boolean
        get() = providersAsked > 0 && providersFailed == providersAsked

    /** True when the search completed and matched nothing. */
    val matchedNothing: Boolean
        get() = hits.isEmpty() && !allProvidersFailed
}
