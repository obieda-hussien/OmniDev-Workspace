package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordAutofillTargetTest {
    @Test
    fun onlyTheVisibleStableHttpsTabCanRequestPasswordAutofill() {
        val login = "https://example.com/login"
        assertTrue(PasswordAutofillTarget.matches("a", login, "a", login, false, false))
        assertFalse(PasswordAutofillTarget.matches("a", login, "b", login, false, false))
        assertFalse(PasswordAutofillTarget.matches("a", login, "a", "https://example.com/other", false, false))
        assertFalse(PasswordAutofillTarget.matches("a", login, "a", login, true, false))
        assertFalse(PasswordAutofillTarget.matches("a", login, "a", login, false, true))
        val http = "http://example.com/login"
        assertFalse(PasswordAutofillTarget.matches("a", http, "a", http, false, false))
    }
}
