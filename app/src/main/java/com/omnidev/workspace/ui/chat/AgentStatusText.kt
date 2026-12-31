package com.omnidev.workspace.ui.chat

import java.util.Locale

/**
 * Composes the run's status line and formats its elapsed counter.
 *
 * The counter is Latin digits on every phone. `String.format` uses the default locale, and under an
 * Arabic locale that renders Arabic-Indic digits, whose zero (U+0660) is a dot glyph - so a live
 * "00:04" read as an empty field in a 31-second screen recording on 31 Dec 2026. Every other time
 * format in this app passes an explicit locale; this is the one that did not.
 */
internal object AgentStatusText {

    /** `mm:ss` with Latin digits, whatever the phone's language is. */
    fun elapsed(elapsedMs: Long): String {
        val seconds = elapsedMs.coerceAtLeast(0L) / 1_000L
        return "%02d:%02d".format(Locale.ROOT, seconds / 60L, seconds % 60L)
    }

    /**
     * `<label> · mm:ss`, with the step number in between only when the run has more than one step:
     * "step 1" on a single-step run tells the reader nothing.
     */
    /**
     * The label a status line was built from, so a consumer can tell a live line from a stale one
     * without depending on the separator's shape: the counter and the step number are stripped, and
     * whatever remains is the label. A label that carries neither is returned unchanged.
     */
    fun base(line: String): String = line
        .replace(Regex(" · step \\d+ · \\d{2}:\\d{2}$"), "")
        .replace(Regex(" · \\d{2}:\\d{2}$"), "")

    fun line(label: String, stepIndex: Int, runElapsedMs: Long): String = buildString {
        append(label)
        if (stepIndex > 1) append(" · step ").append(stepIndex)
        append(" · ").append(elapsed(runElapsedMs))
    }
}
