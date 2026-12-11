package com.omnidev.workspace.data.admin

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RunCapabilityRepairRecordTest {

    private var snapshot: String? = null
    private var clock = 1_000L

    private fun store() = RunCapabilityStore(
        readSnapshot = { snapshot },
        writeSnapshot = { snapshot = it },
        nowMs = { clock },
    )

    @Test fun theRepairRunRecordsItsTriggerDirectoryAndOutcome() {
        store().recordStart("repair-a", CapabilityLease(CapabilityRung.DEVICE_ADMIN))
        store().recordRepair("repair-a", "fix the build", "/data/projects/omni")

        val started = store().read("repair-a")
        assertEquals("fix the build @ /data/projects/omni", started?.repair)
        assertEquals("", started?.repairOutcome)

        clock = 2_000L
        store().recordRepairOutcome("repair-a", "Build passed after 2 attempt(s).", "M app/Foo.kt")

        val ended = store().read("repair-a")
        assertEquals("Build passed after 2 attempt(s).", ended?.repairOutcome)
        assertEquals("M app/Foo.kt", ended?.changedFiles)
        assertEquals(2_000L, ended?.endedAtMs)
    }

    @Test fun aSkippedRepairSaysWhy() {
        store().recordStart("run-b", CapabilityLease(CapabilityRung.APP_ONLY))
        store().recordRepair("run-b", "skipped", "no_target_directory")

        assertEquals("skipped @ no_target_directory", store().read("run-b")?.repair)
    }

    @Test fun aRepairWithoutAnOutcomeCountsAsRunningOnlyWhileItIsYoung() {
        store().recordStart("repair-b", CapabilityLease(CapabilityRung.APP_ONLY))
        store().recordRepair("repair-b", "fix the build", "/p")

        assertTrue(store().repairRunning("repair-b", 1_000L + 60_000L, maxAgeMs = 30 * 60_000L))
        assertFalse(store().repairRunning("repair-b", 1_000L + 31 * 60_000L, maxAgeMs = 30 * 60_000L))

        store().recordRepairOutcome("repair-b", "Build passed after 1 attempt(s).", "")
        assertFalse(store().repairRunning("repair-b", 1_000L + 60_000L, maxAgeMs = 30 * 60_000L))
    }

    @Test fun anUnknownRunIsNotInvented() {
        assertNull(store().recordRepair("repair-x", "fix the build", "/p"))
        assertNull(store().recordRepairOutcome("repair-x", "done", ""))
    }
}
