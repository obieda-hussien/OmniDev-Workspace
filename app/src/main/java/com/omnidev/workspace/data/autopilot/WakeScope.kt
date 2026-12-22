package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.tools.DeleteFileEffect

/** A wake's authority comes from a complete owner-written directive, not a bag of words. */
internal class WakeScope private constructor(val task: String, val delete: DeleteFileEffect?) {
    val isUnreadable: Boolean get() = delete == null

    fun allows(effect: DeleteFileEffect): Boolean = delete == effect

    companion object {
        // Deliberately do not infer a target from another clause, a recipient display name,
        // a body, or model-written text. Other effects need their own typed backend first.
        private val deleteDirective = Regex(
            "(?:delete(?: file)?|احذف|امسح) (?:\"(/[^\"\\r\\n]+)\"|(/[\\p{L}\\p{N}_./-]+))",
            RegexOption.IGNORE_CASE,
        )

        private val startsDelete = Regex("^(?:delete|احذف|امسح)(?:\\s|$)", RegexOption.IGNORE_CASE)

        fun requestsFileDeletion(task: String): Boolean = startsDelete.containsMatchIn(task.trimStart())

        fun of(task: String): WakeScope {
            val parsed = deleteDirective.matchEntire(task.trim()) ?: return WakeScope(task, null)
            val path = parsed.groupValues[1].ifEmpty { parsed.groupValues[2] }
            return WakeScope(task, DeleteFileEffect.named(path))
        }

        /** Don't let a queued wake inherit a different task, or retain scope after unarming. */
        fun forRun(currentArmedTask: String?, originText: String): WakeScope {
            val armed = currentArmedTask?.trim()?.takeIf(String::isNotEmpty) ?: return WakeScope("", null)
            val marker = "\n\nEvent: "
            return if (marker in originText && originText.substringBefore(marker) == armed) of(armed)
            else WakeScope(armed, null)
        }
    }
}
