package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppToolRoutingTest {
    @Test
    fun `unsupported UI action is refused with the registered app navigation route`() = runBlocking {
        val result = WhatsAppTool.execute(null, null, null, null, mapOf("action" to "get_profile"))
        assertTrue(result.isError)
        assertTrue(result.output.contains("app_manager_tool"))
        assertTrue(result.output.contains("semantic_ui"))
        assertFalse(result.output.contains("semanticui"))
        assertTrue(result.output.contains("UI action 'get_profile' is unavailable"))
        assertTrue(result.output.contains("accessibility fallback only sends messages"))
        assertTrue(result.output.contains("cannot read chats"))
    }

    @Test
    fun `WhatsApp description scopes message-only behavior to UI fallback`() {
        val description = WhatsAppTool.getToolDefinitions().single().description
        assertTrue(description.contains("Cloud API configured"))
        assertTrue(description.contains("mark messages as read"))
        assertTrue(description.contains("read the business profile"))
        assertTrue(description.contains("UI fallback only sends messages"))
        assertFalse(description.contains("This tool only sends messages"))
        assertTrue(description.contains("semantic_ui tool when this build provides it"))
    }
}
