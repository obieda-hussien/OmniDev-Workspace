package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildLoopEvidenceStoreTest {

    private var snapshot: String? = null
    private var clock = 1_000L

    private fun store() = BuildLoopEvidenceStore(
        readSnapshot = { snapshot },
        writeSnapshot = { snapshot = it },
        nowMs = { clock }
    )

    @Test
    fun attemptsSurviveTheRoundTrip() {
        val first = store()
        first.recordAttempt("run-1", attempt = 2, errors = "e: unresolved reference")
        first.recordResult("run-1", "exhausted after 2 attempt(s)")

        val second = store()
        assertEquals(2, second.completedAttempts("run-1"))
        assertEquals("a different run starts fresh", 0, second.completedAttempts("run-2"))
    }

    @Test
    fun anInvalidTokenIsIgnored() {
        store().recordAttempt("bad token with spaces", attempt = 1, errors = "x")
        assertEquals(0, store().completedAttempts("bad token with spaces"))
    }

    @Test
    fun theStoreKeepsOnlyTheNewestRuns() {
        val store = store()
        (1..BuildLoopEvidenceStore.MAX_TOKENS + 4).forEach { index ->
            store.recordAttempt("run-$index", attempt = index, errors = "e: $index")
        }
        assertEquals(BuildLoopEvidenceStore.MAX_TOKENS, countEntries())
    }

    private fun countEntries(): Int =
        org.json.JSONObject(snapshot.orEmpty()).keys().asSequence().count()

    @Test fun aNewRunIsNotEvictedByOlderRunsWithMoreAttempts() {
        (1..BuildLoopEvidenceStore.MAX_TOKENS).forEach { index ->
            clock = index.toLong()
            store().recordAttempt("old-$index", attempt = 5, errors = "e: old")
        }
        clock = 10_000L
        store().recordAttempt("fresh", attempt = 1, errors = "e: fresh")
        assertEquals("the newest run must survive eviction", 1, store().completedAttempts("fresh"))
    }
}
