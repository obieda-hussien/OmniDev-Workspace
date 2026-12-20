package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppRefusalMessageTest {
    @Test
    fun semanticUiAvailableNamesRegisteredToolExactly() {
        val message = WhatsAppTool.fallbackRefusalMessage("get_profile", semanticUiAvailable = true)

        assertEquals(
            "Cloud API unconfigured; fallback sends messages only. 'get_profile' unavailable. " +
                "Open WhatsApp via app_manager_tool, then use semantic_ui.",
            message
        )
        assertTrue(message.contains("semantic_ui"))
        assertFalse(message.contains("semanticui"))
        assertCommonRefusalContent(message, "get_profile")
    }

    @Test
    fun semanticUiUnavailableOffersOnlyAppManagerTool() {
        val message = WhatsAppTool.fallbackRefusalMessage("get_profile", semanticUiAvailable = false)

        assertEquals(
            "Cloud API unconfigured; fallback sends messages only. 'get_profile' unavailable. " +
                "Open WhatsApp via app_manager_tool for screen automation.",
            message
        )
        assertTrue(message.contains("app_manager_tool"))
        assertFalse(message.contains("semantic_ui"))
        assertFalse(message.contains("semanticui"))
        assertCommonRefusalContent(message, "get_profile")
    }

    private fun assertCommonRefusalContent(message: String, action: String) {
        assertTrue(message.contains(action))
        assertTrue(message.startsWith("Cloud API unconfigured;"))
        assertTrue(message.contains("fallback sends messages only"))
        assertTrue(message.contains("app_manager_tool"))
        assertTrue(message.length <= 140)
        val normalized = message.lowercase()
        assertFalse(normalized.contains("cannot read a profile"))
        assertFalse(normalized.contains("cannot read profile"))
        assertFalse(normalized.contains("cannot read chats"))
        assertFalse(normalized.contains("cannot read chat"))
    }
}
