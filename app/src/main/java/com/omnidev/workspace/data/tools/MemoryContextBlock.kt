package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet

/** Ceiling for the memory block injected into a prompt, in characters. */
internal const val MAX_MEMORY_CONTEXT_CHARS = 4_000

/**
 * The auto-injected memory block, bounded so a large memory store cannot crowd out the
 * conversation. Items arrive newest first, so the budget drops the oldest ones and says how many
 * were left out; the model can still reach them with search_knowledge.
 *
 * Returns null when there is nothing to inject.
 */
internal fun memoryContextBlock(
    projectRules: List<KnowledgeSnippet>,
    userPreferences: List<KnowledgeSnippet>,
    architectureNotes: List<KnowledgeSnippet>,
    maxChars: Int = MAX_MEMORY_CONTEXT_CHARS
): String? {
    if (projectRules.isEmpty() && userPreferences.isEmpty() && architectureNotes.isEmpty()) return null
    val sections = listOf(
        "Project Rules:" to projectRules,
        "User Preferences:" to userPreferences,
        "Architecture Notes:" to architectureNotes
    )
    val lines = ArrayList<String>(projectRules.size + userPreferences.size + architectureNotes.size + 8)
    lines += "\n--- 🧠 OMNI MEMORY (Auto-Injected) ---"
    var dropped = 0
    for ((title, snippets) in sections) {
        if (snippets.isEmpty()) continue
        lines += "\n$title"
        for (snippet in snippets) {
            val line = memorySourceSuffix(snippet.sourceType, snippet.sourceRef)
                .let { suffix -> "• [${snippet.id}] ${snippet.content}$suffix" }
            if (lines.sumOf { it.length + 1 } + line.length + 1 > maxChars) {
                dropped += 1
                continue
            }
            lines += line
        }
    }
    lines += "\n(Use search_knowledge for hybrid retrieval of older or task-specific memories. " +
        "When a memory shows where it came from, say so.)"
    if (dropped > 0) {
        lines += "($dropped more saved memories are not shown here; use search_knowledge to look them up.)"
    }
    lines += "--- END OMNI MEMORY ---"
    return lines.joinToString("\n")
}
