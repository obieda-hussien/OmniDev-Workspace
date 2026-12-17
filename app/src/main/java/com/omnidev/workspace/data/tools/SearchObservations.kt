package com.omnidev.workspace.data.tools

/**
 * What a search reports when it ran and matched nothing.
 *
 * An empty result is an observation, not a failure: the providers answered and had nothing to
 * return. Recording it as an error makes the runtime retry the call, retrieve tools again and
 * finally end the run on a reason that is not true.
 *
 * [ToolExecutionSemantics.isEmptyObservation] recognises the prefix, so the evidence ledger records
 * an empty observation rather than verified work.
 */
internal object SearchObservations {

    /** The observation for a search that ran and matched nothing, naming the tool that ran. */
    fun noResults(query: String, tool: String = "web_search"): ToolExecutionResult = ToolExecutionResult(
        "NO_MATCHES: $tool ran the keyless providers for \"$query\" and none of them returned a result. " +
            "That is not proof the topic is absent: try different wording, a narrower phrase, or the other search tool. " +
            "Keyless providers can also be throttling automated traffic right now.",
        isError = false,
        classification = "NO_MATCHES",
    )

    /**
     * The observation for a search that reached none of its providers. This is a failure the runtime
     * may retry, never "nothing found": nothing was searched.
     */
    fun unreachable(query: String, tool: String = "web_search"): ToolExecutionResult = ToolExecutionResult(
        "$tool could not reach any of its keyless providers for \"$query\"; each one failed or timed out, " +
            "so nothing was searched. Retrying in a moment, or using the other search tool, may work.",
        isError = true,
        classification = ToolExecutionSemantics.TRANSIENT_CLASSIFICATION,
        retryable = true,
    )
}
