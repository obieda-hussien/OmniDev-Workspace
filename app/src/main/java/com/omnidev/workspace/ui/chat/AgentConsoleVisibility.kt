package com.omnidev.workspace.ui.chat

import com.omnidev.workspace.BuildConfig

/**
 * The agent console is a development surface, not part of an answer.
 *
 * It shows runtime steps, tool arguments and error text. A release build neither renders it nor
 * stores it with a message, so a finished conversation carries the answer and nothing else.
 */
internal object AgentConsoleVisibility {

    fun visible(debug: Boolean = BuildConfig.DEBUG): Boolean = debug

    /** The entries a message may keep: none unless this is a debug build. */
    fun persisted(
        entries: List<AgentConsoleEntry>?,
        debug: Boolean = BuildConfig.DEBUG,
    ): List<AgentConsoleEntry>? = if (visible(debug)) entries else null
}
