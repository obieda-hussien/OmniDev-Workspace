package com.omnidev.workspace.domain.taskstate

import kotlinx.serialization.json.Json

/** Narrow allowlist: stored input hashes alone cannot identify implicit execution targets. */
internal object CrossTaskSideEffectScope {
    fun permits(tool: String, sanitizedInput: String): Boolean {
        // Only unresolved sends with an explicit destination extend across tasks.
        // Successful sends remain task-scoped until repeat-intent policy is defined.
        if (tool == "telegram_bot" || tool == "discord_bot") {
            val send = runCatching { Json.decodeFromString<Map<String, String>>(sanitizedInput) }.getOrNull() ?: return false
            val destination = send[if (tool == "telegram_bot") "chat_id" else "channel_id"]
            return send["action"] == "send_message" && !destination.isNullOrBlank() &&
                destination != "[REDACTED]" && !send["message"].isNullOrBlank()
        }
        // Browser actions and implicit file targets remain task-scoped.
        if (tool != "patch_file_content") return false
        val args = runCatching { Json.decodeFromString<Map<String, String>>(sanitizedInput) }.getOrNull() ?: return false
        if (args.keys != setOf("filePath", "searchSnippet", "replaceSnippet") || args.getValue("searchSnippet").isEmpty()) return false
        val path = args.getValue("filePath")
        return path.startsWith("/") && path.drop(1).split('/').all { segment ->
            segment.isNotEmpty() && segment != "." && segment != ".." &&
                segment.none { it.isISOControl() || it == '\\' || it == '[' || it == ']' }
        }
    }
}
