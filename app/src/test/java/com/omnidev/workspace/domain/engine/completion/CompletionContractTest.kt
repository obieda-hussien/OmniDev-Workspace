package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.domain.engine.IntentClassifier
import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import com.omnidev.workspace.domain.taskstate.TaskResumeMetadata
import org.junit.Assert.*
import org.junit.Test

/**
 * The completion bar is one immutable contract per run: built from this turn's request, rendered to the
 * model every turn, and only read by the gate and the verifier. These tests pin the three ways it used to
 * be lost: a run steered to finish having only read, a bar that changes between turns, and a second
 * authority deciding the same requirement.
 */
class CompletionContractTest {
    private fun signals(executionIntent: Float = 0f, mutationIntent: Float = 0f, conversationalIntent: Float = 0f) =
        IntentClassifier.TaskSignals(
            wordCount = 6, executionIntent = executionIntent, conversationalIntent = conversationalIntent,
            mutationIntent = mutationIntent, codeIntent = 0f, deviceIntent = 0f, researchIntent = 0f,
            verificationIntent = 0f, parallelism = 0f, breadth = 0f, structuralComplexity = 0f, domainCount = 1
        )

    private fun ledgerWith(vararg calls: Triple<String, String, Map<String, String>>): RunEvidenceLedger {
        val ledger = RunEvidenceLedger("run-contract", null)
        calls.forEach { (id, tool, args) ->
            ledger.record(ToolCall(id, tool, args), ToolCallResult(id, tool, "result", false))
        }
        return ledger
    }

    @Test fun `an implementation run is told its bar before the first finish attempt`() {
        val runtime = FinishRuntime.create(
            null, "fix the bug in Foo.kt", signals(executionIntent = 0.72f, mutationIntent = 0.48f),
            isWorker = false, toolsAvailable = true, modelId = "test-model", enableModelProfiles = false
        )
        assertTrue(runtime.contract.requiresImplementation)
        assertEquals(CompletionContract.RequiredVerification.ACTION_LANDED, runtime.contract.requiredVerification)

        val ledger = ledgerWith(Triple("c1", "read_file", mapOf("path" to "/p/Foo.kt")))
        val state = RunState("fix the bug in Foo.kt", ledger, emptyList(), true, contract = runtime.contract)
        // Reading the file is not the work. Steering to finish here is how a run stopped short.
        assertTrue(state.nextAction().contains("must change something"))
        assertTrue(state.render().contains("COMPLETION CONTRACT"))
        assertTrue(state.render().contains("non-read action"))
    }

    @Test fun `a run that must only read is never steered into a change`() {
        val runtime = FinishRuntime.create(
            null, "read /p/Notes.kt and explain it", signals(executionIntent = 0.72f),
            isWorker = false, toolsAvailable = true, modelId = "test-model", enableModelProfiles = false
        )
        assertTrue(runtime.contract.requiresToolExecution)
        assertFalse(runtime.contract.requiresImplementation)
        assertEquals(CompletionContract.RequiredVerification.TOOL_SUCCESS, runtime.contract.requiredVerification)

        val ledger = ledgerWith(Triple("c1", "read_file", mapOf("path" to "/p/Notes.kt")))
        val state = RunState("read /p/Notes.kt and explain it", ledger, emptyList(), true, contract = runtime.contract)
        assertFalse(state.nextAction().contains("must change something"))
    }

    @Test fun `a resumed run keeps the bar it started with`() {
        val started = RunIdentity(
            runId = "task-1", acceptance = listOf("the fix is in Foo.kt"),
            requireExecution = true, taskKind = TaskKind.IMPLEMENTATION
        )
        val policy = FinalizationPolicy.of(CompletionContract.forRun("fix Foo.kt", signals(0.72f, 0.48f), false, true, started))
        assertTrue(policy.requireAction)

        val stored = TaskResumeMetadata.encode(started, policy)
        assertEquals(true, TaskResumeMetadata.requiresImplementation(stored))
        assertEquals(TaskKind.IMPLEMENTATION, TaskResumeMetadata.taskKind(stored))

        // The resume turn is usually a short instruction that scores as chat. The stored decision wins.
        val resumed = RunIdentity(
            runId = "task-1", requireExecution = TaskResumeMetadata.requireExecution(stored),
            requiresImplementation = TaskResumeMetadata.requiresImplementation(stored),
            taskKind = TaskResumeMetadata.taskKind(stored), forceFinishProtocol = TaskResumeMetadata.forceFinishProtocol(stored)
        )
        val contract = CompletionContract.forRun("continue", signals(), false, true, resumed)
        assertTrue(contract.enforce)
        assertTrue(contract.requiresImplementation)
        assertEquals(CompletionContract.RequiredVerification.ACTION_LANDED, contract.requiredVerification)
    }

    @Test fun `a stored read-only decision is not upgraded into a change`() {
        val stored = RunIdentity(requireExecution = true, requiresImplementation = false, taskKind = TaskKind.GENERAL)
        val contract = CompletionContract.forRun("go ahead", signals(executionIntent = 0.9f), false, true, stored)
        assertTrue(contract.requiresToolExecution)
        assertFalse(contract.requiresImplementation)
    }

    @Test fun `the verifier evaluates the contract and adds no requirement of its own`() {
        val read = RunEvidenceLedger("run-verify", null)
        read.record(ToolCall("c1", "read_file", mapOf("path" to "/p/Foo.kt")), ToolCallResult("c1", "read_file", "class Foo", false))
        val evidence = read.snapshot()
        val claim = FinishRequest(FinishStatus.COMPLETED, "done", evidenceIds = listOf("c1"))

        val needsChange = FinishVerifier.evaluate(
            VerificationContext("run-verify", null, evidence, CompletionContract.fromFlags(true, true)), claim
        )
        assertFalse(needsChange.accepted)
        assertTrue(needsChange.problems.any { it.contains("only read") || it.contains("did not land") })

        val readsAreEnough = FinishVerifier.evaluate(
            VerificationContext("run-verify", null, evidence, CompletionContract.fromFlags(true, false)), claim
        )
        assertTrue(readsAreEnough.accepted)
    }
}
