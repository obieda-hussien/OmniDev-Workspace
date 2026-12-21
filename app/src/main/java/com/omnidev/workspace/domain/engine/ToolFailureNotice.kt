package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.data.tools.ToolExecutionSemantics

/**
 * What the user reads when a tool failed and no prose was produced.
 *
 * A failed tool is reported as a plain sentence about what failed and what can be done next. The
 * tool's own output, its arguments and any JSON envelope stay out of the chat: they are diagnostics,
 * not an answer.
 */
object ToolFailureNotice {

    private val TRANSIENT = setOf(
        "TOOL_TRANSIENT_FAILURE",
        "TOOL_TRANSPORT_FAILURE",
        "NETWORK_ERROR",
        "TIMEOUT",
        "SHIZUKU_CONNECTION_TIMEOUT",
        "TERMUX_RESULT_TIMEOUT",
    )

    /** Actions that a tool id glues to an app name, as in `searchyoutube`. */
    private val ACTIONS = setOf("search", "find", "lookup", "get", "fetch", "open", "play", "watch", "list", "read")

    private val APPS = listOf(
        "youtube", "google", "instagram", "whatsapp", "telegram", "tiktok", "twitter", "facebook",
        "spotify", "gmail", "maps", "drive", "browser",
    )

    /** App names a person writes with their own capitalisation. */
    private val DISPLAY_NAMES = mapOf(
        "youtube" to "YouTube",
        "whatsapp" to "WhatsApp",
        "tiktok" to "TikTok",
        "gmail" to "Gmail",
    )

    /** True when the failure is one a retry can clear: the call did not take effect. */
    fun isTransient(classification: String?): Boolean {
        if (classification == null) return false
        return classification.uppercase() in TRANSIENT
    }

    /**
     * A short human detail for the failure sentence: an HTTP status or a classification word, never
     * a payload. Null when the output carries nothing a person needs.
     */
    fun detail(output: String): String? {
        Regex("""\b(?:HTTP|status|code)[ /:=]*([45]\d{2})\b""", RegexOption.IGNORE_CASE)
            .find(output)?.groupValues?.getOrNull(1)?.let { return "HTTP $it" }
        val cls = Regex("""class=([A-Z_]{3,40})""").find(output)?.groupValues?.getOrNull(1)
            ?: return null
        if (cls == ToolExecutionSemantics.TRANSIENT_CLASSIFICATION) return null
        val words = cls.replace('_', ' ').lowercase()
        return words.replaceFirstChar { it.uppercase() }
    }

    /**
     * A short, human name for what failed: the action when there is a readable one, otherwise the
     * tool id. `social_media_video` with `action=search_youtube` reads as "search YouTube", because
     * that is what the user asked for and what could not be reached.
     */
    fun subject(toolName: String, action: String? = null): String {
        actionSubject(action)?.let { return it }
        val raw = toolName.substringAfterLast('.').substringAfterLast(':').ifBlank { toolName }
        val spaced = raw
            .replace('_', ' ')
            .replace(Regex("([a-z])([A-Z])"), "$1 $2")
            .trim()
        val lower = spaced.lowercase()
        // `searchyoutube` reads as two words only when the prefix is a known action.
        APPS.forEach { app ->
            if (lower.endsWith(app)) {
                val head = spaced.dropLast(app.length)
                if (head.lowercase() in ACTIONS) return "$head $app"
            }
        }
        return spaced.ifBlank { "the tool" }
    }

    /** `search_youtube` reads as "search YouTube"; anything else is not a readable subject. */
    private fun actionSubject(action: String?): String? {
        val raw = action?.trim()?.lowercase()?.takeIf { it.isNotEmpty() } ?: return null
        val verb = raw.substringBefore('_', raw)
        val target = raw.substringAfter('_', "")
        if (verb !in ACTIONS || target !in APPS) return null
        return "$verb ${DISPLAY_NAMES[target] ?: target.replaceFirstChar { it.uppercase() }}"
    }

    /**
     * @param toolName the tool that failed, in its provider form.
     * @param classification the semantic class recorded for the failure, when there is one.
     * @param detail a short human detail (an HTTP status, a reason), never a raw payload.
     * @param action the action the failed call asked for, when it has one, so the sentence names
     *   what the user actually asked for rather than the tool that was carrying it.
     */
    fun sentence(
        toolName: String,
        classification: String?,
        detail: String? = null,
        language: ConversationLanguage = ConversationLanguage.ENGLISH,
        action: String? = null,
    ): String = RuntimeCopy.text(
        RuntimeNotice.ToolFailure(
            subject = subject(toolName, action),
            detail = detail?.trim()?.take(120)?.takeIf { it.isNotEmpty() },
            transient = isTransient(classification),
        ),
        language,
    )

    /**
     * The English sentence, used when no resource provider is installed (JVM tests, early startup).
     * The app itself reads its sentences from resources, so a conversation in Arabic gets Arabic.
     */
    fun english(subject: String, transient: Boolean, detail: String?): String {
        val note = detail?.trim()?.take(120)?.takeIf { it.isNotEmpty() }
        return if (transient) {
            buildString {
                append("I couldn't reach $subject")
                if (note != null) append(" ($note)") else append(" (the service kept returning a temporary error)")
                append(" after retrying. Nothing was opened or changed. ")
                append("Try again in a moment, or tell me to search the web instead.")
            }
        } else {
            buildString {
                append("I couldn't finish that: $subject failed")
                if (note != null) append(" ($note)") else append(" and returned an error")
                append(". Nothing was opened or changed. ")
                append("Tell me how you'd like to continue, or I can try a different way.")
            }
        }
    }
}
