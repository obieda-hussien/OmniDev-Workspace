package com.omnidev.workspace.data.autopilot

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadlessRunStarterTest {
    @Test
    fun buildsPromptFromOnlyStandingTaskAndEventSummary() {
        assertEquals(
            "Update my local notes.\n\nEvent: Notification received",
            HeadlessRunStarter.buildPrompt("Update my local notes.", "Notification received")
        )
    }

    @Test
    fun capsTaskAndEventIndependently() {
        val prompt = HeadlessRunStarter.buildPrompt("t".repeat(20_000), "e".repeat(2_000))

        assertTrue(prompt.length <= 4_169)
        assertTrue(prompt.startsWith("tt"))
        assertTrue(prompt.endsWith("ee"))
        assertTrue("\n\nEvent: " in prompt)
    }

    @Test
    fun ignoresAdditionalEventLines() {
        assertEquals(
            "Review the event.\n\nEvent: Notification received",
            HeadlessRunStarter.buildPrompt("Review the event.", "Notification received\nPrivate text")
        )
    }

    @Test
    fun theRunIsToldWhichStepsItsTaskAllows() {
        assertEquals(
            "\n\nWhat this task allows: delete files. Anything else irreversible is refused and reported.",
            HeadlessRunStarter.authorityLine("Clean up the old build files")
        )
        assertEquals(
            "\n\nWhat this task allows: nothing that deletes, changes, runs or spends. " +
                "A step like that is refused and reported.",
            HeadlessRunStarter.authorityLine("Watch the reports folder and stay quiet")
        )
    }

    @Test
    fun blankTaskRefusesToStartBeforeAccessingAndroid() = runTest {
        assertEquals("", HeadlessRunStarter.buildPrompt(" \n\t", "Notification received"))
        assertNull(HeadlessRunStarter.start(null, " \n\t", "Notification received") {
            error("A blank task must not access the application context")
        })
    }
}
