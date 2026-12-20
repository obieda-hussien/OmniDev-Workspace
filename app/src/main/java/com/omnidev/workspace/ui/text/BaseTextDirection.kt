package com.omnidev.workspace.ui.text

import androidx.compose.ui.text.style.TextDirection

/** Resolves paragraph direction for interface chrome without treating digits as direction markers. */
fun baseTextDirection(text: String): TextDirection {
    for (character in text) {
        when (Character.getDirectionality(character)) {
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> if (Character.UnicodeScript.of(character.code) == Character.UnicodeScript.LATIN) return TextDirection.Ltr
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return TextDirection.Rtl
        }
    }
    return if (text.any { Character.UnicodeScript.of(it.code) == Character.UnicodeScript.LATIN }) TextDirection.Ltr else TextDirection.Content
}
