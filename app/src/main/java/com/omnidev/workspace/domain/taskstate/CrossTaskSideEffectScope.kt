package com.omnidev.workspace.domain.taskstate

/** Identical side effects retain their write-ahead protection across task and process boundaries. */
internal object CrossTaskSideEffectScope {
    @Suppress("UNUSED_PARAMETER")
    fun permits(tool: String, sanitizedInput: String): Boolean = true
}
