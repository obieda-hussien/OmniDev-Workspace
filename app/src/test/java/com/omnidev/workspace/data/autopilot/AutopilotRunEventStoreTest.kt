package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AutopilotRunEventStoreTest {
    private val digest = "a".repeat(64)
    private val event = AutopilotRunEvent("com.whatsapp", digest, 1_000L)

    @Test
    fun putThenTakeReturnsEventAndSecondTakeReturnsNull() {
        val store = store()
        store.put("token-1", event)

        assertEquals(event, store.take("token-1"))
        assertNull(store.take("token-1"))
    }

    @Test
    fun takeUnknownTokenReturnsNull() {
        val store = store()

        assertNull(store.take("missing"))
    }

    @Test
    fun unreadableSnapshotReadsAsEmptyAndPutStillWorks() {
        var snapshot: String? = "{not json"
        val store = AutopilotRunEventStore({ snapshot }, { snapshot = it }, nowMs = { 1_000L })

        assertNull(store.take("token-1"))
        store.put("token-1", event)

        assertEquals(event, store.take("token-1"))
    }

    @Test
    fun moreThanSixteenPutsKeepsOnlyNewestSixteen() {
        val store = store(now = 10_000L)
        for (index in 1..17) {
            store.put("token-$index", event.copy(createdAtMs = index.toLong()))
        }

        assertNull(store.take("token-1"))
        assertEquals(event.copy(createdAtMs = 2L), store.take("token-2"))
        assertEquals(event.copy(createdAtMs = 17L), store.take("token-17"))
    }

    @Test
    fun pruneDropsEntryOlderThanSixHoursAndKeepsFreshOne() {
        var now = 0L
        var snapshot: String? = null
        val store = AutopilotRunEventStore({ snapshot }, { snapshot = it }, nowMs = { now })
        store.put("old", event.copy(createdAtMs = 1_000L))
        now = 1_000L + 6 * 60 * 60 * 1000L + 1L
        store.put("fresh", event.copy(createdAtMs = now))

        assertNull(store.take("old"))
        assertEquals(event.copy(createdAtMs = now), store.take("fresh"))
    }

    @Test
    fun theSenderConversationAndArmingStampSurviveTheRoundTrip() {
        val store = store()
        val labelled = event.copy(senderLabel = "Riley", conversationLabel = "Design team", armedAtMs = 959L)
        store.put("token-1", labelled)

        assertEquals(labelled, store.take("token-1"))
    }

    @Test
    fun entryWithShortDigestIsIgnored() {
        val store = store()

        store.put("token-1", event.copy(conversationDigest = "abc123"))

        assertNull(store.take("token-1"))
    }

    private fun store(now: Long = 1_000L): AutopilotRunEventStore {
        var snapshot: String? = null
        return AutopilotRunEventStore({ snapshot }, { snapshot = it }, nowMs = { now })
    }
}
