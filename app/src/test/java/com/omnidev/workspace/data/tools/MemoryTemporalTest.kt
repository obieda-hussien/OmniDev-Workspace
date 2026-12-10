package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTemporalTest {

    @Test
    fun currentRowIsCurrentAtNow() {
        val snippet = KnowledgeSnippet(
            id = 1,
            category = "user_preference",
            content = "likes dark mode",
            createdAt = 1000L,
            validFrom = 1000L,
            validTo = null,
            recordedAt = 1000L,
            invalidatedAt = null
        )

        assertTrue(MemoryTemporal.isCurrentAt(snippet, 2000L))
    }

    @Test
    fun invalidatedRowIsNotCurrentAfterInvalidation() {
        val snippet = KnowledgeSnippet(
            id = 2,
            category = "user_preference",
            content = "likes light mode",
            createdAt = 1000L,
            validFrom = 1000L,
            validTo = 1500L,
            recordedAt = 1000L,
            invalidatedAt = 1500L
        )

        assertFalse(MemoryTemporal.isCurrentAt(snippet, 2000L))
        assertTrue(MemoryTemporal.isCurrentAt(snippet, 1200L))
    }

    @Test
    fun futureValidityIsNotCurrentYet() {
        val snippet = KnowledgeSnippet(
            id = 3,
            category = "project_rule",
            content = "use new api",
            createdAt = 1000L,
            validFrom = 3000L,
            validTo = null,
            recordedAt = 1000L,
            invalidatedAt = null
        )

        assertFalse(MemoryTemporal.isCurrentAt(snippet, 2000L))
        assertTrue(MemoryTemporal.isCurrentAt(snippet, 3000L))
    }
}
