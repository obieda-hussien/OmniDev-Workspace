package com.omnidev.workspace.data.autopilot

import android.content.Context

/**
 * Writes a money step into the run the owner reads. It never blocks the call: the decision that a
 * wake may pay on its own is his, and this is only the record of it.
 */
internal object WakeMoneyLedger {
    fun note(context: Context, token: String, toolName: String, arguments: Map<String, String>) {
        val line = WakeMoneyPolicy.describe(toolName, arguments) ?: return
        AutopilotRunHistory.note(context, token, line)
    }
}
