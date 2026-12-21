package com.omnidev.workspace.domain.autopilot

/**
 * The one rule for a display name taken from a notification.
 *
 * The owner asked to know who a wake came from. A sender or conversation name is
 * an identifier, not message content: it is the only text this policy lets through, it is stripped
 * of control characters, and it is capped so a hostile or unusual notification cannot inflate the
 * stored record. Message text never passes through here.
 */
internal object NotificationLabelPolicy {
    const val MAX_LABEL_CHARS = 72

    /** A usable display name, or null when the notification carried nothing usable. */
    fun sanitize(raw: String?): String? {
        val cleaned = raw.orEmpty().filterNot(Char::isISOControl).trim()
        if (cleaned.isEmpty()) return null
        return cleaned.take(MAX_LABEL_CHARS)
    }
}
