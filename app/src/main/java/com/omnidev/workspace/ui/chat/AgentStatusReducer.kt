package com.omnidev.workspace.ui.chat

/** Keeps one authoritative status label for the current agent iteration. */
internal class AgentStatusReducer {
    var currentLabel: String? = null
        private set

    fun reset() { currentLabel = null }

    fun onThinking(iteration: Int): String = "Thinking · iteration $iteration".also { currentLabel = it }

    fun onPhase(phase: String, detail: String? = null): String? {
        if (detail?.startsWith("Tool surface loaded:") == true && currentLabel?.startsWith("Thinking · iteration ") == true) return null
        return "Phase: $phase".also { currentLabel = it }
    }
}
