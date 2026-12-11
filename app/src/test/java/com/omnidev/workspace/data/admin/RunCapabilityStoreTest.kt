package com.omnidev.workspace.data.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RunCapabilityStoreTest {

    private var snapshot: String? = null
    private var clock = 1_000L

    private fun store() = RunCapabilityStore(
        readSnapshot = { snapshot },
        writeSnapshot = { snapshot = it },
        nowMs = { clock }
    )

    @Test fun aRunKeepsTheRungItUsed() {
        store().recordStart("run-1", CapabilityLease(CapabilityRung.DEVICE_ADMIN))
        clock = 2_000L
        store().recordEnd("run-1")

        val record = store().read("run-1")
        assertEquals("device_admin", record?.rung)
        assertEquals(1_000L, record?.startedAtMs)
        assertEquals(2_000L, record?.endedAtMs)
        assertNull("an unknown run has no record", store().read("run-2"))
    }

    @Test fun anInvalidTokenIsIgnored() {
        assertNull(store().recordStart("bad token", CapabilityLease(CapabilityRung.APP_ONLY)))
        assertNull(store().read("bad token"))
    }

    @Test fun onlyTheNewestRunsAreKept() {
        (1..RunCapabilityStore.MAX_RUNS + 3).forEach { index ->
            clock = index.toLong()
            store().recordStart("run-$index", CapabilityLease(CapabilityRung.APP_ONLY))
        }
        assertNull(store().read("run-1"))
        assertEquals("app_only", store().read("run-${RunCapabilityStore.MAX_RUNS + 3}")?.rung)
    }

    @Test fun theAwakeHoldOutcomeIsRecordedWithTheRun() {
        store().recordStart("run-3", CapabilityLease(CapabilityRung.DEVICE_ADMIN))
        store().recordAwake("run-3", "not_device_owner")
        assertEquals("not_device_owner", store().read("run-3")?.awakeHold)
        assertEquals("device_admin", store().read("run-3")?.rung)
    }
}
