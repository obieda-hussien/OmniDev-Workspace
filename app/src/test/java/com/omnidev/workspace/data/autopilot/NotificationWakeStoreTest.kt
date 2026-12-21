package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.data.background.BackgroundChatRun
import com.omnidev.workspace.domain.autopilot.NotificationWatchRule
import java.io.File
import kotlinx.coroutines.runBlocking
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
    fun aLabelledWakeStoresTheIdentifiersAndNoMessageText() {
        val labelled = event.copy(senderLabel = "Riley", conversationLabel = "Riley")
        val store = openStore()
        assertNotNull(store.recordMatch(store.read(), labelled, now))

        val stored = JSONObject(snapshot.readText()).getJSONArray("pending").getJSONObject(0)
        assertEquals(
            setOf("package", "digest", "timestamp", "sender", "conversation"),
            stored.keys().asSequence().toSet()
        )
        assertEquals("Riley", stored.getString("sender"))
        assertEquals("Riley", stored.getString("conversation"))
        assertEquals(labelled, openStore().read().pending.single())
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

    @Test
    fun inFlightBurstIsDurableAndDrainedByOneFollowUp() = runBlocking {
        val store = openStore()
        val batches = mutableListOf<List<Long>>()
        val start: suspend (List<NotificationWakeEvent>) -> String = { batch ->
            batches += batch.map { it.timestampMs }
            "run-${batches.size}"
        }
        val control = AutopilotControlState(enabled = true, armedTaskPrompt = "Reply")
        val firstPlan = AutopilotWakeRun.plan(control, event.packageName, null, now)
        val first = requireNotNull(store.receive(event, now, firstPlan is WakeRunPlan.Start))
        assertEquals("run-1", store.startPending(first, now, start))

        val recent = control.copy(lastRunAtMs = now)
        val second = event.copy(timestampMs = event.timestampMs + 1)
        val cooldown = AutopilotWakeRun.plan(recent, event.packageName, null, now + 1)
        assertEquals(WakeRunPlan.TooSoon, cooldown)
        val queued = requireNotNull(store.receive(second, now + 1, cooldown is WakeRunPlan.Start))
        assertNull(store.startPending(queued, now + 1, start))
        val pending = openStore().read().pending.single { it.timestampMs == second.timestampMs }
        assertEquals(true, pending.owedRun)
        assertNull(pending.handledByRun)
        assertNull(pending.handledAtMs)

        val burst = (1..(NotificationWakeStore.MAX_PENDING_WAKES + 1)).map { second.timestampMs + it }
        burst.forEach { store.receive(event.copy(timestampMs = it), now + 50, mayStart = false) }

        assertEquals("run-2", store.finishRun("run-1", now + 51, start))
        assertEquals(listOf(listOf(event.timestampMs), listOf(second.timestampMs) + burst), batches)
        val handled = openStore().read().pending.filter { it.handledByRun == "run-2" }
        assertEquals(batches[1], handled.map { it.timestampMs })
        assertEquals(setOf(now + 51), handled.map { it.handledAtMs }.toSet())
        assertEquals(false, handled.any { it.owedRun })

        assertNull(store.finishRun("run-2", now + 52, start))
        val idleAt = now + 53
        val idlePlan = AutopilotWakeRun.plan(control.copy(lastRunAtMs = now + 51), event.packageName, null, idleAt)
        val idle = requireNotNull(store.receive(event.copy(timestampMs = idleAt), idleAt, idlePlan is WakeRunPlan.Start))
        assertNull(store.startPending(idle, now + 53, start))
        assertEquals(2, batches.size)
    }

    @Test
    fun restartDrainsOwedWakeBehindStaleToken() = runBlocking {
        val owed = queueWakeBehindInterruptedRun()
        val restarted = openStore()
        val batches = mutableListOf<List<Long>>()
        val start: suspend (List<NotificationWakeEvent>) -> String = { batch ->
            batches += batch.map { it.timestampMs }
            "follow-up"
        }

        assertEquals("follow-up", restarted.resumePending(now + 2, { token ->
            assertEquals("interrupted", token)
            null
        }, start).startedToken)
        assertNull(restarted.finishRun("interrupted", now + 3, start))
        assertEquals("follow-up", restarted.read().activeRunToken)
        assertEquals("follow-up", restarted.read().pending.single { it.timestampMs == owed.timestampMs }.handledByRun)
        assertNull(restarted.finishRun("follow-up", now + 4, start))
        assertNull(restarted.read().activeRunToken)
        assertEquals(listOf(listOf(owed.timestampMs)), batches)
    }

    @Test
    fun recoveryFinishingAfterLoadDrainsOwedWakeOnce() = runBlocking {
        val owed = queueWakeBehindInterruptedRun()
        val restarted = openStore()
        val batches = mutableListOf<List<Long>>()
        val start: suspend (List<NotificationWakeEvent>) -> String = { batch ->
            batches += batch.map { it.timestampMs }
            "follow-up"
        }

        assertNull(restarted.resumePending(now + 2, { 1_000L }, start).startedToken)
        assertEquals("interrupted", restarted.read().activeRunToken)
        assertEquals(emptyList<List<Long>>(), batches)

        assertEquals("follow-up", restarted.finishRun("interrupted", now + 3, start))
        assertNull(restarted.finishRun("interrupted", now + 4, start))
        assertNull(restarted.finishRun("follow-up", now + 5, start))
        assertEquals(listOf(listOf(owed.timestampMs)), batches)
    }

    @Test
    fun deadProcessWithStaleRunningTaskDrainsTwoOwedWakesBeforeReturning() = runBlocking {
        val firstOwed = queueWakeBehindInterruptedRun()
        val secondOwed = firstOwed.copy(timestampMs = firstOwed.timestampMs + 1)
        val store = openStore()
        assertNotNull(store.receive(secondOwed, now + 2, mayStart = false))

        var task = BackgroundChatRun(
            token = "interrupted",
            sessionId = 1L,
            userMessageId = "original-message",
            userTimestamp = now,
            mode = "CHAT",
            scopePath = "",
            ownerUi = false,
            startedAtMs = now,
            updatedAtMs = now,
            eventTriggered = true,
        )
        var failures = 0
        val batches = mutableListOf<List<Long>>()
        val start: suspend (List<NotificationWakeEvent>) -> String = { batch ->
            assertEquals(BackgroundChatRun.STATE_FAILED, task.state)
            assertNull(store.read().activeRunToken)
            batches += batch.map { it.timestampMs }
            "follow-up"
        }

        val deadline = now + 90_000L
        fun resolve(token: String, at: Long): Long? {
            assertEquals(task.token, token)
            val resolved = AutopilotWakeRun.resolveActiveRun(
                task, at, processStartedAtMs = 0L,
                failInterrupted = { error("This run was started by the current process") },
                failInactive = { inactive ->
                    failures++
                    task = inactive.copy(state = BackgroundChatRun.STATE_FAILED)
                    task
                },
            )
            return if (resolved?.isTerminal == false) {
                AutopilotWakeRun.recheckDelayMs(resolved.updatedAtMs, at)
            } else {
                null
            }
        }

        assertNull(store.resumePending(deadline - 1, { resolve(it, deadline - 1) }, start).startedToken)
        assertEquals(BackgroundChatRun.STATE_RUNNING, task.state)
        assertEquals("follow-up",
            openStore().resumePending(deadline + 1, { resolve(it, deadline + 1) }, start).startedToken)
        assertEquals(BackgroundChatRun.STATE_FAILED, task.state)
        assertEquals(1, failures)
        assertNull(store.finishRun("interrupted", deadline + 1, start))
        assertEquals("follow-up", store.read().activeRunToken)
        assertEquals(listOf(firstOwed.timestampMs, secondOwed.timestampMs),
            store.read().pending.filter { it.handledByRun == "follow-up" }.map { it.timestampMs })
        assertEquals(emptyList<NotificationWakeEvent>(), store.read().pending.filter { it.owedRun })
        assertNull(store.finishRun("follow-up", deadline + 2, start))
        assertNull(store.resumePending(deadline + 3, { error("No active token expected") }, start).startedToken)
        assertEquals(listOf(listOf(firstOwed.timestampMs, secondOwed.timestampMs)), batches)
    }

    @Test
    fun handledHistoryStaysBoundedWhileOwedEventsSurvive() = runBlocking {
        val store = openStore()
        var ts = event.timestampMs
        repeat(NotificationWakeStore.MAX_HANDLED_WAKES * 3) {
            ts += 1
            val state = requireNotNull(store.receive(event.copy(timestampMs = ts), ts, mayStart = true))
            assertEquals("run-$ts", store.startPending(state, ts) { "run-$ts" })
            assertNull(store.finishRun("run-$ts", ts + 1) { error("No owed wake expected") })
        }

        val stored = store.read().pending
        assertEquals(NotificationWakeStore.MAX_HANDLED_WAKES + 1, stored.size)
        assertEquals(ts, stored.last().timestampMs)
        assertEquals("run-$ts", stored.last().handledByRun)
    }

    @Test
    fun anOwedEventOutlivesTheHandledHistoryLimit() = runBlocking {
        val store = openStore()
        var ts = event.timestampMs
        repeat(NotificationWakeStore.MAX_HANDLED_WAKES * 2) {
            ts += 1
            val state = requireNotNull(store.receive(event.copy(timestampMs = ts), ts, mayStart = true))
            store.startPending(state, ts) { "run-$ts" }
            store.finishRun("run-$ts", ts + 1) { null }
        }
        ts += 1
        val running = requireNotNull(store.receive(event.copy(timestampMs = ts), ts, mayStart = true))
        store.startPending(running, ts) { "still-running" }
        ts += 1
        assertNotNull(store.receive(event.copy(timestampMs = ts), ts, mayStart = false))

        val owed = store.read().pending.filter { it.owedRun }
        assertEquals(listOf(ts), owed.map { it.timestampMs })
        assertEquals(NotificationWakeStore.MAX_HANDLED_WAKES + 2, store.read().pending.size)
    }

    @Test
    fun aRunThatPredatesThisProcessIsInterruptedInsteadOfResumed() {
        val stale = BackgroundChatRun(
            token = "interrupted",
            sessionId = 1L,
            userMessageId = "original-message",
            userTimestamp = now,
            mode = "CHAT",
            scopePath = "",
            ownerUi = false,
            startedAtMs = now,
            updatedAtMs = now,
            eventTriggered = true,
        )
        var interrupted = 0
        val resolved = AutopilotWakeRun.resolveActiveRun(
            stale, now + 1_000L, processStartedAtMs = now + 500L,
            failInterrupted = { dead ->
                interrupted++
                dead.copy(state = BackgroundChatRun.STATE_FAILED)
            },
            failInactive = { error("An interrupted run must not wait for the inactivity window") },
        )

        assertEquals(1, interrupted)
        assertEquals(BackgroundChatRun.STATE_FAILED, resolved?.state)
        val live = AutopilotWakeRun.resolveActiveRun(
            stale.copy(updatedAtMs = now + 2_000L), now + 3_000L, processStartedAtMs = now + 500L,
            failInterrupted = { error("A run this process started must stay live") },
            failInactive = { error("Recent activity must stay live") },
        )
        assertEquals(BackgroundChatRun.STATE_RUNNING, live?.state)
    }

    @Test
    fun aLiveRunReportsWhenToRecheckInsteadOfStartingASecondRun() = runBlocking {
        val owed = queueWakeBehindInterruptedRun()
        val store = openStore()
        val start: suspend (List<NotificationWakeEvent>) -> String = { error("A live run must not start a second one") }

        val resume = store.resumePending(now + 2, { 60_000L }, start)

        assertNull(resume.startedToken)
        assertEquals(60_000L, resume.recheckInMs)
        assertEquals("interrupted", store.read().activeRunToken)
        assertEquals(true, store.read().pending.single { it.timestampMs == owed.timestampMs }.owedRun)
    }

    @Test
    fun recheckDelayWaitsOutTheInactivityWindowThenLooksAgainSoon() {
        val activity = 5_000L
        assertEquals(AutopilotWakeRun.INACTIVITY_LIMIT_MS + AutopilotWakeRun.RECHECK_GRACE_MS,
            AutopilotWakeRun.recheckDelayMs(activity, activity))
        assertEquals(30_000L + AutopilotWakeRun.RECHECK_GRACE_MS,
            AutopilotWakeRun.recheckDelayMs(activity, activity + 60_000L))
        assertEquals(AutopilotWakeRun.RECHECK_GRACE_MS,
            AutopilotWakeRun.recheckDelayMs(activity, activity + 500_000L))
    }

    private suspend fun queueWakeBehindInterruptedRun(): NotificationWakeEvent {
        val store = openStore()
        val first = requireNotNull(store.receive(event, now, mayStart = true))
        assertEquals("interrupted", store.startPending(first, now) { "interrupted" })
        val owed = event.copy(timestampMs = event.timestampMs + 1)
        assertNotNull(store.receive(owed, now + 1, mayStart = false))
        return owed
    }

    private fun recordWake() {
        val store = openStore()
        assertNotNull(store.recordMatch(store.read(), event, now))
    }

    private fun openStore() = NotificationWakeStore(snapshot::readBytes, snapshot::writeBytes)
}
