package com.omnidev.workspace.ui.chat

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.omnidev.workspace.R
import com.omnidev.workspace.domain.engine.RunDetails

/**
 * The line under an answer that says what the run cost, in the language of the conversation.
 *
 * The numbers are isolated left-to-right runs: a count belongs beside its label, and a number
 * dropped into an Arabic line without isolation lands after the words instead of with them.
 */
@Composable
internal fun runDetailsText(details: RunDetails): String {
    val parts = mutableListOf<String>()
    fun add(text: String) {
        if (text.isNotBlank()) parts += text
    }
    if (details.localOnly) {
        add(stringResource(R.string.run_detail_no_model_call))
    } else if (details.requests > 0) {
        add(stringResource(R.string.run_detail_model_requests, ltrRun(details.requests.toString())))
        if (details.countsIncomplete) add(stringResource(R.string.run_detail_incomplete))
        if (details.resumed) add(stringResource(R.string.run_detail_resumed))
    } else if (details.calls > 0) {
        add(stringResource(R.string.run_detail_model_calls, ltrRun(details.calls.toString())))
        if (details.countsIncomplete) add(stringResource(R.string.run_detail_incomplete))
        if (details.resumed) add(stringResource(R.string.run_detail_resumed))
    }
    if (details.tokens > 0) {
        val mark = if (details.estimated) "~" else ""
        add(stringResource(
            R.string.run_detail_tokens,
            ltrRun(mark + thousands(details.inputTokens)),
            ltrRun(mark + thousands(details.outputTokens))
        ))
        if (details.maxCallTokens > 0) {
            add(stringResource(R.string.run_detail_max_call, ltrRun(thousands(details.maxCallTokens))))
        }
    }
    if (details.elapsedMs > 0) add(durationText(details.elapsedMs))
    if (details.ending.isNotBlank()) {
        add(
            if (details.factCheckSkipped) {
                stringResource(R.string.run_detail_fact_check_skipped, endingText(details.ending))
            } else endingText(details.ending)
        )
    }
    return parts.joinToString(" · ")
}

/** A duration in the conversation's language; the unit is written, the number stays a number. */
@Composable
private fun durationText(elapsedMs: Long): String {
    val seconds = (elapsedMs + 999) / 1_000
    if (seconds < 60) return stringResource(R.string.run_detail_seconds, ltrRun(seconds.toString()))
    val minutes = seconds / 60
    val rest = seconds % 60
    return if (rest == 0L) stringResource(R.string.run_detail_minutes, ltrRun(minutes.toString()))
    else stringResource(R.string.run_detail_minutes_seconds, ltrRun(minutes.toString()), ltrRun(rest.toString()))
}

/**
 * The ending the runtime recorded, in words. An ending this build does not know is shown as it was
 * recorded rather than dropped: the row is the only place a run says how it finished.
 */
@Composable
private fun endingText(ending: String): String = when (ending) {
    "completed" -> stringResource(R.string.run_ending_completed)
    "completed, unverified" -> stringResource(R.string.run_ending_completed_unverified)
    "no answer produced" -> stringResource(R.string.run_ending_no_answer)
    "stopped at the call ceiling" -> stringResource(R.string.run_ending_ceiling)
    "blocked" -> stringResource(R.string.run_ending_blocked)
    "failed" -> stringResource(R.string.run_ending_failed)
    "awaiting approval" -> stringResource(R.string.run_ending_awaiting_approval)
    "incomplete" -> stringResource(R.string.run_ending_incomplete)
    else -> ending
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
