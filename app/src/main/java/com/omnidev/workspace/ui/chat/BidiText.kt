package com.omnidev.workspace.ui.chat

/**
 * Bidi isolation for a value dropped into a sentence of the other direction.
 *
 * An id, a tool name or a number inside Arabic text is a left-to-right run in a right-to-left line.
 * Without isolation the punctuation and the neighbouring words reorder around it, which is how a
 * trailing question mark ends up in front of the line and a full stop jumps to the start.
 */

/** A value that is left-to-right whatever the sentence is: an id, a tool name, a number. */
internal fun ltrRun(value: String): String = "\u2066$value\u2069"

/** A value whose direction is not known here, such as a locale-formatted date. */
internal fun isolateRun(value: String): String = "\u2068$value\u2069"
