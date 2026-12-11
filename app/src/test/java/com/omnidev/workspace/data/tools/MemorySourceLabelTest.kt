package com.omnidev.workspace.data.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemorySourceLabelTest {
    @Test fun blankSourceRendersNothing() {
        assertNull(memorySourceLabel("", "message-123"))
        assertEquals("", memorySourceSuffix("", "message-123"))
    }

    @Test fun chatMessageSourceRendersItsShortRef() {
        assertEquals(
            "from a chat message · msg-1234",
            memorySourceLabel("chat_message", "msg-1234")
        )
        assertEquals(
            " (from a chat message · msg-1234)",
            memorySourceSuffix("chat_message", "msg-1234")
        )
    }

    @Test fun unknownSourceTypeStaysReadable() {
        assertEquals("from run log", memorySourceLabel("run-log", ""))
        assertEquals(" (from run log)", memorySourceSuffix("run_log", ""))
    }

    @Test fun longReferenceIsShortened() {
        assertEquals("from a chat message · 01234567", memorySourceLabel("chat_message", "0123456789abcdef"))
    }
}
