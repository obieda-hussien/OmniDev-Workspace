package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InterruptionCheckpointTest {

    @Test
    fun `a checkpoint is prose, not a runtime report`() {
        val text = InterruptionCheckpoint.render(
            "NO_VERIFIED_PROGRESS: Focus, decomposition and alternate-path recovery reached their limit. " +
                "Verified work is saved. I need you to provide a way to verify this step or share its result: search YouTube",
            "I found the channel but could not open the video.",
        )

        assertTrue(text.contains("I found the channel but could not open the video."))
        for (forbidden in listOf(
            "Iteration", "Tokens used", "Phase:", "Tool call:", "Tool result:",
            "Do not repeat", "verify this step", "NO_VERIFIED_PROGRESS", "Execution checkpoint",
            "capabilities", "schema",
        )) {
            assertFalse("$forbidden leaked into: $text", text.contains(forbidden))
        }
    }

    @Test
    fun `a run with nothing to show still says what happened`() {
        val text = InterruptionCheckpoint.render(null, null)

        assertTrue(text.endsWith("."))
        assertFalse(text.contains("\n"))
        assertTrue(text.contains("Nothing was opened or changed"))
    }

    @Test
    fun `an unexecuted tool proposal is never presented as work`() {
        val text = InterruptionCheckpoint.render("TIMEOUT", "{\"omni_tool_call\": {\"name\": \"open_app\"}}")

        assertTrue(text.contains("Omitted an unexecuted tool proposal"))
        assertFalse(text.contains("omni_tool_call"))
    }

    @Test
    fun `a transient tool failure ends in its own sentence`() {
        val failure = ToolFailureNotice.sentence("social_media_video", "TOOL_TRANSIENT_FAILURE", "HTTP 503")

        val text = InterruptionCheckpoint.render(failure, null)

        assertTrue(text.startsWith(failure))
        assertFalse(text.contains("NO_VERIFIED_PROGRESS"))
    }
}
