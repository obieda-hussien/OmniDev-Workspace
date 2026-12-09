package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.autopilot.NotificationWatchRule
import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class NotificationWakeStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val event = NotificationWakeEvent("com.whatsapp", "a".repeat(64), 2_000L)
    private val now = 2_100L
    private lateinit var snapshot: File

    @Before
    fun writeExistingWatch() {
        snapshot = folder.newFile()
        // Existing installations have the watch and watermark but no pending array.
        snapshot.writeText(JSONObject()
            .put("active", true)
            .put("package", event.packageName)
            .put("key", event.conversationDigest)
            .put("startedAt", 1_000L)
            .put("watermark", 0L)
            .put("matches", 0)
            .toString())
    }

    @Test
    fun matchAppendsExactlyOneDurableWake() {
        val store = openStore()
        assertNotNull(store.recordMatch(store.read(), event, now))

        val saved = store.read()
        assertEquals(listOf(event), saved.pending)
        assertEquals(
            NotificationWatchRule(event.packageName, event.conversationDigest, 1_000L, 2_000L, 1),
            saved.rule,
        )
    }

    @Test
    fun secondMatchWithSameTimestampDoesNotAppendOrWrite() {
        val store = openStore()
        assertNotNull(store.recordMatch(store.read(), event, now))
        val committed = snapshot.readBytes()

        val reopened = openStore()
        assertNull(reopened.recordMatch(reopened.read(), event, now + 1))
        assertArrayEquals(committed, snapshot.readBytes())
        assertEquals(listOf(event), reopened.read().pending)
    }

    @Test
    fun freshStoreReadsPendingWakeFromEarlierInstance() {
        recordWake()

        assertEquals(listOf(event), openStore().read().pending)
    }

    @Test
    fun storedWakeContainsOnlyPackageDigestAndTimestamp() {
        recordWake()

        val stored = JSONObject(snapshot.readText()).getJSONArray("pending").getJSONObject(0)
        assertEquals(setOf("package", "digest", "timestamp"), stored.keys().asSequence().toSet())
        assertEquals(event.packageName, stored.getString("package"))
        assertEquals(event.conversationDigest, stored.getString("digest"))
        assertEquals(event.timestampMs, stored.getLong("timestamp"))
    }

    @Test
    fun backlogStaysBoundedOnABusyWatch() {
        val store = openStore()
        var state = store.read()
        for (index in 1..(NotificationWakeStore.MAX_PENDING_WAKES + 10)) {
            state = requireNotNull(
                store.recordMatch(state, event.copy(timestampMs = 2_000L + index), 3_000L + index)
            )
        }

        assertEquals(NotificationWakeStore.MAX_PENDING_WAKES, store.read().pending.size)
        assertEquals(2_000L + NotificationWakeStore.MAX_PENDING_WAKES + 10, store.read().pending.last().timestampMs)
    }

    private fun recordWake() {
        val store = openStore()
        assertNotNull(store.recordMatch(store.read(), event, now))
    }

    private fun openStore() = NotificationWakeStore(snapshot::readBytes, snapshot::writeBytes)
}
