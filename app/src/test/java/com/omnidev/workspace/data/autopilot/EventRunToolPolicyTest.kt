package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.engine.ChatToolLoop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A woken run used to be cut to a read-only allow-list, so it could read and then write one
 * sentence. These cases pin the new rule: the same tools an in-app run has, minus only what the
 * owner excluded himself.
 */
class EventRunToolPolicyTest {

    @Test
    fun aWakeGetsEveryToolAnInAppChatRunGets() {
        assertEquals(ChatToolLoop.CHAT_TOOLS, EventRunToolPolicy.permittedChatTools(ChatToolLoop.CHAT_TOOLS))
        listOf("create_file", "patch_file_content", "append_to_file", "delete_file", "web_search", "omni_link")
            .forEach { tool ->
                assertTrue("$tool must stay available to a wake", tool in EventRunToolPolicy.permittedChatTools(ChatToolLoop.CHAT_TOOLS))
            }
    }

    @Test
    fun anOwnerWhoDisabledNothingLosesNothing() {
        assertTrue(EventRunToolPolicy.disabledForEventRun(emptySet(), ChatToolLoop.CHAT_TOOLS).isEmpty())
    }

    @Test
    fun theOwnersOwnExclusionsStillApply() {
        assertEquals(
            setOf("delete_file"),
            EventRunToolPolicy.disabledForEventRun(setOf("delete_file"), ChatToolLoop.CHAT_TOOLS)
        )
    }

    @Test
    fun theArmedModeIsKeptAndABlankOneFallsBackToAgent() {
        assertEquals("AGENT", EventRunToolPolicy.mode("AGENT"))
        assertEquals("CHAT", EventRunToolPolicy.mode("CHAT"))
        // No recorded mode runs as an in-app action run does, so a wake gets the same tools.
        assertEquals("AGENT", EventRunToolPolicy.mode("  "))
        assertEquals("AGENT", EventRunToolPolicy.mode(""))
    }
}
