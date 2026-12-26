package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.CompletionReport
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import kotlinx.serialization.Serializable

/**
 * What one run cost, in numbers a person can check: how many model calls it took, how many tokens
 * they carried, how long it ran, and how it ended.
 *
 * The console that used to show this is a debug build only, so a release build had no way to say
 * anything about a run's weight. This travels with the message it produced and is shown under it in
 * every build. Nothing here is an estimate: the call count is counted as the run makes them, the
 * tokens are the provider's own total for the run, and the ending is the finish report's verdict.
 */
@Serializable
data class RunDetails(
    val calls: Int,
    val tokens: Int,
    val elapsedMs: Long,
    val ending: String = ""
) {
    fun render(): String = buildString {
        append(calls).append(if (calls == 1) " model call" else " model calls")
        if (tokens > 0) append(" · ").append(thousands(tokens)).append(" tokens")
        if (elapsedMs > 0) append(" · ").append(duration())
        if (ending.isNotBlank()) append(" · ").append(ending)
    }

    private fun duration(): String {
        val seconds = (elapsedMs + 999) / 1_000
        if (seconds < 60) return "${seconds}s"
        val minutes = seconds / 60
        val rest = seconds % 60
        return if (rest == 0L) "${minutes}m" else "${minutes}m ${rest}s"
    }

    private fun thousands(value: Int): String {
        val digits = value.toString()
        val out = StringBuilder()
        digits.forEachIndexed { index, c ->
            if (index > 0 && (digits.length - index) % 3 == 0) out.append(',')
            out.append(c)
        }
        return out.toString()
    }

    companion object {
        /**
         * The ending is only stated when the runtime has one. A run with no finish report was never
         * bound by the finish protocol, so claiming anything about it here would be an invention.
         */
        fun endingOf(report: CompletionReport?, protocolOnly: Boolean): String = when {
            protocolOnly -> "no answer produced"
            report == null -> ""
            report.status == FinishStatus.COMPLETED && report.verified -> "completed"
            report.status == FinishStatus.COMPLETED -> "completed, unverified"
            else -> report.status.wire.replace('_', ' ')
        }
    }
}
