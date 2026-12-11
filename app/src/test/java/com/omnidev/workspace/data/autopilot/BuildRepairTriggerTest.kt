package com.omnidev.workspace.data.autopilot

import org.junit.Assert.assertEquals
import org.junit.Test

class BuildRepairTriggerTest {

    @Test fun anExplicitFixWithADirectoryTakesTheRepairPath() {
        val decision = BuildRepairTrigger.decide("fix the build in /data/projects/omni and commit nothing")
        assertEquals(
            BuildRepairTrigger.Decision.Repair("fix the build", "/data/projects/omni"),
            decision
        )
    }

    @Test fun aFixWithoutADirectoryIsSkippedRatherThanGuessed() {
        val decision = BuildRepairTrigger.decide("fix the build when the notification comes in")
        assertEquals(
            BuildRepairTrigger.Decision.Skipped(BuildRepairTrigger.REASON_NO_DIRECTORY),
            decision
        )
    }

    @Test fun aDirectoryWithoutAFixRequestKeepsTheNormalPath() {
        val decision = BuildRepairTrigger.decide("look at /data/projects/omni and tell me what changed")
        assertEquals(BuildRepairTrigger.Decision.NotRequested, decision)
    }

    @Test fun mentioningTheBuildInPassingKeepsTheNormalPath() {
        assertEquals(
            BuildRepairTrigger.Decision.NotRequested,
            BuildRepairTrigger.decide("summarize the build pipeline of /data/projects/omni")
        )
        assertEquals(
            BuildRepairTrigger.Decision.NotRequested,
            BuildRepairTrigger.decide("the build is slow, remind me to look at /data/projects/omni")
        )
    }

    @Test fun theDirectoryIsReadWithoutThePunctuationAroundIt() {
        val decision = BuildRepairTrigger.decide("Please make the build pass in \"/data/projects/omni\".")
        assertEquals(
            BuildRepairTrigger.Decision.Repair("make the build pass", "/data/projects/omni"),
            decision
        )
    }

    @Test fun aNegatedFixNeverTakesTheRepairPath() {
        for (task in listOf(
            "do not fix the build in /data/projects/omni; only report the errors",
            "don't fix the build in /data/projects/omni",
            "never fix the build in /data/projects/omni",
            "skip the repair of the build in /data/projects/omni",
            "without fixing the build in /data/projects/omni, tell me what is wrong",
        )) {
            assertEquals(task, BuildRepairTrigger.Decision.NotRequested, BuildRepairTrigger.decide(task))
        }
    }

    @Test fun aRelativePathIsNotADirectory() {
        assertEquals(
            BuildRepairTrigger.Decision.Skipped(BuildRepairTrigger.REASON_NO_DIRECTORY),
            BuildRepairTrigger.decide("repair the build in projects/omni")
        )
    }
}
