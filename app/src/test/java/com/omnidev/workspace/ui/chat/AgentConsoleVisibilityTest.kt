package com.omnidev.workspace.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentConsoleVisibilityTest {

    private val entries = listOf(AgentConsoleEntry.ThinkingEntry(iteration = 2))

    @Test
    fun `a release build renders no console`() {
        assertFalse(AgentConsoleVisibility.visible(debug = false))
        assertNull(AgentConsoleVisibility.persisted(entries, debug = false))
    }

    @Test
    fun `a debug build keeps the console`() {
        assertTrue(AgentConsoleVisibility.visible(debug = true))
        assertEquals(entries, AgentConsoleVisibility.persisted(entries, debug = true))
    }

    @Test
    fun `a message without console entries stays without them`() {
        assertNull(AgentConsoleVisibility.persisted(null, debug = true))
    }
}
