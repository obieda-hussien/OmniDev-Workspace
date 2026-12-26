package com.omnidev.workspace.domain.taskstate

import com.omnidev.workspace.data.model.ToolCall
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A tool can run while the ledger records nothing, because both ends of the recording path used to
 * fail in silence: `requested` returned when no cycle was open, and `completed` returned when the call
 * had never been registered. These pin the rule that a run which cannot record says so.
 */
class TaskRunRecorderRecordingTest {
    private val call = ToolCall(
        "c1", "social_media_video",
        mapOf("action" to "play", "url" to "https://www.tiktok.com/@x/video/1")
    )

    private fun recorder(store: TaskStateStore, taskId: String) = TaskRunRecorder(
        store = store,
        taskId = taskId,
        sessionId = 1L,
        originalRequest = "افتح يوتيوب وابحث عن فيلم الافينجرز الجديد",
        parentTaskId = null,
        workerId = null,
        acceptance = emptyList(),
        resumed = false,
        effectOf = { com.omnidev.workspace.domain.taskstate.Effect.SIDE_EFFECT },
        awaitStartupRecovery = {}
    )

    /**
     * A store whose cycle cannot be opened. The real store refuses a cycle for a finished task, but
     * whether a particular transition lands is a fact about the engine, not about this rule - so the
     * failure is injected at the one call the rule depends on.
     */
    private class NoCycleStore(private val inner: TaskStateStore = InMemoryTaskStateStore()) :
        TaskStateStore by inner {
        override suspend fun beginCycle(taskId: String, stepId: String?, at: Long, eventKey: String): CycleRecord =
            throw TaskStateException("cycle storage unavailable")
    }

    @Test fun aCycleThatCannotBeOpenedIsReportedInsteadOfSwallowingTheCalls() = runBlocking {
        val store = NoCycleStore()
        val recorder = recorder(store, "t1")
        recorder.start("open youtube")
        recorder.beginTurn()
        recorder.requested(listOf(call))

        val note = recorder.recordingNote()
        assertTrue("a run that could not record must say so, got: $note", note != null)
        assertTrue(
            "and the sentence must be plain, with the error behind it: $note",
            note!!.startsWith("This run could not record what it did")
        )
        assertTrue("and the machine detail follows the sentence: $note", note.contains("Underlying:"))
        assertTrue(
            "and name the cause rather than the symptom: ${recorder.lastError}",
            recorder.lastError.orEmpty().contains("could not open a task cycle")
        )
    }

    @Test fun aHealthyRunReportsNothing() = runBlocking {
        val store = InMemoryTaskStateStore()
        val recorder = recorder(store, "t2")
        recorder.start("open youtube")
        recorder.beginTurn()
        recorder.requested(listOf(call))

        assertNull("a recorded batch leaves nothing to report: ${recorder.recordingNote()}", recorder.recordingNote())
    }
}
