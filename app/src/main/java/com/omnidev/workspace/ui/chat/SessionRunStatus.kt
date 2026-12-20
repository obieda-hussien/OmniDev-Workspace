package com.omnidev.workspace.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.omnidev.workspace.R
import com.omnidev.workspace.domain.engine.RunEnding

/**
 * How a past run ended, shown beside the conversation title instead of inside it.
 *
 * The status used to be a " • Status: …" suffix on the title, so the title had to carry it and the
 * history search matched it only by accident. It is its own label now: the title stays clean, the
 * label follows the device language, and only states the runtime actually records get one - an
 * unrecognised stored token renders nothing rather than dropping a raw English value into the UI.
 */
internal object SessionRunStatus {

    /** The stored tokens the runtime writes for an ending, each mapped to its label. */
    fun labelRes(status: String): Int? = when (status.trim()) {
        RunEnding.COMPLETED -> R.string.session_run_status_completed
        RunEnding.INTERRUPTED, "Interrupted", RunEnding.STOPPED_BY_USER -> R.string.session_run_status_stopped
        RunEnding.FAILED -> R.string.session_run_status_failed
        else -> null
    }

    /**
     * Whether the stored ending may be shown at all.
     *
     * A run in progress keeps the previous ending in the row, so while the session's own run is
     * running the label is hidden: beside the title it would read as the current state.
     */
    fun show(status: String, runInProgress: Boolean): Boolean = !runInProgress && labelRes(status) != null

    /** The label to render, or null when this session has no ending worth showing. */
    @Composable
    fun label(status: String, runInProgress: Boolean = false): String? =
        labelRes(status)?.takeIf { show(status, runInProgress) }?.let { stringResource(it) }
}
