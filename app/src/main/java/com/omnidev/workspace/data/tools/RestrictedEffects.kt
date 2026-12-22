package com.omnidev.workspace.data.tools

import java.io.File

/** Authority is for one operation on one resolved value, never a display preview. */
@ConsistentCopyVisibility
internal data class DeleteFileEffect private constructor(val path: String) {
    companion object {
        fun named(path: String): DeleteFileEffect? {
            if (path.length !in 2..1024 || !path.startsWith('/') || path.any(Char::isISOControl)) return null
            if (path.drop(1).split('/').any { it.isEmpty() || it == "." || it == ".." }) return null
            return DeleteFileEffect(path)
        }

        /** No relative aliases, intermediate symlinks, or change of identity during resolution. */
        fun forDispatch(requestedPath: String, file: File): DeleteFileEffect? {
            val effect = named(requestedPath) ?: return null
            return effect.takeIf { requestedPath == file.path && file.canonicalPath == requestedPath }
        }
    }
}

/**
 * Checked before either flavor enters the tool backend. The only effect route enabled here is
 * single-file deletion, whose resolved target is authorized again at the filesystem call site.
 * Composite, remote, privileged, and future tool names are not implicitly read-only.
 */
internal object RestrictedEffects {
    fun isReviewedRead(name: String): Boolean = when (name) {
        "compress_context" -> true // In-memory context request; no external effect.
        "read_file_lines" -> true // Scoped file read; no privileged mode for restricted runs.
        else -> false
    }

    fun mayResolveDelete(name: String, arguments: Map<String, String>): Boolean =
        name == "delete_file" && arguments["filePath"]?.let { DeleteFileEffect.named(it) } != null

    fun atDelete(
        effect: DeleteFileEffect,
        authorize: (DeleteFileEffect) -> ToolExecutionResult?,
        dispatch: () -> ToolExecutionResult,
    ): ToolExecutionResult = authorize(effect) ?: dispatch()
}
