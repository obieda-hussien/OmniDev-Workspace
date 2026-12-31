package com.omnidev.workspace.ui.chat

/** Keeps one authoritative status label for the current agent iteration. */
internal class AgentStatusReducer {
    var currentLabel: String? = null
        private set

    /** The iteration the run is on, 0 before the model's first turn. Rendered as a step number
     *  only when it is past the first: "iteration 1" on a single-step run says nothing. */
    var currentStep: Int = 0
        private set

    fun reset() { currentLabel = null; currentStep = 0 }

    fun onThinking(iteration: Int): String = "Thinking".also { currentLabel = it; currentStep = iteration }

    fun onPhase(phase: String, detail: String? = null): String? {
        if (detail?.startsWith("Tool surface loaded:") == true && currentLabel == "Thinking") return null
        return "Phase: $phase".also { currentLabel = it }
    }
}
