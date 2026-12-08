package com.omnidev.workspace.domain.taskstate

import kotlinx.serialization.json.Json

/** Narrow allowlist: stored input hashes alone cannot identify implicit execution targets. */
internal object CrossTaskSideEffectScope {
    fun permits(tool: String, sanitizedInput: String): Boolean {
        // Even an explicit tab may have different state in the next task; browser actions stay task-scoped.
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
