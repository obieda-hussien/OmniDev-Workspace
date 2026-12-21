package com.omnidev.workspace.data.autopilot

import com.omnidev.workspace.domain.autopilot.NotificationWatchPolicy
import com.omnidev.workspace.domain.autopilot.NotificationWatchRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A dozing phone delivers notifications minutes late. Those events are judged and marked late
 * instead of being dropped, and the window is one configurable value.
 */
class LateWakeWindowTest {
    private val pkg = "com.whatsapp"
    private val key = "a".repeat(64)
    private val started = 1_000_000L
    private val rule = NotificationWatchRule(pkg, key, started)
    private val event = started + 1_000L

    @Test
    fun anEventSevenMinutesLateIsStillJudged() {
        val now = event + 7 * 60_000L
        assertNotNull(NotificationWatchPolicy.match(rule, pkg, key, event, now))
    }

    @Test
    fun theWindowIsTheOnlyThingThatDropsAnEvent() {
        val now = event + 20 * 60_000L
        assertNull(NotificationWatchPolicy.match(rule, pkg, key, event, now, maxEventAgeMs = 15 * 60_000L))
        assertNotNull(NotificationWatchPolicy.match(rule, pkg, key, event, now, maxEventAgeMs = 30 * 60_000L))
    }

    @Test
    fun latenessIsMeasuredPastOnTimeDelivery() {
        assertEquals(0L, NotificationWatchPolicy.latenessMs(event, event + 30_000L))
        assertEquals(0L, NotificationWatchPolicy.latenessMs(event, event + NotificationWatchPolicy.ON_TIME_MS))
        assertEquals(
            5 * 60_000L,
            NotificationWatchPolicy.latenessMs(event, event + NotificationWatchPolicy.ON_TIME_MS + 5 * 60_000L)
        )
        assertEquals(0L, NotificationWatchPolicy.latenessMs(0L, event))
    }

    @Test
    fun theWindowIsClampedToWhatThePanelOffers() {
        assertEquals(1, AutopilotControlState.clampWindowMinutes(0))
        assertEquals(120, AutopilotControlState.clampWindowMinutes(999))
        assertEquals(15, AutopilotControlState.DEFAULT_EVENT_WINDOW_MINUTES)
        assertEquals(30, AutopilotControlState.clampWindowMinutes(30))
    }

    @Test
    fun aLateWakeKeepsItsLatenessThroughTheStore() {
        var snapshot: String? = null
        val store = NotificationWakeStore({ snapshot?.toByteArray() }, { snapshot = it.toString(Charsets.UTF_8) })
        store.save(NotificationWakeState(rule))
        val late = NotificationWakeEvent(pkg, key, event, lateByMs = 7 * 60_000L)
        assertNotNull(store.recordMatch(store.read(), late, event + 8 * 60_000L))

        val saved = NotificationWakeStore({ snapshot?.toByteArray() }, { snapshot = it.toString(Charsets.UTF_8) })
        assertEquals(7 * 60_000L, saved.read().pending.single().lateByMs)
    }
}
