package com.omnidev.workspace.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MemorySourceLabelTest {
    @Test fun blankSourceRendersNothing() {
        assertNull(memorySourceLabel("", "message-123"))
    }

    @Test fun chatMessageSourceRendersItsShortRef() {
        assertEquals(
            "from a chat message · msg-1234",
            memorySourceLabel("chat_message", "msg-1234")
        )
    }
}
