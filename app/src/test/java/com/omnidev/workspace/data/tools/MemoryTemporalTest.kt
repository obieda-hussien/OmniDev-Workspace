package com.omnidev.workspace.data.tools

import com.omnidev.workspace.data.db.entities.KnowledgeSnippet
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MemoryTemporalTest {

    private fun snippet(validFrom: Long, validTo: Long? = null) =
        KnowledgeSnippet(
            id = 1,
            category = "user_preference",
            content = "Dinner at eight",
            validFrom = validFrom,
            validTo = validTo
        )

    @Test fun aFactWithoutAnEndStaysCurrent() {
        assertTrue(MemoryTemporal.isCurrentAt(snippet(validFrom = 1_000L), at = 5_000L))
    }

    @Test fun aSupersededFactStopsBeingCurrentAtItsEnd() {
        val superseded = snippet(validFrom = 1_000L, validTo = 3_000L)
        assertTrue("still current just before the end", MemoryTemporal.isCurrentAt(superseded, at = 2_999L))
        assertFalse("not current at the end", MemoryTemporal.isCurrentAt(superseded, at = 3_000L))
        assertFalse("not current after the end", MemoryTemporal.isCurrentAt(superseded, at = 9_000L))
    }

    @Test fun aFactIsNotCurrentBeforeItStarts() {
        assertFalse(MemoryTemporal.isCurrentAt(snippet(validFrom = 5_000L), at = 4_999L))
        assertTrue(MemoryTemporal.isCurrentAt(snippet(validFrom = 5_000L), at = 5_000L))
    }
}
