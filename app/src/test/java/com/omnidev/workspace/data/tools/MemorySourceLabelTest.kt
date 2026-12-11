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

    @Test fun recallLineCarriesIdScoreCategoryAndSource() {
        assertEquals(
            "[ID: 7] (91.2% • bm25) [user_preference] Dinner at eight (from a chat message · msg-1234)",
            memoryRecallLine(
                id = 7,
                scorePercent = "91.2",
                reason = "bm25",
                category = "user_preference",
                content = "Dinner at eight",
                tags = "",
                sourceType = "chat_message",
                sourceRef = "msg-1234"
            )
        )
    }

    @Test fun recallLineKeepsTagsOnTheirOwnLine() {
        assertEquals(
            "[ID: 9] (40.0% • rerank) [general] Ledger closes Friday\n  Tags: finance, ledger",
            memoryRecallLine(
                id = 9,
                scorePercent = "40.0",
                reason = "rerank",
                category = "general",
                content = "Ledger closes Friday",
                tags = "finance, ledger",
                sourceType = "",
                sourceRef = ""
            )
        )
    }

    @Test fun recallLineShowsWhenTheMemoryWasRecorded() {
        val recorded = java.time.Instant.parse("2024-05-02T10:15:30Z").toEpochMilli()
        assertEquals(
            "[ID: 4] (55.5% • bm25) [general] Ledger closes Friday (recorded 2024-05-02)",
            memoryRecallLine(
                id = 4,
                scorePercent = "55.5",
                reason = "bm25",
                category = "general",
                content = "Ledger closes Friday",
                tags = "",
                sourceType = "",
                sourceRef = "",
                recordedAt = recorded
            )
        )
        assertEquals(
            "[ID: 5] (20.0% • rerank) [general] Ship it (from a chat message · msg-1234 · recorded 2024-05-02)",
            memoryRecallLine(
                id = 5,
                scorePercent = "20.0",
                reason = "rerank",
                category = "general",
                content = "Ship it",
                tags = "",
                sourceType = "chat_message",
                sourceRef = "msg-1234",
                recordedAt = recorded
            )
        )
    }
}
