package com.omnidev.workspace.data.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UnattendedScreenControlTest {

    private var stayAwake = 0
    private val writes = mutableListOf<Int>()
    private val saved = mutableListOf<ScreenHoldRecord?>()
    private val scheduled = mutableListOf<Pair<Long, () -> Unit>>()
    private var charging = true
    private var now = 1_000L
    private var processStart = 7L
    private var persisted: ScreenHoldRecord? = null

    private fun control(rung: CapabilityRung, acceptWrites: Boolean = true) = UnattendedScreenControl(
        lease = CapabilityLease(rung),
        isCharging = { charging },
        readStayAwake = { stayAwake },
        writeStayAwake = { value ->
            if (acceptWrites) { writes += value; stayAwake = value }
            acceptWrites
        },
        nowMs = { now },
        processStartedAtMs = { processStart },
        loadHeld = { persisted },
        saveHeld = { record -> persisted = record; saved += record },
        scheduleRestore = { delayMs, restore -> scheduled += delayMs to restore },
    )

    @Test fun anOwnerOnChargerHoldsAndThenGivesTheDisplayBack() {
        stayAwake = 0
        val control = control(CapabilityRung.DEVICE_OWNER)

        val hold = control.begin("run-a")

        assertTrue("expected a hold, got $hold", hold is ScreenHold.Holding)
        assertEquals(0, (hold as ScreenHold.Holding).previousValue)
        assertEquals(now + UnattendedScreenBudget.MAX_SCREEN_ON_MS, hold.untilMs)
        assertEquals(listOf(UnattendedScreenControl.STAY_AWAKE_CHARGING), writes)
        assertEquals("the hold must be written down so a dead process can undo it", "run-a", persisted?.token)

        assertTrue(control.end("run-a"))
        assertEquals("the previous value must be restored", 0, stayAwake)
        assertNull(persisted)
    }

    @Test fun anAdminNeverTouchesTheOwnerPolicy() {
        val control = control(CapabilityRung.DEVICE_ADMIN)

        val hold = control.begin("run-a")

        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_NOT_OWNER), hold)
        assertTrue("no policy write may be attempted on the admin rung", writes.isEmpty())
        assertFalse("nothing was held, so there is nothing to release", control.end("run-a"))
    }

    @Test fun theAppOnlyRungHasNoScreenEither() {
        val hold = control(CapabilityRung.APP_ONLY).begin("run-a")
        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_NOT_OWNER), hold)
        assertTrue(writes.isEmpty())
    }

    @Test fun anOwnerOffTheChargerDoesNotHold() {
        charging = false
        val hold = control(CapabilityRung.DEVICE_OWNER).begin("run-a")
        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_NOT_CHARGING), hold)
        assertTrue(writes.isEmpty())
    }

    @Test fun aRejectedWriteIsReportedNotSwallowed() {
        val hold = control(CapabilityRung.DEVICE_OWNER, acceptWrites = false).begin("run-a")
        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_REJECTED), hold)
    }

    @Test fun anotherRunsFinishCannotReleaseThisHold() {
        stayAwake = 0
        val control = control(CapabilityRung.DEVICE_OWNER)
        control.begin("unattended-run")

        assertFalse("an unrelated chat must not end another run's hold", control.end("chat-run"))
        assertEquals(listOf(UnattendedScreenControl.STAY_AWAKE_CHARGING), writes)
        assertEquals(UnattendedScreenControl.STAY_AWAKE_CHARGING, stayAwake)

        assertTrue(control.end("unattended-run"))
        assertEquals(0, stayAwake)
    }

    @Test fun theDeadlineGivesTheDisplayBackWhileTheRunIsStillGoing() {
        stayAwake = 0
        val control = control(CapabilityRung.DEVICE_OWNER)
        control.begin("run-a")
        assertEquals("one deadline timer per hold", 1, scheduled.size)
        assertEquals(UnattendedScreenBudget.MAX_SCREEN_ON_MS, scheduled.single().first)

        now += UnattendedScreenBudget.MAX_SCREEN_ON_MS
        scheduled.single().second()

        assertEquals("the ceiling must not depend on the run finishing", 0, stayAwake)
        assertNull(persisted)
        assertFalse("the run cannot give back a hold the deadline already took", control.end("run-a"))
    }

    @Test fun aHoldLeftByADeadProcessIsRestoredOnStart() {
        stayAwake = UnattendedScreenControl.STAY_AWAKE_CHARGING
        persisted = ScreenHoldRecord(
            token = "dead-run",
            previousValue = 0,
            untilMs = now + 60_000L,
            processStartMs = processStart - 1,
        )

        control(CapabilityRung.DEVICE_OWNER).recoverStaleHold()

        assertEquals("the screen must come back after the owner process died", 0, stayAwake)
        assertNull(persisted)
        assertEquals(listOf(0), writes)
    }

    @Test fun aLiveHoldFromThisProcessIsAdoptedSoItsRunCanEndIt() {
        stayAwake = UnattendedScreenControl.STAY_AWAKE_CHARGING
        persisted = ScreenHoldRecord(
            token = "run-a",
            previousValue = 0,
            untilMs = now + 60_000L,
            processStartMs = processStart,
        )
        val control = control(CapabilityRung.DEVICE_OWNER)

        control.recoverStaleHold()
        assertEquals("a live hold must not be restored early", UnattendedScreenControl.STAY_AWAKE_CHARGING, stayAwake)

        assertTrue(control.end("run-a"))
        assertEquals(0, stayAwake)
    }
}
