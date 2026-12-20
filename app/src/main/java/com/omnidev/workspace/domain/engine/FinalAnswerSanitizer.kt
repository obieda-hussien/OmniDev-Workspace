package com.omnidev.workspace.domain.engine

/**
 * Last-line hygiene for text shown to the user: removes tool-call envelopes, run-log lines and
 * unattributed script fragments, and repairs Markdown that would otherwise render badly.
 */
data class FinalAnswerDisplay(
    val content: String,
    val protocolOnly: Boolean,
    val failureReason: String?
)

object FinalAnswerSanitizer {
    /** Pure final-answer gate shared by persistence and UI; protocol-only output is a failed run. */
    fun prepare(text: String, sources: Sequence<String>): FinalAnswerDisplay {
        val cleaned = clean(text, sources)
        val protocolOnly = text.isNotBlank() && cleaned.isBlank()
        return FinalAnswerDisplay(
            content = cleaned,
            protocolOnly = protocolOnly,
            failureReason = if (protocolOnly) "Tool output was malformed; no action or reply was produced." else null
        )
    }


    private val logLine = Regex("(?m)^\\s*\\[\\+\\d+ms]\\s+(?:THINK|PHASE|TOKENS|RUN|OK|ERR|DEEP).*$\\n?")
    private val fencedEnvelope = Regex("(?s)```[a-zA-Z]*\\s*\\{\\s*\"(?:omni_tool_call|omni_call|omnitool/call|tool_call)\".*?```\\s*")
    private val submittedCallsHeader = Regex("(?im)^[ \\t]*Submitted calls:[ \\t]*(?:\\r?\\n|$)")
    private val tagStart = Regex("""(?i)(\x60\x60\x60[a-z]*\s*)?<omni_tool_call\b[^>]*(?:>|\z)""")
    private val tagEnd = Regex("""(?i)</omni_tool_call\s*>""")
    private val fenceEnd = Regex("""\s*\x60\x60\x60\s*""")
    private val foreignScripts = Regex("[\\u0590-\\u05FF\\u0E00-\\u0E7F\\u3400-\\u4DBF\\u4E00-\\u9FFF\\uF900-\\uFAFF]+")
    private val manyBlankLines = Regex("\\n{3,}")
    private val fenceOpenGlued = Regex("(?m)([^\\n])\\n(```[a-zA-Z]*\\n)")

    /** The opening of an object shaped like a tool call: a name/tool key with an argument payload. */
    private val TOOL_CALL_OBJECT = Regex(
        """\{\s*"(?:omni_tool_call|omni_call|omnitool/call|tool_call)"\s*:""" +
            """|\{\s*"(?:name|tool|tool_name|function)"\s*:\s*"[A-Za-z0-9_.:-]{1,80}"\s*,\s*"(?:arguments|parameters|args|input)"\s*:"""
    )

    private val protectedText = Regex(
        """(?ms)```.*?(?:```|\z)|^[ \t]*>[^\r\n]*|(`+)[^\r\n]*?\1|\x22[^\x22\r\n]*\x22|\u201c[^\u201d]*\u201d|\u2018[^\u2019]*\u2019|\u00ab[^\u00bb]*\u00bb|(?<![\p{L}\p{N}])'[^'\r\n]*'(?![\p{L}\p{N}])"""
    )

    /** Fast terminal-path check; true only when removing protocol/log artifacts leaves no prose. */
    internal fun containsOnlyProtocolArtifacts(text: String): Boolean {
        if (text.isBlank()) return false
        var remaining = stripTaggedEnvelopes(text.replace(fencedEnvelope, ""))
        remaining = remaining.replace(submittedCallsHeader, "\u0000")
        remaining = stripToolCallObjects(remaining)
        remaining = remaining.replace(logLine, "")
        return remaining.isBlank()
    }

    fun clean(text: String, sources: Sequence<String> = emptySequence()): String {
        if (text.isBlank()) return text
        var out = stripTaggedEnvelopes(text.replace(fencedEnvelope, ""))
        out = out.replace(submittedCallsHeader, "\u0000")
        out = stripToolCallObjects(out)
        out = out.replace(logLine, "")
        val protectedRanges = protectedText.findAll(out).iterator()
        var protectedRange = if (protectedRanges.hasNext()) protectedRanges.next().range else null
        val unsupported = foreignScripts.findAll(out).map { it.value }.toMutableSet()
        for (source in sources.takeWhile { unsupported.isNotEmpty() }) {
            unsupported.removeAll { it in source }
        }
        out = foreignScripts.replace(out) { fragment ->
            while (protectedRange?.let { it.last < fragment.range.first } == true) {
                protectedRange = if (protectedRanges.hasNext()) protectedRanges.next().range else null
            }
            if (fragment.value !in unsupported || protectedRange?.contains(fragment.range.first) == true) {
                fragment.value
            } else {
                ""
            }
        }
        out = out.replace(fenceOpenGlued) { "${it.groupValues[1]}\n\n${it.groupValues[2]}" }
        if (Regex("```").findAll(out).count() % 2 == 1) out = out.trimEnd() + "\n```"
        return out.replace(manyBlankLines, "\n\n").trim()
    }

    /**
     * Drops a tool call the model wrote out as JSON instead of using the function-calling channel.
     * Such a call is an instruction to the runtime, never an answer, and printing it tells the user
     * nothing about what happened.
     */
    internal fun stripToolCallObjects(text: String): String {
        val out = StringBuilder()
        var index = 0
        while (index < text.length) {
            val start = TOOL_CALL_OBJECT.find(text, index)?.range?.first
            if (start == null) {
                out.append(text, index, text.length)
                break
            }
            out.append(text, index, start)
            val end = balancedObjectEnd(text, start)
            if (end == null) {
                // An unterminated object is a truncated call: nothing after it can be trusted as prose.
                break
            }
            index = end + 1
            // Mark the removed span so only whitespace it leaves behind is normalized.
            out.append('\u0000')
        }
        // A line that holds only a brace is left alone: it may be the end of a code example the
        // user asked for. The balanced scan above already removed the call object itself.
        return normalizeRemovedArtifactWhitespace(out.toString())
    }

    /** Collapse whitespace belonging to removed protocol fragments, not authored paragraphs. */
    private fun normalizeRemovedArtifactWhitespace(text: String): String {
        val boundary = Regex("([ \\t]*(?:\\r?\\n[ \\t]*)*)\\u0000(?:[ \\t]*(?:\\r?\\n[ \\t]*)*\\u0000)*([ \\t]*(?:\\r?\\n[ \\t]*)*)")
        return boundary.replace(text) { match ->
            val beforeBreaks = Regex("\\r?\\n").findAll(match.groupValues[1]).count()
            val afterBreaks = Regex("\\r?\\n").findAll(match.groupValues[2]).count()
            if (beforeBreaks >= 2 || afterBreaks >= 2) "\\n\\n" else " "
        }.replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("""\\n{3,}"""), "\\n\\n")
            .trim()
    }

    /** End index of the JSON object starting at [start], or null when it never closes. */
    private fun balancedObjectEnd(text: String, start: Int): Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for (index in start until text.length) {
            val char = text[index]
            when {
                escaped -> escaped = false
                char == '\\' && inString -> escaped = true
                char == '"' -> inString = !inString
                inString -> Unit
                char == '{' -> depth++
                char == '}' -> {
                    depth--
                    if (depth == 0) return index
                }
            }
        }
        return null
    }

    private fun stripTaggedEnvelopes(text: String): String {
        var start = tagStart.find(text) ?: return text.replace(tagEnd, "")
        return buildString {
            var cursor = 0
            while (true) {
                append(text.substring(cursor, start.range.first).replace(tagEnd, ""))
                val fenced = start.groups[1] != null
                var inString = false
                var escaped = false
                cursor = text.length
                for (index in start.range.last + 1 until text.length) {
                    val char = text[index]
                    if (inString) {
                        when {
                            escaped -> escaped = false
                            char == '\\' -> escaped = true
                            char == '"' -> inString = false
                        }
                    } else if (char == '"') {
                        inString = true
                    } else if (char == '<') {
                        val end = tagEnd.matchAt(text, index) ?: continue
                        cursor = end.range.last + 1
                        if (fenced) {
                            cursor = fenceEnd.matchAt(text, cursor)?.let { it.range.last + 1 } ?: cursor
                        }
                        break
                    } else if (fenced && char == '`') {
                        val end = fenceEnd.matchAt(text, index) ?: continue
                        cursor = end.range.last + 1
                        break
                    }
                }
                start = tagStart.find(text, cursor) ?: break
            }
            append(text.substring(cursor).replace(tagEnd, ""))
        }
    }

    /** Removes `{"omni_tool_call": ...}` objects by brace matching (strings and escapes respected). */
    private fun stripBareEnvelopes(text: String): String {
        val key = Regex("\\{\\s*\"(?:omni_tool_call|omni_call|omnitool/call|tool_call)\"")
        var out = text
        while (true) {
            val start = key.find(out)?.range?.first ?: return out
            var depth = 0
            var inString = false
            var escaped = false
            var end = -1
            for (i in start until out.length) {
                val c = out[i]
                if (inString) {
                    if (escaped) escaped = false else if (c == '\\') escaped = true else if (c == '"') inString = false
                } else when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> { depth--; if (depth == 0) { end = i; break } }
                }
            }
            out = if (end < 0) out.substring(0, start) else out.removeRange(start, end + 1)
        }
    }
}
