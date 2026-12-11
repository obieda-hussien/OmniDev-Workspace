package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet

/** Ceiling for the memory block injected into a prompt, in characters. */
internal const val MAX_MEMORY_CONTEXT_CHARS = 4_000

/**
 * The auto-injected memory block, bounded so a large memory store cannot crowd out the
 * conversation. Items arrive newest first, so the budget drops the oldest ones and says how many
 * were left out; the model can still reach them with search_knowledge.
 *
 * The budget covers the whole block, footer included: the result is never longer than [maxChars].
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
    val body = ArrayList<String>(projectRules.size + userPreferences.size + architectureNotes.size + 8)
    for ((title, snippets) in sections) {
        if (snippets.isEmpty()) continue
        body += "\n$title"
        for (snippet in snippets) {
            body += memorySourceSuffix(snippet.sourceType, snippet.sourceRef)
                .let { suffix -> "\u2022 [${snippet.id}] ${snippet.content}$suffix" }
        }
    }

    var omitted = 0
    var block = renderBlock(body, omitted)
    while (block.length > maxChars && body.isNotEmpty()) {
        val removed = body.removeAt(body.lastIndex)
        if (!removed.startsWith("\n")) omitted += 1
        while (body.isNotEmpty() && body.last().startsWith("\n")) body.removeAt(body.lastIndex)
        block = renderBlock(body, omitted)
    }
    return block
}

private fun renderBlock(body: List<String>, omitted: Int): String = buildString {
    append("\n--- \uD83E\uDDE0 OMNI MEMORY (Auto-Injected) ---\n")
    body.forEach { appendLine(it) }
    appendLine("\n(Use search_knowledge for hybrid retrieval of older or task-specific memories. " +
        "When a memory shows where it came from, say so.)")
    if (omitted > 0) {
        appendLine("($omitted more saved memories are not shown here; use search_knowledge to look them up.)")
    }
    append("--- END OMNI MEMORY ---")
}
