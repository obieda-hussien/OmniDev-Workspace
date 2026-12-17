package com.omnidev.workspace.domain.engine

/**
 * The text the user reads when a run stopped before it finished.
 *
 * It is prose: what happened, what was kept, and what the user can do next. Runtime steps, token
 * counts, tool-surface names, capability lists and instructions addressed to the model stay in the
 * console log, which is a development surface.
 */
object InterruptionCheckpoint {

    fun render(reason: String?, draft: String?): String {
        val headline = RuntimeCopy.interruption(reason)
        val kept = AgentDraftPolicy.checkpointDraft(draft?.trim().orEmpty()).trim()
        if (kept.isEmpty()) return headline
        return buildString {
            append(headline)
            append("\n\n")
            append("What I had written before I stopped:")
            append("\n\n")
            append(kept)
        }
    }
}
