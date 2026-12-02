package com.omnidev.workspace.data.input

import android.text.InputType
import android.view.inputmethod.EditorInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeInputPolicyTest {
    @Test fun passwordVariationsBlockAgentText() {
        val passwordInputs = listOf(
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD,
            InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        )
        passwordInputs.forEach { assertFalse(ImeInputPolicy.allowsAgentText(it, 0)) }
    }

    @Test fun nonPasswordFieldsWithOverlappingVariationBitsStillWork() {
        val uri = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        assertTrue(ImeInputPolicy.allowsAgentText(uri, 0))
        assertTrue(ImeInputPolicy.allowsAgentText(InputType.TYPE_CLASS_NUMBER, 0))
    }

    @Test fun privateAndUnavailableEditorsBlockAgentText() {
        assertFalse(ImeInputPolicy.allowsAgentText(InputType.TYPE_NULL, 0))
        assertFalse(ImeInputPolicy.allowsAgentText(
            InputType.TYPE_CLASS_TEXT, EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        ))
    }
}
