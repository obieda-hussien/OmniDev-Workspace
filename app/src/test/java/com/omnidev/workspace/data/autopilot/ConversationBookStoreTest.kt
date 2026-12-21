package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The conversation book is where a reply grant lives: on the digest, with the label for display.
 */
class ConversationBookStoreTest {
    private var snapshot: String? = null
    private val riley = "a".repeat(64)
    private val sam = "b".repeat(64)

    private fun store() = ConversationBookStore({ snapshot }, { snapshot = it })

    @Test
    fun aSeenConversationIsRememberedWithoutAGrant() {
        store().remember(riley, "Riley", 1_000L)

        val saved = store().read().single()
        assertEquals(riley, saved.digest)
        assertEquals("Riley", saved.label)
        assertFalse(saved.granted)
        assertEquals(1_000L, saved.lastSeenMs)
    }

    @Test
    fun aGrantSurvivesARenameAndTheLabelIsUpdatedForDisplay() {
        store().grant(riley, "Riley", 1_000L)
        store().remember(riley, "Riley Work", 2_000L)

        val saved = store().read().single()
        assertTrue(saved.granted)
        assertEquals("Riley Work", saved.label)
        assertEquals("Riley", saved.grantLabel)
        assertEquals(2_000L, saved.lastSeenMs)
    }

    @Test
    fun rememberingAgainDoesNotCreateASecondEntry() {
        store().remember(riley, "Riley", 1_000L)
        store().remember(riley, "Riley", 2_000L)

        assertEquals(1, store().read().size)
    }

    @Test
    fun twoChatsWithTheSameNameStayTwoEntries() {
        store().grant(riley, "Riley", 1_000L)
        store().remember(sam, "Riley", 2_000L)

        val saved = store().read()
        assertEquals(2, saved.size)
        assertTrue(saved.single { it.digest == riley }.granted)
        assertFalse(saved.single { it.digest == sam }.granted)
    }

    @Test
    fun aMalformedDigestIsIgnored() {
        store().remember("not-a-digest", "Riley", 1_000L)
        store().grant("short", "Riley", 1_000L)

        assertTrue(store().read().isEmpty())
    }

    @Test
    fun theBookStaysBounded() {
        repeat(ConversationBookStore.MAX_CONVERSATIONS + 5) { index ->
            val digest = (index.toString(16).padStart(2, '0')).repeat(32)
            store().remember(digest, "Chat $index", 1_000L + index)
        }

        assertEquals(ConversationBookStore.MAX_CONVERSATIONS, store().read().size)
    }

    @Test
    fun anUnreadableSnapshotReadsAsEmpty() {
        snapshot = "{not json"

        assertTrue(store().read().isEmpty())
    }

    @Test
    fun aLabelMayBeMissing() {
        store().grant(riley, null, 1_000L)

        val saved = store().read().single()
        assertNull(saved.label)
        assertTrue(saved.granted)
    }
}
