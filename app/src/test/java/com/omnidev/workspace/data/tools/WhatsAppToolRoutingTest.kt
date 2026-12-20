package com.omnidev.workspace.data.tools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test

class WhatsAppToolRoutingTest {
    @Test
    fun `unsupported UI action is refused with the app navigation route`() = runBlocking {
        val result = WhatsAppTool.execute(null, null, null, null, mapOf("action" to "get_profile"))
        assertTrue(result.isError)
        assertTrue(result.output.contains("app_manager_tool"))
        assertTrue(result.output.contains("semanticui"))
        assertTrue(result.output.contains("UI action 'get_profile' is unavailable"))
        assertTrue(result.output.contains("only sends messages"))
    }
}
