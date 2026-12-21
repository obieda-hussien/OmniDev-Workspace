package com.omnidev.workspace.domain.engine

/**
 * The text the user reads when a run stopped before it finished.
 *
 * It is prose: what happened, what was kept, and what the user can do next. Runtime steps, token
 * counts, tool-surface names, capability lists and instructions addressed to the model stay in the
 * console log, which is a development surface. Every sentence comes from the resources in the
 * conversation's language, the label above a kept draft included.
 */
object InterruptionCheckpoint {

    fun render(
        reason: String?,
        draft: String?,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
    ): String {
        val headline = RuntimeCopy.interruption(reason, language)
        val kept = AgentDraftPolicy.checkpointDraft(draft?.trim().orEmpty()).trim()
        if (kept.isEmpty()) return headline
        return buildString {
            append(headline)
            append("\n\n")
            append(RuntimeCopy.text(RuntimeNotice.DraftKept, language))
            append("\n\n")
            append(kept)
        }
    }
}
