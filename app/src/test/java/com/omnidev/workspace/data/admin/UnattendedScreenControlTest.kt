package com.omnidev.workspace.data.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UnattendedScreenControlTest {

    private var stayAwake = 0
    private val writes = mutableListOf<Int>()
    private var charging = true

    private fun control(rung: CapabilityRung, acceptWrites: Boolean = true) = UnattendedScreenControl(
        lease = CapabilityLease(rung),
        isCharging = { charging },
        readStayAwake = { stayAwake },
        writeStayAwake = { value ->
            if (acceptWrites) { writes += value; stayAwake = value }
            acceptWrites
        },
        nowMs = { 1_000L }
    )

    @Test fun anOwnerOnChargerHoldsAndThenGivesTheDisplayBack() {
        stayAwake = 0
        val control = control(CapabilityRung.DEVICE_OWNER)

        val hold = control.begin()

        assertTrue("expected a hold, got $hold", hold is ScreenHold.Holding)
        assertEquals(0, (hold as ScreenHold.Holding).previousValue)
        assertEquals(1_000L + UnattendedScreenBudget.MAX_SCREEN_ON_MS, hold.untilMs)
        assertEquals(listOf(UnattendedScreenControl.STAY_AWAKE_CHARGING), writes)

        assertTrue(control.end())
        assertEquals("the previous value must be restored", 0, stayAwake)
    }

    @Test fun anAdminNeverTouchesTheOwnerPolicy() {
        val control = control(CapabilityRung.DEVICE_ADMIN)

        val hold = control.begin()

        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_NOT_OWNER), hold)
        assertTrue("no policy write may be attempted on the admin rung", writes.isEmpty())
        assertFalse("nothing was held, so there is nothing to release", control.end())
    }

    @Test fun theAppOnlyRungHasNoScreenEither() {
        val hold = control(CapabilityRung.APP_ONLY).begin()
        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_NOT_OWNER), hold)
        assertTrue(writes.isEmpty())
    }

    @Test fun anOwnerOffTheChargerDoesNotHold() {
        charging = false
        val hold = control(CapabilityRung.DEVICE_OWNER).begin()
        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_NOT_CHARGING), hold)
        assertTrue(writes.isEmpty())
    }

    @Test fun aRejectedWriteIsReportedNotSwallowed() {
        val hold = control(CapabilityRung.DEVICE_OWNER, acceptWrites = false).begin()
        assertEquals(ScreenHold.NotAvailable(UnattendedScreenControl.REASON_REJECTED), hold)
    }
}
