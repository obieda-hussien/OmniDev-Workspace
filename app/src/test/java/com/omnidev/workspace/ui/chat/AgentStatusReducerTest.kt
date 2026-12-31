package com.omnidev.workspace.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AgentStatusReducerTest {
    @Test
    fun `tool surface phase does not replace current thinking status`() {
        val reducer = AgentStatusReducer()
        assertEquals("Phase: Analyze", reducer.onPhase("Analyze", "Reviewing objective"))
        assertEquals("Thinking", reducer.onThinking(1))
        assertNull(reducer.onPhase("Analyze", "Tool surface loaded: 12 tools"))
        assertEquals("Thinking", reducer.currentLabel)
        assertEquals(1, reducer.currentStep)
    }
}
