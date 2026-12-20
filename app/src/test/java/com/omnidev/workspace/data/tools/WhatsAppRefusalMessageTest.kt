package com.omnidev.workspace.data.tools

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppRefusalMessageTest {
    @Test
    fun semanticUiAvailableNamesRegisteredToolExactly() {
        val message = WhatsAppTool.fallbackRefusalMessage("get_profile", semanticUiAvailable = true)

        assertTrue(message.contains("semantic_ui"))
        assertFalse(message.contains("semanticui"))
        assertCommonRefusalContent(message, "get_profile")
    }

    @Test
    fun semanticUiUnavailableOffersOnlyAppManagerTool() {
        val message = WhatsAppTool.fallbackRefusalMessage("get_profile", semanticUiAvailable = false)

        assertTrue(message.contains("app_manager_tool"))
        assertFalse(message.contains("semantic_ui"))
        assertFalse(message.contains("semanticui"))
        assertCommonRefusalContent(message, "get_profile")
    }

    private fun assertCommonRefusalContent(message: String, action: String) {
        assertTrue(message.contains(action))
        assertTrue(message.contains("Cloud API is not configured"))
        val normalized = message.lowercase()
        assertFalse(normalized.contains("cannot read a profile"))
        assertFalse(normalized.contains("cannot read profile"))
        assertFalse(normalized.contains("cannot read chats"))
        assertFalse(normalized.contains("cannot read chat"))
    }
}
