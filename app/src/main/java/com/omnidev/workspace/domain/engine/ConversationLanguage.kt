package com.omnidev.workspace.domain.engine

/**
 * The language the current conversation is being held in.
 *
 * Detected from the user's own text rather than from the device locale: one person may hold an
 * Arabic conversation and an English one in the same session, and the runtime copy has to follow
 * the conversation it belongs to.
 */
enum class ConversationLanguage {
    ENGLISH,
    ARABIC;

    companion object {
        /** Arabic script block, as a range so the source stays readable ASCII. */
        private val ARABIC_SCRIPT = Regex("[\\u0600-\\u06FF]")

        fun of(userText: String?): ConversationLanguage {
            val text = userText.orEmpty()
            val letters = text.count { it.isLetter() }
            if (letters == 0) return ENGLISH
            val arabic = ARABIC_SCRIPT.findAll(text).count()
            return if (arabic * 2 >= letters) ARABIC else ENGLISH
        }
    }
}
