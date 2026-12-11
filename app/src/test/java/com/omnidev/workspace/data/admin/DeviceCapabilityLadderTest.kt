package com.omnidev.workspace.data.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceCapabilityLadderTest {

    @Test fun ownerIsTheHighestRung() {
        val lease = CapabilityLease(DeviceCapabilityLadder.rungFor(isDeviceOwner = true, isAdminActive = true))
        assertEquals(CapabilityRung.DEVICE_OWNER, lease.rung)
        assertTrue(lease.allowsOwnerPolicy)
        assertTrue(lease.allowsAdminPolicy)
    }

    @Test fun anAdminIsNeverTreatedAsAnOwner() {
        val lease = CapabilityLease(DeviceCapabilityLadder.rungFor(isDeviceOwner = false, isAdminActive = true))
        assertEquals(CapabilityRung.DEVICE_ADMIN, lease.rung)
        assertFalse("owner-only calls throw on API 29+ for a plain admin", lease.allowsOwnerPolicy)
        assertTrue(lease.allowsAdminPolicy)
    }

    @Test fun neitherFallsBackToTheAppLevelRung() {
        val lease = CapabilityLease(DeviceCapabilityLadder.rungFor(isDeviceOwner = false, isAdminActive = false))
        assertEquals(CapabilityRung.APP_ONLY, lease.rung)
        assertFalse(lease.allowsOwnerPolicy)
        assertFalse(lease.allowsAdminPolicy)
    }

    @Test fun theLabelRoundTripsForRunRecords() {
        CapabilityRung.entries.forEach { rung ->
            val lease = CapabilityLease(rung)
            assertEquals(lease, CapabilityLease.fromLabel(lease.label))
        }
        assertNull(CapabilityLease.fromLabel("something else"))
    }
}
