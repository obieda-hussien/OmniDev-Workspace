package com.omnidev.workspace.ui.text

import androidx.compose.ui.text.style.TextDirection

/** Resolves paragraph direction for interface chrome while preserving RTL text after leading digits. */
fun baseTextDirection(text: String): TextDirection {
    for (character in text) {
        if (!Character.isLetter(character)) continue
        when (Character.getDirectionality(character)) {
            Character.DIRECTIONALITY_RIGHT_TO_LEFT,
            Character.DIRECTIONALITY_RIGHT_TO_LEFT_ARABIC -> return TextDirection.Rtl
            Character.DIRECTIONALITY_LEFT_TO_RIGHT -> return TextDirection.Ltr
        }
    }
    return if (text.any { Character.isLetterOrDigit(it) }) TextDirection.Ltr else TextDirection.Content
}
