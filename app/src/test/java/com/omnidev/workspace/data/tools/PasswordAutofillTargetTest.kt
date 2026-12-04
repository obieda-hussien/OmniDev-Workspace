package com.omnidev.workspace.data.tools

import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.yield
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PasswordAutofillTargetTest {
    @Test
    fun onlyTheVisibleStableHttpsTabCanRequestPasswordAutofill() {
        val login = "https://example.com/login"
        assertTrue(matches("a", login, "a", login, false, false, rendererVisible = true))
        assertFalse(matches("a", login, "a", login, false, false, rendererVisible = false))
        assertFalse(matches("a", login, "b", login, false, false, rendererVisible = true))
        assertFalse(matches("a", login, "a", "https://example.com/other", false, false, rendererVisible = true))
        assertFalse(matches("a", login, "a", login, true, false, rendererVisible = true))
        assertFalse(matches("a", login, "a", login, false, true, rendererVisible = true))
        val http = "http://example.com/login"
        assertFalse(matches("a", http, "a", http, false, false, rendererVisible = true))
    }

    @Test
    fun rejectsVisibleTabsWhenTheWindowLosesFocusOrProtectedInputIsActive() {
        val login = "https://example.com/login"
        assertFalse(matches("a", login, "a", login, false, false, rendererVisible = true, windowFocused = false))
        assertFalse(matches("a", login, "a", login, false, false, rendererVisible = true, protectedInput = true))
    }

    @Test
    fun waitsForTheBrowserWindowToRegainFocus() = runTest {
        val focus = MutableStateFlow(false)
        val ready = async { PasswordAutofillTarget.awaitWindowFocus(focus) }

        yield()
        assertFalse(ready.isCompleted)
        focus.value = true

        assertTrue(ready.await())
    }

    @Test
    fun givesUpWhenTheBrowserWindowRemainsUnfocused() = runTest {
        assertFalse(PasswordAutofillTarget.awaitWindowFocus(MutableStateFlow(false)))
    }

    @Test
    fun rejectsMissingSessionAndInvalidHttpsPorts() {
        val login = "https://example.com/login"
        assertFalse(matches("", login, "", login, false, false, rendererVisible = true))

        for (port in listOf(0, 65536)) {
            val url = "https://example.com:$port/login"
            assertFalse(matches("a", url, "a", url, false, false, rendererVisible = true))
        }

        val customPort = "https://example.com:8443/login"
        assertTrue(matches("a", customPort, "a", customPort, false, false, rendererVisible = true))
    }

    private fun matches(
        visibleSessionId: String,
        visibleUrl: String,
        activeSessionId: String,
        committedUrl: String?,
        incognito: Boolean,
        loading: Boolean,
        rendererVisible: Boolean,
        windowFocused: Boolean = true,
        protectedInput: Boolean = false
    ): Boolean = PasswordAutofillTarget.matches(
        visibleSessionId, visibleUrl, activeSessionId, committedUrl, incognito, loading,
        rendererVisible, windowFocused, protectedInput
    )
}
