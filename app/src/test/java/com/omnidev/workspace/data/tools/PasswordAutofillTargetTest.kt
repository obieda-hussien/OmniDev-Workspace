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

    @Test
    fun rejectsMissingSessionAndInvalidHttpsPorts() {
        val login = "https://example.com/login"
        assertFalse(PasswordAutofillTarget.matches("", login, "", login, false, false))

        for (port in listOf(0, 65536)) {
            val url = "https://example.com:$port/login"
            assertFalse(PasswordAutofillTarget.matches("a", url, "a", url, false, false))
        }

        val customPort = "https://example.com:8443/login"
        assertTrue(PasswordAutofillTarget.matches("a", customPort, "a", customPort, false, false))
    }
}
