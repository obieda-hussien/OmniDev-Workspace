package com.omnidev.workspace.domain.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolFailureNoticeTest {

    @Test
    fun `a temporary failure reads as one plain sentence`() {
        val sentence = ToolFailureNotice.sentence(
            toolName = "socialmediavideo.searchyoutube",
            classification = "TOOL_TRANSIENT_FAILURE",
            detail = "HTTP 502",
        )

        assertTrue(sentence.startsWith("I couldn't reach search youtube (HTTP 502) after retrying."))
        assertTrue(sentence.contains("Nothing was opened or changed."))
        assertFalse(sentence.contains("{"))
        assertFalse(sentence.contains("\""))
    }

    @Test
    fun `a permanent failure explains what failed without the payload`() {
        val sentence = ToolFailureNotice.sentence(
            toolName = "read_file",
            classification = "FILESYSTEM_PERMISSION_DENIED",
            detail = "Filesystem permission denied",
        )

        assertTrue(sentence.contains("read file failed"))
        assertTrue(sentence.contains("Filesystem permission denied"))
        assertFalse(sentence.contains("class="))
    }

    @Test
    fun `tool id becomes a readable subject`() {
        assertEquals("search youtube", ToolFailureNotice.subject("socialmediavideo.searchyoutube"))
        assertEquals("brain reflexion search", ToolFailureNotice.subject("brain_reflexion_search"))
        assertEquals("web search", ToolFailureNotice.subject("web_search"))
    }
}
