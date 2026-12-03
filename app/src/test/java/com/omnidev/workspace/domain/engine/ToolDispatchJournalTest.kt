package com.omnidev.workspace.domain.engine

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ToolDispatchJournalTest {
    @Test fun tracksDispatchOnlyForTheExactCall() {
        val journal = ToolDispatchJournal()
        journal.entered("write-1")
        assertEquals(setOf("write-2"), journal.notDispatched(listOf("write-1", "write-2")))
        assertTrue(journal.notDispatched(emptyList()).isEmpty())
    }

    @Test fun rejectsBlankAndAmbiguousCallIdsAsEvidence() {
        val journal = ToolDispatchJournal()
        assertEquals(setOf("safe"), journal.notDispatched(listOf("", "dup", "dup", "safe")))
    }

    @Test fun previousUnresolvedOrSuccessfulWriteIsNotClearedByANewBlockedCall() {
        val journal = ToolDispatchJournal()
        journal.blockedByPriorEffect("prior-write")
        assertEquals(setOf("new-write"), journal.notDispatched(listOf("prior-write", "new-write")))
    }

    @Test fun concurrentReadsDoNotLoseDispatchObservations() {
        val journal = ToolDispatchJournal()
        val pool = Executors.newFixedThreadPool(4)
        try {
            (0 until 50).map { n -> pool.submit { journal.entered("call-$n") } }
                .forEach { it.get(1, TimeUnit.SECONDS) }
            assertEquals(setOf("blocked"), journal.notDispatched((0 until 50).map { "call-$it" } + "blocked"))
        } finally {
            pool.shutdownNow()
        }
    }
}
