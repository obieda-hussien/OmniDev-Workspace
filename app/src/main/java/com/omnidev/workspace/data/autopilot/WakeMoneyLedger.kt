package com.omnidev.workspace.data.autopilot

import android.content.Context

/**
 * Writes a money step into the run the owner reads. It never blocks the call: the decision that a
 * wake may pay on its own is his, and this is only the record of it. The tool's own verdict decides
 * whether the line claims a charge, so a refused or failed step is never reported as spent.
 */
internal object WakeMoneyLedger {
    fun note(
        context: Context,
        token: String,
        toolName: String,
        arguments: Map<String, String>,
        isError: Boolean,
        classification: String?,
    ) {
        val line = WakeMoneyPolicy.describe(toolName, arguments, isError, classification) ?: return
        AutopilotRunHistory.note(context, token, line)
    }
}
