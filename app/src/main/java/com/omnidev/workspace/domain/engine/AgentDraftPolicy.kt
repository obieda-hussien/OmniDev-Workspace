package com.omnidev.workspace.domain.engine

/** Provider drafts are not tool observations. Never carry protocol payloads into a recovery claim. */
object AgentDraftPolicy {
    fun checkpointDraft(raw: String): String {
        if (raw.contains("\"omni_operation\"") || raw.contains("\"omni_tool_call\""))
            return "Omitted an unexecuted tool proposal. No operation in that draft is completion evidence."
        return SensitiveObservationRedactor.redact(raw).take(4_000)
    }
}

/** Hide JSON/fenced provider drafts until the runtime validates the complete response. Bounded prefix only. */
class AgentDraftStream {
    private var prefix = ""
    private var decided = false
    private var hidden = false

    // No draft bytes have reached the visible response or the tool dispatcher.
    internal val hiddenEnvelope: Boolean get() = decided && hidden

    fun accept(chunk: String): String {
        if (decided) return if (hidden) "" else chunk
        val combined = prefix + chunk
        prefix = combined.take(64)
        val trimmed = combined.trimStart()
        val first = trimmed.firstOrNull() ?: return ""
        val tagged = WholeResponseEnvelope.OPEN_TAG.removeSuffix(">")
        if (tagged.startsWith(trimmed, ignoreCase = true) && trimmed.length < tagged.length) return ""
        hidden = first == '{' || first == '[' || first == '`' || trimmed.startsWith(tagged, ignoreCase = true)
        decided = true
        prefix = ""
        return if (hidden) "" else combined
    }
}
