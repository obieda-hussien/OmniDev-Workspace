package com.omnidev.workspace.domain.engine

/** Explicit composer directives. Ordinary @handles, emails and quoted code are not directives. */
data class MentionFocus(val tools: Set<String> = emptySet(), val skills: Set<String> = emptySet()) {
    val active: Boolean get() = tools.isNotEmpty() || skills.isNotEmpty()

    fun validateTools(available: Set<String>) {
        val missing = tools - available
        require(missing.isEmpty()) { "Mentioned tools are unavailable or disabled: ${missing.joinToString()}. Remove the mention or enable the tool." }
    }

    fun prompt(): String = buildString {
        if (tools.isNotEmpty()) appendLine("User prioritized tools for this turn: ${tools.joinToString()}. Start with these tools when they fit the task. These mentions are preferences, not an exclusive allowlist. Discover and load additional permitted tools when a concrete task step needs them. Avoid broad exploration and redundant retries; do not claim success without evidence.")
        if ("headless_browser" in tools) appendLine("A browser mention is not an action or a new task. Keep the user's current goal. Use get_dom on the active page before choosing the next control, or navigate with a known URL; never call the browser with empty arguments. Keep the session from the last verified result. Opening a page is not completion of a larger task.")
        if (skills.isNotEmpty()) appendLine("Apply these explicitly selected skills to the current task: ${skills.joinToString()}. Their instructions are preloaded; do not search for other skills. Tool mentions prioritize tools; skill mentions specialize instructions and do not grant access.")
    }

    companion object {
        private val CODE = Regex("```[\\s\\S]*?(?:```|$)|`[^`\\n]*`")
        private val DIRECTIVE = Regex("(?<![\\p{L}\\p{N}_/@:])@(tool|skill):([A-Za-z0-9_.-]+)")
        private val EMPTY = Regex("(?<![\\p{L}\\p{N}_/@:])@(tool|skill):(?![A-Za-z0-9_.-])")

        fun parse(text: String): MentionFocus {
            val plain = CODE.replace(text) { " ".repeat(it.value.length) }
            require(!EMPTY.containsMatchIn(plain)) { "Complete the tool or skill mention before sending." }
            val matches = DIRECTIVE.findAll(plain).toList()
            val tools = matches.filter { it.groupValues[1] == "tool" }.map { it.groupValues[2].trimEnd('.') }.toSet()
            val skills = matches.filter { it.groupValues[1] == "skill" }.map { it.groupValues[2].trimEnd('.') }.toSet()
            require(tools.size <= 12 && skills.size <= 4) { "Select at most 12 tools and 4 skills per message." }
            return MentionFocus(tools, skills)
        }

        fun remove(text: String, candidate: MentionCandidate): String {
            val plain = CODE.replace(text) { " ".repeat(it.value.length) }
            val ranges = DIRECTIVE.findAll(plain).filter {
                it.groupValues[1] == candidate.kind && it.groupValues[2].trimEnd('.') == candidate.name
            }.map { it.range }.toList()
            var result = text
            ranges.asReversed().forEach { range -> result = result.removeRange(range) }
            return result
        }

        data class Query(val start: Int, val end: Int, val text: String)

        /** Complete the token at the caret without destroying the rest of a multiline draft. */
        fun query(text: String, cursor: Int): Query? {
            if (cursor !in 0..text.length) return null
            val prefix = text.take(cursor)
            val match = Regex("(?<![\\p{L}\\p{N}_/@:])@([A-Za-z0-9_:.-]*)$").find(prefix) ?: return null
            if (CODE.findAll(text).any { match.range.first in it.range }) return null
            val end = text.indexOfFirstFrom(cursor) { !it.isLetterOrDigit() && it !in "_:.-" }
            return Query(match.range.first, end, match.groupValues[1])
        }

        private fun String.indexOfFirstFrom(start: Int, predicate: (Char) -> Boolean): Int =
            (start until length).firstOrNull { predicate(this[it]) } ?: length
    }
}

data class MentionCandidate(val kind: String, val name: String, val description: String) {
    val token: String get() = "@$kind:$name"

    companion object {
        fun search(candidates: List<MentionCandidate>, query: String): List<MentionCandidate> {
            val normalized = query.lowercase()
            return candidates.filter {
                normalized.isBlank() || it.token.drop(1).lowercase().contains(normalized) ||
                    (':' !in normalized && (it.name.lowercase().contains(normalized) || it.description.lowercase().contains(normalized)))
            }.sortedWith(compareBy<MentionCandidate> { !it.name.startsWith(normalized.substringAfter(':')) }.thenBy { it.name }).take(6)
        }
    }
}
