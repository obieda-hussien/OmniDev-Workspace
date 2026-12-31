package com.omnidev.workspace.domain.engine

/**
 * The separate things one request asks for, when the request says so itself.
 *
 * A chat turn used to become one step whatever it asked: "Complete the objective: ...". That is
 * right for one request and wrong for a list, where the run's own plan then had nothing to say
 * about the parts it was working through.
 *
 * Only an explicit enumeration counts - numbered lines, or the request naming its own order. "and"
 * is not an enumeration: "open YouTube and search for a video" is one thing done with two calls,
 * and splitting it would invent steps the person never asked for. Anything this cannot read with
 * certainty returns nothing, and the caller keeps its single generic step.
 */
object RequestSteps {

    private const val MAX_STEPS = 5
    private const val MIN_STEP_CHARS = 3
    private const val MAX_STEP_CHARS = 200

    /** A list marker at the start of a line: "1.", "2)", "-", "*", or an Arabic-Indic digit. */
    private val MARKED_LINE = Regex("^\\s*(?:\\d{1,2}[.)]|[\\u0660-\\u0669]{1,2}[.)]|[-*\u2022])\\s+(.+)$")

    /** A request that names its own order: the opening marker, and the one that follows it. */
    private val OPENS = listOf(
        Regex("(?i)^\\s*first\\b[,:]?\\s*"),
        Regex("^\\s*\u0623\u0648\u0644\u0627\u064B?\\s*[,:]?\\s*")
    )
    private val CONTINUES = listOf(
        Regex("(?i)\\bthen\\b\\s*"),
        // Its own word only: the letters inside a longer word are not a continuation marker.
        Regex("(?<!\\p{L})\\u062B\\u0645(?!\\p{L})\\s*")
    )

    fun of(request: String): List<String> {
        val text = request.trim()
        if (text.isEmpty()) return emptyList()
        val parts = numbered(text).ifEmpty { ordered(text) }
            .map { it.trim().trimEnd('.', '!', '\u060C', ',') }
        // All or nothing: a list where one part could not be read is not a list this can promise.
        if (parts.size !in 2..MAX_STEPS) return emptyList()
        if (parts.any { it.length !in MIN_STEP_CHARS..MAX_STEP_CHARS }) return emptyList()
        return parts.distinct().takeIf { it.size == parts.size }.orEmpty()
    }

    /** A list the person wrote: at least two lines, every one carrying its own marker. */
    private fun numbered(text: String): List<String> {
        val lines = text.lines().map(String::trim).filter(String::isNotEmpty)
        if (lines.size < 2) return emptyList()
        val items = lines.mapNotNull { MARKED_LINE.matchEntire(it)?.groupValues?.get(1) }
        // A numbered line followed by prose is a paragraph, not a list.
        return if (items.size == lines.size) items else emptyList()
    }

    /** One sentence that names its own order: "first X, then Y, then Z". */
    private fun ordered(text: String): List<String> {
        if (text.contains('\n')) return emptyList()
        val opens = OPENS.firstNotNullOfOrNull { it.find(text) } ?: return emptyList()
        val rest = text.substring(opens.range.last + 1)
        // Every continuation marker starts a part: a chain of three must become three steps, not two
        // with the third buried in the second.
        val breaks = CONTINUES.flatMap { marker -> marker.findAll(rest).toList() }
            .sortedBy { it.range.first }
            .filterIndexed { index, match -> index == 0 || match.range.first > 0 }
        if (breaks.isEmpty()) return emptyList()
        val parts = ArrayList<String>()
        var start = 0
        breaks.forEach { match ->
            parts += rest.substring(start, match.range.first)
            start = match.range.last + 1
        }
        parts += rest.substring(start)
        return parts
    }
}
