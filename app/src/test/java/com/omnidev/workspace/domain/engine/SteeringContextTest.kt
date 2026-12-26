package com.omnidev.workspace.domain.engine

import com.omnidev.workspace.domain.engine.completion.CompletionContract
import com.omnidev.workspace.domain.engine.completion.FinishRuntime
import com.omnidev.workspace.domain.engine.completion.RunState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A mid-run correction used to reach the model three times: as the user's message, woven into the goal
 * text that RUN STATE printed after the original request, and again as a "Runtime continuation" message
 * with its own boilerplate. A model handed the same instruction three ways answers by restating itself,
 * which is what the recording of the YouTube run showed.
 *
 * These pin the assembled request instead: the original once, the correction once, the supersede rule once.
 */
class SteeringContextTest {
    private val original = "Open YouTube and search for the new Avengers film"
    private val correction = "Also fix the login crash after the search finishes"

    @Test fun aCorrectionAppearsOnceInTheObjectiveAndCarriesNoBoilerplate() {
        val steering = RunSteering()
        steering.submit(correction)
        val objective = steering.objective(original, steering.revision)
        assertEquals(1, Regex(Regex.escape(correction)).findAll(objective).count())
        assertEquals(1, Regex(Regex.escape(original)).findAll(objective).count())
        assertFalse(objective, objective.contains("Continue the same task"))
        assertFalse(objective, objective.contains("User follow-up #"))
    }

    @Test fun runStatePrintsTheOriginalOnceAndTheCorrectionOnce() {
        val ledger = RunEvidenceLedger("run-steering", null)
        val state = RunState(original, ledger)
        state.steer(listOf(correction))
        state.goal = "$original\n\n$correction"
        val rendered = state.render()
        assertEquals(rendered, 1, Regex(Regex.escape(original)).findAll(rendered).count())
        assertEquals(rendered, 1, Regex(Regex.escape(correction)).findAll(rendered).count())
        assertTrue(rendered, rendered.contains("supersedes conflicting parts of the original request"))
    }

    /**
     * A guard, not a regression: this passes on the head that carried the bug too, because its original is
     * itself a directive, so asksOnly was already false and the concatenation raised the bar. It pins that a
     * directive original still raises; [aQuestionThatIsThenCorrectedWithWorkRaisesTheImplementationBar] is the
     * regression for the bar being read off the correction.
     */
    @Test fun aCorrectionThatAddsWorkStillRaisesTheContract() {
        val runtime = FinishRuntime.create(
            null, "explain what Foo.kt does",
            IntentClassifier.TaskSignals(6, 0.4f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1),
            isWorker = false, toolsAvailable = true, modelId = "test-model", enableModelProfiles = false
        )
        assertFalse(runtime.contract.requiresImplementation)
        runtime.setGoal("$original\n\n$correction", listOf(correction))
        assertTrue(runtime.contract.requiresImplementation)
    }

    /**
     * The bar is read off the correction, not off the original restated around it. A run that opens as a
     * question and is then told to fix something must demand a non-read action: the question check is
     * anchored to the opening words, so reading it off the concatenation kept the whole run at
     * "reads are enough" while the user was asking for a change.
     */
    @Test fun aQuestionThatIsThenCorrectedWithWorkRaisesTheImplementationBar() {
        val runtime = FinishRuntime.create(
            null, "explain what Foo.kt does",
            IntentClassifier.TaskSignals(6, 0.4f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1),
            isWorker = false, toolsAvailable = true, modelId = "test-model", enableModelProfiles = false
        )
        assertFalse(runtime.contract.requiresImplementation)
        runtime.setGoal("explain what Foo.kt does\n\n$correction", listOf(correction))
        assertTrue(runtime.contract.requiresImplementation)
        // The checks still run against the whole objective; only the bar is read off the correction.
        assertEquals("explain what Foo.kt does\n\n$correction", runtime.currentGoal)
    }

    @Test fun aProhibitionStillDoesNotRaiseTheBar() {
        val runtime = FinishRuntime.create(
            null, "explain what Foo.kt does",
            IntentClassifier.TaskSignals(6, 0.4f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 0f, 1),
            isWorker = false, toolsAvailable = true, modelId = "test-model", enableModelProfiles = false
        )
        runtime.setGoal("explain what Foo.kt does\n\ndon't change anything", listOf("don't change anything"))
        assertFalse(runtime.contract.requiresImplementation)
    }

    /** A correction is joined with newlines, so a directive on the next line has to count as a directive. */
    @Test fun aDirectiveOnTheNextLineTurnsAQuestionIntoWork() {
        assertTrue(CompletionContract.asksOnly("explain what Foo.kt does"))
        assertFalse(CompletionContract.asksOnly("explain what Foo.kt does\n\nFix it."))
    }
}
