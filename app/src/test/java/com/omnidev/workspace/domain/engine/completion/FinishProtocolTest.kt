package com.omnidev.workspace.domain.engine.completion

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.model.AIModel
import com.omnidev.workspace.data.model.ModelProvider
import com.omnidev.workspace.domain.engine.IterationPlan
import com.omnidev.workspace.domain.engine.RuntimeBackendLedger
import com.omnidev.workspace.domain.engine.ContextCompressor
import com.omnidev.workspace.domain.engine.IntentClassifier
import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import org.junit.Assert.*
import org.junit.Test

class FinishProtocolTest {
    private val identity = RunIdentity(runId = "run-test", workerId = null)
    private val action = FinalizationPolicy(enforce = true, requireExecution = true)

    private class Rig(val identity: RunIdentity, val policy: FinalizationPolicy, acceptance: List<String> = emptyList()) {
        val ledger = RunEvidenceLedger(identity.runId, identity.workerId)
        val state = RunState("fix the bug in Foo.kt", ledger, acceptance, policy.requireExecution)
        val gate = FinishGate(ledger, state, policy, identity)
        fun run(id: String, tool: String, args: Map<String, String>, out: String, error: Boolean = false) =
            ledger.record(ToolCall(id, tool, args), ToolCallResult(id, tool, out, error))
        fun finish(vararg kv: Pair<String, String>) = gate.explicit(ToolCall("fin", FinishTool.NAME, kv.toMap()), "")
    }

    private fun rig(acceptance: List<String> = emptyList(), policy: FinalizationPolicy = action) = Rig(identity, policy, acceptance)

    private fun signals(
        wordCount: Int = 1,
        executionIntent: Float = 0f,
        conversationalIntent: Float = 0f,
        mutationIntent: Float = 0f,
        codeIntent: Float = 0f,
        deviceIntent: Float = 0f,
        researchIntent: Float = 0f,
        verificationIntent: Float = 0f,
        parallelism: Float = 0f,
        breadth: Float = 0f,
        structuralComplexity: Float = 0f,
        domainCount: Int = 0
    ) = IntentClassifier.TaskSignals(
        wordCount, executionIntent, conversationalIntent, mutationIntent, codeIntent, deviceIntent,
        researchIntent, verificationIntent, parallelism, breadth, structuralComplexity, domainCount
    )

    @Test fun `README completion uses the corrected repository and normalized read arguments`() {
        val r = rig()
        r.state.goal = "Ignore https://github.com/old/project; explain the README of https://github.com/new/project"
        val args = mapOf("action" to " Read_File ", "path" to " /README.md/ ")
        r.run("old", "github_manager", args + ("repo" to "old/project"), "Old README content")
        assertTrue(r.gate.implicit("Here is the README explanation") is GateResult.Reject)
        r.run("new", "github_manager", args + ("repo" to " New/Project "), "New README content")
        val result = r.gate.implicit("Here is the README explanation") as GateResult.Publish
        assertEquals(FinishStatus.COMPLETED, result.status)
        assertTrue(result.report.verified)
    }

    @Test fun `egyptian_kollo_requires_same_readme_coverage_as_bilkamal_and_whole`() {
        val r = rig()
        r.state.goal = "اقرأ README كله من https://github.com/example/project"
        val args = mapOf("repo" to "example/project", "path" to "README.md", "action" to "read_file")
        val revision = "File SHA-256: " + "c".repeat(64) + "\n"
        r.run("first", "github_manager", args, revision + "1: Intro\n[Partial file; next start_line=2]")
        assertTrue(r.gate.implicit("ملخص README") is GateResult.Reject)
        r.run("second", "github_manager", args + ("start_line" to "2"), revision + "2: End\n[End of file]")
        assertTrue(r.gate.implicit("ملخص README") is GateResult.Publish)
    }

    @Test fun `integration wording does not imply whole README coverage`() {
        val r = rig()
        r.state.goal = "اشرح README عن التكامل في https://github.com/example/project"
        val args = mapOf("repo" to "example/project", "path" to "README.md", "action" to "read_file")
        val revision = "File SHA-256: " + "d".repeat(64) + "\n"
        r.run("full", "github_manager", args, revision + "1: Integration overview\n[End of file]")
        assertTrue(r.gate.implicit("ملخص عن التكامل") is GateResult.Publish)
    }

    @Test fun `detailed README requires contiguous pages through EOF`() {
        val r = rig()
        r.state.goal = "Explain the README of https://github.com/example/project in detail"
        val args = mapOf("repo" to "example/project", "path" to "README.md", "action" to "read_file")
        val revision = "File SHA-256: ${"a".repeat(64)}\n"
        r.run("first", "github_manager", args, revision + "1: Intro\n2: Detail\n[Partial file; next start_line=3]")
        r.run("skip", "github_manager", args + ("start_line" to "4"), revision + "4: End\n[End of file]")
        assertTrue(r.gate.implicit("Full explanation") is GateResult.Reject)
        val differentRevision = "File SHA-256: ${"b".repeat(64)}\n"
        r.run("changed", "github_manager", args + ("start_line" to "3"), differentRevision + "3: Changed\n[End of file]")
        assertTrue(r.gate.implicit("Full explanation") is GateResult.Reject)
        r.run("second", "github_manager", args + ("start_line" to "3"), revision + "3: End\n[End of file]")
        r.run("reread", "github_manager", args, revision + "1: Intro\n[Partial file; next start_line=2]")
        assertTrue(r.gate.implicit("Full explanation") is GateResult.Publish)
    }

    @Test fun `finish_rejects_successful_evidence_for_wrong_target`() {
        val r = Rig(identity, FinalizationPolicy(true, true), listOf("Read A.txt"))
        r.run("wrong", "read_file", mapOf("path" to "/workspace/B.txt"), "contents of B")
        assertTrue(r.finish("status" to "completed", "summary" to "read the file", "criteria" to "A1 => wrong") is GateResult.Reject)
        r.run("right", "read_file", mapOf("path" to "/workspace/A.txt"), "contents of A")
        val accepted = r.finish("status" to "completed", "summary" to "read the file", "criteria" to "A1 => right")
        assertTrue(accepted is GateResult.Publish && accepted.report.verified)
    }

    @Test fun `read and open the file criteria bind to the requested path`() {
        for (criterion in listOf("Read the file A.txt", "Open the file src/main/Foo.kt")) {
            val path = if (criterion.contains("A.txt")) "/workspace/A.txt" else "/workspace/src/main/Foo.kt"
            val r = Rig(identity, FinalizationPolicy(true, true), listOf(criterion))
            r.run("wrong", "read_file", mapOf("path" to "/workspace/Other.kt"), "unrelated")
            assertTrue(r.finish("status" to "completed", "summary" to "read", "criteria" to "A1 => wrong") is GateResult.Reject)
            r.run("right", "read_file", mapOf("path" to path), "file contents")
            val accepted = r.finish("status" to "completed", "summary" to "read", "criteria" to "A1 => right")
            assertTrue(accepted is GateResult.Publish && accepted.report.verified)
        }
    }

    @Test fun `required file content uses exact typed lines and ignores display snippets`() {
        val criterion = "Read A.txt containing 'RELEASE=1.0'"
        fun runCase(id: String, output: String): GateResult {
            val r = Rig(identity, FinalizationPolicy(true, true), listOf(criterion))
            r.run(id, "read_file", mapOf("path" to "/workspace/A.txt"), output)
            return r.finish("status" to "completed", "summary" to "read", "criteria" to "A1 => $id")
        }

        // The exact value on the first content line is valid.
        val firstLine = runCase("first", "RELEASE=1.0")
        assertTrue(firstLine is GateResult.Publish && firstLine.report.verified)

        // A negative search message is not the file's content.
        assertTrue(runCase("negative", "No matching line: RELEASE=1.0 was not found.") is GateResult.Reject)

        // Numeric suffixes are part of the value, not an ignorable substring.
        assertTrue(runCase("near", "RELEASE=1.01") is GateResult.Reject)

        // A matching line after a user-facing file header is still parsed as file content.
        val secondLine = runCase("second", "File A.txt:\nOTHER=0\nRELEASE=1.0")
        assertTrue(secondLine is GateResult.Publish && secondLine.report.verified)
        val wrappedPage = runCase(
            "wrapped",
            "GitHub GET /repos/example/repo/contents/A.txt → HTTP 200\n" +
                "Account: @reviewer\nFile SHA-256: " + "a".repeat(64) +
                "\n1: OTHER=0\n2: RELEASE=1.0\n[End of file]"
        )
        assertTrue(wrappedPage is GateResult.Publish && wrappedPage.report.verified)
        assertTrue(runCase("wrong-header", "File B.txt:\nRELEASE=1.0") is GateResult.Reject)

        // A bounded partial read that does not include the value is inconclusive, never proof of absence.
        val partial = Rig(identity, FinalizationPolicy(true, true), listOf(criterion))
        partial.run("partial", "read_file", mapOf("path" to "/workspace/A.txt"),
            "OTHER=0\n[Partial file; next start_line=2]")
        assertTrue(partial.ledger.readContentEvidenceByCiteId().getValue("partial").truncated)
        assertTrue(partial.finish(
            "status" to "completed", "summary" to "read", "criteria" to "A1 => partial"
        ) is GateResult.Reject)

        val workerIdentity = RunIdentity(runId = "run-worker-content", workerId = "worker-content")
        val workerRig = Rig(workerIdentity, FinalizationPolicy(true, true), listOf(criterion))
        workerRig.run("worker-read", "read_file", mapOf("path" to "/workspace/A.txt"),
            "File A.txt:\nOTHER=0\nRELEASE=1.0")
        val worker = workerRig.finish(
            "status" to "completed", "summary" to "read", "criteria" to "A1 => worker-read"
        ) as GateResult.Publish
        assertTrue(WorkerEvidenceReview.review(
            worker.report, expectedWorkerId = "worker-content", taskCriteria = listOf(criterion),
            requireExecution = true, legacyToolEvidencePresent = true
        ).accepted)
        val tampered = worker.report.copy(readContentEvidence = worker.report.readContentEvidence.map {
            it.copy(lines = listOf("RELEASE=1.01"))
        })
        assertFalse(WorkerEvidenceReview.review(
            tampered, expectedWorkerId = "worker-content", taskCriteria = listOf(criterion),
            requireExecution = true, legacyToolEvidencePresent = true
        ).accepted)
    }

    @Test fun `URL read criteria do not become impossible local file path requirements`() {
        val r = Rig(identity, FinalizationPolicy(true, true), listOf("Read [https://example.com/page.html](https://example.com/page.html)"))
        r.run("read", "fetch_page", mapOf("url" to "https://example.com/page.html"), "Page title and content")
        val accepted = r.finish("status" to "completed", "summary" to "read page", "criteria" to "A1 => read")
        assertTrue(accepted is GateResult.Publish && accepted.report.verified)
    }

    @Test fun `ordinary file path remains enforceable when the criterion also contains a URL`() {
        val r = Rig(identity, FinalizationPolicy(true, true), listOf("Read A.txt from https://example.com/page.html"))
        r.run("file", "read_file", mapOf("path" to "/workspace/A.txt"), "contents of A")
        val accepted = r.finish("status" to "completed", "summary" to "read file", "criteria" to "A1 => file")
        assertTrue(accepted is GateResult.Publish && accepted.report.verified)
    }
    @Test fun `steering updates the current goal while preserving the immutable original request`() {
        val old = "Keep Lite free of privileged capabilities."
        val state = RunState(old, RunEvidenceLedger("steering-state"), originalUserRequest = old)
        state.goal = "New corrected objective from the user."
        val rendered = state.render()
        assertTrue(rendered.contains("CURRENT GOAL (the user's latest correction; it supersedes conflicting parts of the original request above):"))
        assertTrue(rendered.contains("New corrected objective from the user."))
        assertTrue(rendered.contains("ORIGINAL USER REQUEST (immutable; verbatim; preserve every constraint after steering):"))
        assertTrue(rendered.contains(old))
        assertEquals(1, rendered.windowed(old.length).count { it == old })
    }

    @Test fun `only the measured state block is reserved and an edge fit context remains usable`() {
        val original = "Review the requested file and preserve its constraints."
        val runtime = FinishRuntime.create(null, original, signals(executionIntent = 0.8f), false, true,
            "test-model", false, originalRequest = original)

        assertTrue(runtime.stateMessages(1).isEmpty())
        assertEquals(0, runtime.inputReserveTokens(1))

        val stateMessage = runtime.stateMessages(2).single()
        val measuredStateTokens = ContextCompressor.estimatedTokens(stateMessage)
        assertTrue(measuredStateTokens > 0)
        assertEquals(measuredStateTokens, runtime.inputReserveTokens(2))

        val basePrompt = "System instructions"
        val generousModel = AIModel("test", "test", ModelProvider.OPENAI, contextWindow = 32_000)
        val sizingPlan = IterationPlan.compute(
            basePrompt, RuntimeBackendLedger(), emptyList(), false, generousModel,
            desiredOutputBudget = 256, contextWindowBuffer = 0,
            inputReserveTokens = runtime.inputReserveTokens(2)
        )
        // Leave exactly one token after system instructions, output, and the actual state block.
        val edgeModel = generousModel.copy(
            contextWindow = 256 + sizingPlan.systemPrompt.length / 3 + measuredStateTokens + 1
        )
        val edgePlan = IterationPlan.compute(
            basePrompt, RuntimeBackendLedger(), emptyList(), false, edgeModel,
            desiredOutputBudget = 256, contextWindowBuffer = 0,
            inputReserveTokens = runtime.inputReserveTokens(2)
        )
        assertEquals(1, edgePlan.inputBudget)

        // The former fixed + measured reserve would falsely reject this same barely-fitting request.
        val doubleReservedPlan = IterationPlan.compute(
            basePrompt, RuntimeBackendLedger(), emptyList(), false, edgeModel,
            desiredOutputBudget = 256, contextWindowBuffer = 0,
            inputReserveTokens = measuredStateTokens + 1_100
        )
        assertTrue(doubleReservedPlan.inputBudget < 0)
    }

    @Test fun `github manager read file is typed as read evidence and can satisfy file criteria`() {
        assertEquals(EvidenceKinds.Kind.READ,
            EvidenceKinds.classify("github_manager", mapOf("action" to "read_file", "path" to "A.txt")))
        val r = Rig(identity, FinalizationPolicy(true, true), listOf("Open the file A.txt"))
        r.run("github-read", "github_manager", mapOf("action" to "read_file", "path" to "A.txt"), "file contents")
        val accepted = r.finish("status" to "completed", "summary" to "read", "criteria" to "A1 => github-read")
        assertTrue(accepted is GateResult.Publish && accepted.report.verified)
    }

    @Test fun `unchanged original request and goal share one rendered line`() {
        val same = "Implement the requested change and preserve the public API."
        val state = RunState(same, RunEvidenceLedger("same-goal"), originalUserRequest = same)
        val rendered = state.render()
        assertTrue(rendered.contains("ORIGINAL USER REQUEST / CURRENT GOAL (immutable; unchanged):"))
        assertFalse(rendered.contains("CURRENT GOAL (updated by steering"))
        assertEquals(1, rendered.windowed(same.length).count { it == same })
        assertEquals(same.trim().length, state.originalRequestChars)
    }
    @Test fun `identical long original request remains visible when goal is truncated`() {
        val same = "Keep this invariant. " + "context ".repeat(220) +
            " NEVER change the public API or remove Lite runtime boundaries."
        val state = RunState(same, RunEvidenceLedger("same-long-goal"), originalUserRequest = same)
        val rendered = state.render()
        assertTrue(rendered.contains("ORIGINAL USER REQUEST / CURRENT GOAL (immutable; unchanged):"))
        assertFalse(rendered.contains("CURRENT GOAL (updated by steering"))
        assertTrue(rendered.contains("NEVER change the public API or remove Lite runtime boundaries."))
        assertEquals(1, rendered.windowed(same.length).count { it == same })
        assertEquals(same.trim().length, state.originalRequestChars)
    }

    @Test fun `compaction_preserves_earlier_active_user_constraint_in_model_input`() {
        val original = "Implement the task. " + "context ".repeat(260) +
            "NEVER change the public API and keep Lite free of privileged capabilities."
        val runtime = FinishRuntime.create(
            runIdentity = null,
            goal = "Implement the task",
            signals = signals(executionIntent = 0.8f, mutationIntent = 0.5f),
            isWorker = false,
            toolsAvailable = true,
            modelId = "test-model",
            enableModelProfiles = false,
            originalRequest = original
        )
        val modelInput = runtime.stateMessages(2).single().content
        assertTrue(modelInput.contains("ORIGINAL USER REQUEST (immutable"))
        assertTrue(modelInput.contains("NEVER change the public API and keep Lite free of privileged capabilities."))
        assertTrue(runtime.inputReserveTokens(2) >= (original.length + 1) / 2)
    }

    // 1. Model says it executed without any tool call.
    @Test fun `text claiming execution with no tool call is rejected then downgraded to incomplete`() {
        val r = rig()
        val claim = "I fixed Foo.kt and all tests pass."
        repeat(3) { assertTrue(r.gate.implicit(claim) is GateResult.Reject) }
        val publish = r.gate.implicit(claim) as GateResult.Publish
        assertEquals(FinishStatus.INCOMPLETE, publish.status)
        assertFalse(publish.report.verified)
        assertTrue(publish.text.startsWith("[Incomplete]"))
    }

    // 2. Tool fails, runtime recovery: open failure blocks, later success of same tool unblocks.
    @Test fun `unresolved tool failure blocks completion until recovered`() {
        val r = rig()
        r.run("c1", "run_terminal", mapOf("action" to "exec"), "exit 1", error = true)
        assertTrue(r.gate.explicit(ToolCall("f", FinishTool.NAME, mapOf("status" to "completed", "summary" to "done")), "") is GateResult.Reject)
        assertTrue(r.state.nextAction().contains("c1"))
        r.run("c2", "run_terminal", mapOf("action" to "exec"), "BUILD OK")
        val ok = r.finish("status" to "completed", "summary" to "built", "evidence" to "c2")
        assertTrue(ok is GateResult.Publish && ok.report.verified)
    }

    // 3. Tool succeeds but the task is not complete.
    @Test fun `successful tool is not enough when acceptance items are unproven`() {
        val r = rig(listOf("Foo.kt compiles", "unit test added"))
        r.run("c1", "read_file", mapOf("path" to "/p/Foo.kt"), "class Foo")
        val partial = r.finish("status" to "completed", "summary" to "done", "criteria" to "A1 => c1")
        assertTrue(partial is GateResult.Reject)
        assertTrue((partial as GateResult.Reject).feedback.contains("A2"))
        // The part is named, not just numbered: "A2 has no evidence" sends the reader looking up which part A2 was.
        assertTrue((partial as GateResult.Reject).feedback.contains("unit test added"))
        r.run("c2", "run_terminal", mapOf("action" to "exec"), "tests passed")
        val full = r.finish("status" to "completed", "summary" to "done", "criteria" to "A1 => c1\nA2 => c2")
        assertTrue(full is GateResult.Publish && full.report.verified)
    }

    // 4. Stale / unlinked evidence.
    @Test fun `evidence from another run unknown ids and failed calls cannot prove completion`() {
        val r = rig()
        r.run("c1", "read_file", mapOf("path" to "/p/A.kt"), "x")
        r.run("c2", "grep_search", emptyMap(), "boom", error = true)
        r.run("c3", "grep_search", emptyMap(), "ok")
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "ghost-9") is GateResult.Reject)
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "c2") is GateResult.Reject)
        val foreign = RunEvidenceLedger("run-other", null)
        foreign.record(ToolCall("x1", "read_file", mapOf("path" to "/p/A.kt")), ToolCallResult("x1", "read_file", "x"))
        val ctx = VerificationContext("run-test", null, foreign.snapshot(), true)
        val eval = FinishVerifier.evaluate(ctx, FinishRequest(FinishStatus.COMPLETED, "d", listOf("x1")))
        assertFalse(eval.accepted)
        assertTrue(eval.problems.joinToString().contains("another run"))
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "c1") is GateResult.Publish)
    }

    // 5. Long chat with compaction: state is derived from the ledger, not from messages.
    @Test fun `run state survives fifty turns and dropping every message`() {
        val r = rig(listOf("report written"))
        var messages = mutableListOf<String>()
        repeat(50) { i ->
            messages += "turn $i"
            r.run("c$i", "read_file", mapOf("path" to "/p/F$i.kt"), "content $i")
            if (i % 10 == 9) messages = mutableListOf("[compacted summary]") // compaction drops history
        }
        messages.clear()
        val text = r.state.render()
        assertTrue(text.contains("ORIGINAL USER REQUEST / CURRENT GOAL (immutable; unchanged):\nfix the bug in Foo.kt"))
        assertFalse(text.contains("CURRENT GOAL (updated by steering"))
        assertTrue(text.contains("A1 [UNVERIFIED] report written"))
        assertTrue(text.contains("c49"))
        assertTrue(text.contains("50 calls"))
        assertTrue(text.length < 4_000)
        r.state.goal = "new goal after steering"
        assertTrue(r.state.render().contains("new goal after steering"))
    }

    // 6. Worker claims success without evidence / forged report.
    @Test fun `coordinator rejects worker success without evidence and tampered digest`() {
        val none = WorkerEvidenceReview.review(null, "w1", emptyList(), requireExecution = true, legacyToolEvidencePresent = false)
        assertFalse(none.accepted)
        val wid = RunIdentity("run-w", "w1")
        val r = Rig(wid, action)
        r.run("c1", "read_file", mapOf("path" to "/p/A.kt"), "x")
        val published = r.finish("status" to "completed", "summary" to "ok", "evidence" to "c1") as GateResult.Publish
        assertTrue(WorkerEvidenceReview.review(published.report, "w1", emptyList(), true, true).accepted)
        assertFalse(WorkerEvidenceReview.review(published.report, "w2", emptyList(), true, true).accepted)
        val forged = published.report.copy(evidence = published.report.evidence + published.report.evidence.first().copy(seq = 99, callId = "fake"))
        assertFalse(WorkerEvidenceReview.review(forged, "w1", emptyList(), true, true).accepted)
        val changedTarget = published.report.copy(evidence = published.report.evidence.map { it.copy(target = "path=/p/Other.kt") })
        assertFalse(WorkerEvidenceReview.review(changedTarget, "w1", emptyList(), true, true).accepted)
        val changedKind = published.report.copy(evidence = published.report.evidence.map { it.copy(kind = EvidenceKinds.Kind.MUTATION) })
        assertFalse(WorkerEvidenceReview.review(changedKind, "w1", emptyList(), true, true).accepted)
        val changedWorker = published.report.copy(evidence = published.report.evidence.map { it.copy(workerId = "other-worker") })
        assertFalse(WorkerEvidenceReview.review(changedWorker, "w1", emptyList(), true, true).accepted)
        val blocked = r.finish("status" to "blocked", "summary" to "no permission") as GateResult.Publish
        assertFalse(WorkerEvidenceReview.review(blocked.report, "w1", emptyList(), true, true).accepted)
    }

    // 7. Awaiting approval.
    @Test fun `awaiting approval is an honest terminal that is never reported as verified success`() {
        val r = rig()
        val res = r.finish("status" to "awaiting_approval", "summary" to "Need your OK to delete 3 files") as GateResult.Publish
        assertEquals(FinishStatus.AWAITING_APPROVAL, res.status)
        assertFalse(res.report.verified)
        assertTrue(res.text.startsWith("[Awaiting approval]"))
        assertTrue(r.finish("status" to "blocked", "summary" to "") is GateResult.Reject)
    }

    // 8. Pure chat never enters forced finalization.
    @Test fun `pure chat and toolless runs are not bound by the protocol`() {
        val chat = signals(conversationalIntent = 0.9f)
        assertFalse(FinalizationPolicy.decide(chat, isWorker = false, toolsAvailable = true).enforce)
        val act = signals(executionIntent = 0.7f, mutationIntent = 0.5f)
        assertFalse(FinalizationPolicy.decide(act, isWorker = false, toolsAvailable = false).enforce)
        val bound = FinalizationPolicy.decide(act, isWorker = false, toolsAvailable = true)
        assertTrue(bound.enforce && bound.requireExecution)
        val soft = FinalizationPolicy.decide(signals(executionIntent = 0.4f), false, true)
        assertTrue(soft.enforce && !soft.requireExecution)
        assertTrue(FinalizationPolicy.decide(chat, isWorker = true, toolsAvailable = true).enforce)
    }


    @Test fun `a resumed persistent task retains its finish gate when tools are unavailable`() {
        val resumed = RunIdentity(
            runId = "task-resume",
            requireExecution = true,
            taskKind = TaskKind.IMPLEMENTATION,
            forceFinishProtocol = true
        )
        val policy = FinalizationPolicy.decide(
            signals(conversationalIntent = 0.9f),
            isWorker = false,
            toolsAvailable = false,
            identity = resumed
        )
        assertTrue(policy.enforce)
        assertTrue(policy.requireExecution)
        assertTrue(policy.requireAction)
        assertFalse(FinalizationPolicy.decide(
            signals(conversationalIntent = 0.9f),
            isWorker = false,
            toolsAvailable = false,
            identity = RunIdentity()
        ).enforce)
    }

    @Test fun `ordinary agent infers implementation requirements from mutation intent`() {
        val mutation = signals(executionIntent = 0.72f, mutationIntent = 0.48f)
        val runtime = FinishRuntime.create(null, "fix Foo.kt", mutation, false, true, "test-model", false)
        assertEquals(TaskKind.IMPLEMENTATION, runtime.identity.taskKind)
        assertTrue(FinalizationPolicy.decide(mutation, false, true, runtime.identity).requireAction)

        val inspection = signals(executionIntent = 0.72f)
        val inspectRuntime = FinishRuntime.create(null, "inspect Foo.kt", inspection, false, true, "test-model", false)
        assertEquals(TaskKind.GENERAL, inspectRuntime.identity.taskKind)
        assertFalse(FinalizationPolicy.decide(inspection, false, true, inspectRuntime.identity).requireAction)
    }

    @Test fun `typed copy and symlink mutations retain their destination path`() {
        val ledger = RunEvidenceLedger("run-paths", null)
        ledger.record(
            ToolCall("copy-1", "copy_move", mapOf("action" to "copy", "source" to "/p/source.kt", "destination" to "/p/copy.kt")),
            ToolCallResult("copy-1", "copy_move", "copied")
        )
        ledger.record(
            ToolCall("copy-2", "god_copy_file", mapOf("sourcePath" to "/p/source.kt", "destPath" to "/p/god-copy.kt")),
            ToolCallResult("copy-2", "god_copy_file", "copied")
        )
        ledger.record(
            ToolCall("link-1", "symlink_manager", mapOf("action" to "create", "link_path" to "/p/link.kt", "target_path" to "/p/source.kt")),
            ToolCallResult("link-1", "symlink_manager", "created")
        )
        val snapshot = ledger.snapshot()
        assertEquals(listOf("/p/copy.kt", "/p/god-copy.kt", "/p/link.kt"), snapshot.map { EvidenceKinds.pathOf(it.target) })
        assertEquals(EvidenceKinds.Kind.MUTATION, snapshot[2].kind)
        assertEquals(EvidenceKinds.Kind.READ, EvidenceKinds.classify("symlink_manager", mapOf("action" to "inspect", "link_path" to "/p/link.kt")))
    }

    @Test fun `shell file writes are tracked and require same path read back`() {
        val r = rig(policy = FinalizationPolicy(true, true, requireAction = true))
        assertEquals(EvidenceKinds.Kind.READ, EvidenceKinds.classify("run_terminal", mapOf("command" to "cat /p/Foo.kt")))
        assertEquals(EvidenceKinds.Kind.MUTATION, EvidenceKinds.classify("run_terminal", mapOf("command" to "printf 'fixed' > /p/Foo.kt")))
        r.run("c1", "run_terminal", mapOf("command" to "printf 'fixed' > /p/Foo.kt"), "written")
        assertTrue(r.state.nextAction().contains("/p/Foo.kt"))
        assertTrue(r.finish("status" to "completed", "summary" to "fixed", "evidence" to "c1") is GateResult.Reject)
        r.run("c2", "read_file", mapOf("path" to "/p/Other.kt"), "unrelated")
        assertTrue(r.finish("status" to "completed", "summary" to "fixed", "evidence" to "c1,c2") is GateResult.Reject)
        r.run("c3", "read_file", mapOf("path" to "/p/Foo.kt"), "fixed")
        assertTrue(r.finish("status" to "completed", "summary" to "fixed", "evidence" to "c1,c3") is GateResult.Publish)
    }

    @Test fun `edits must be read back`() {
        val r = rig()
        r.run("c1", "patch_file_content", mapOf("path" to "/p/Foo.kt"), "patched")
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "c1") is GateResult.Reject)
        assertTrue(r.state.nextAction().contains("/p/Foo.kt"))
        r.run("c2", "read_file", mapOf("path" to "/p/Other.kt"), "unrelated")
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "c1") is GateResult.Reject)
        r.run("stat", "file_info", mapOf("path" to "/p/Foo.kt"), "File size: 15 bytes")
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "c1,stat") is GateResult.Reject)
        r.run("c3", "read_file", mapOf("path" to "/p/Foo.kt"), "patched content")
        assertTrue(r.finish("status" to "completed", "summary" to "d", "evidence" to "c1,c3") is GateResult.Publish)
    }

    @Test fun `tool call ids are stabilized without breaking provider ids`() {
        val ids = ToolCallIdentity("run-abcdef12")
        val out = ids.stabilize(listOf(
            ToolCall("provider-1", "a", emptyMap()), ToolCall("", "b", emptyMap()),
            ToolCall("provider-1", "c", emptyMap()), ToolCall("bad id/x", "d", emptyMap())
        ))
        assertEquals("provider-1", out[0].id)
        assertEquals(4, out.map { it.id }.distinct().size)
        assertTrue(out.drop(1).all { it.id != "" && it.id != "bad id/x" })
        assertEquals("provider-2", ids.stabilize(listOf(ToolCall("provider-2", "a", emptyMap())))[0].id)
    }

    @Test fun `parser accepts flat finish arguments`() {
        val req = FinishTool.parse(mapOf("status" to "Awaiting-Approval", "summary" to "s", "evidence" to "[c1], #3;c2", "criteria" to "A1 => c1, c2\n- extra thing | c3"))!!
        assertEquals(FinishStatus.AWAITING_APPROVAL, req.status)
        assertEquals(listOf("c1", "#3", "c2"), req.evidenceIds)
        assertEquals("A1", req.claims[0].key)
        assertEquals(listOf("c1", "c2"), req.claims[0].evidenceIds)
        assertEquals("", req.claims[1].key)
        assertNull(FinishTool.parse(mapOf("status" to "done!")))
    }

    @Test fun `legacy ledger usage is unchanged and tool choice is never forced on openai compatible`() {
        val legacy = RunEvidenceLedger()
        legacy.record(ToolCall("1", "read_file", mapOf("path" to "/a")), ToolCallResult("1", "read_file", "x"))
        assertTrue(legacy.render().startsWith("[RUN LEDGER"))
        assertEquals(ToolChoiceMode.AUTO, ToolChoicePolicy.choose(ApiPath.OPENAI_COMPATIBLE, true, true))
        assertEquals(ToolChoiceMode.AUTO, ToolChoicePolicy.choose(ApiPath.GEMINI_NATIVE, true, false))
        assertEquals(ToolChoiceMode.ANY, ToolChoicePolicy.choose(ApiPath.GEMINI_NATIVE, true, true))
        assertSame(ModelExecutionProfile.DEFAULT, ModelExecutionProfile.resolve("gemini-2.5-flash-lite", enabled = false))
        assertEquals(false, ModelExecutionProfile.resolve("gemini-2.5-flash-lite", true).selfReflection)
        assertNull(ModelExecutionProfile.resolve("gemini-2.5-pro", true).selfReflection)
    }

    @Test fun `implementation work needs a non-read action and review cross checks observed events`() {
        val wid = RunIdentity("run-impl", "w9", taskKind = TaskKind.IMPLEMENTATION)
        val policy = FinalizationPolicy(true, true, requireAction = true)
        val r = Rig(wid, policy)
        r.run("c1", "read_file", mapOf("path" to "/p/A.kt"), "x")
        val onlyReads = r.finish("status" to "completed", "summary" to "done", "evidence" to "c1")
        assertTrue(onlyReads is GateResult.Reject)
        r.run("c2", "patch_file_content", mapOf("path" to "/p/A.kt"), "patched")
        r.run("c3", "read_file", mapOf("path" to "/p/A.kt"), "patched content")
        val ok = r.finish("status" to "completed", "summary" to "done", "evidence" to "c2,c3") as GateResult.Publish
        assertTrue(ok.report.verified)
        val seen = mapOf("read_file" to 2, "patch_file_content" to 1)
        assertTrue(WorkerEvidenceReview.review(ok.report, "w9", emptyList(), true, true, "run-impl", true, seen).accepted)
        // The coordinator saw only one successful read: the report claims two, so it is not accepted.
        val fewer = WorkerEvidenceReview.review(ok.report, "w9", emptyList(), true, true, "run-impl", true, mapOf("read_file" to 1, "patch_file_content" to 1))
        assertFalse(fewer.accepted)
        assertFalse(WorkerEvidenceReview.review(ok.report, "w9", emptyList(), true, true, "run-other", true, seen).accepted)
    }

    @Test fun `analysis worker is never forced to modify and honest terminals are not retryable`() {
        val wid = RunIdentity("run-an", "w2", taskKind = TaskKind.ANALYSIS)
        val policy = FinalizationPolicy.decide(signals(), isWorker = true, toolsAvailable = true, identity = wid)
        assertTrue(policy.requireExecution)
        assertFalse(policy.requireAction)
        val r = Rig(wid, policy)
        r.run("c1", "read_file", mapOf("path" to "/p/A.kt"), "x")
        val done = r.finish("status" to "completed", "summary" to "findings", "evidence" to "c1") as GateResult.Publish
        assertTrue(WorkerEvidenceReview.review(done.report, "w2", emptyList(), true, true, "run-an", false, mapOf("read_file" to 1)).accepted)
        val wait = r.finish("status" to "awaiting_approval", "summary" to "need approval") as GateResult.Publish
        val review = WorkerEvidenceReview.review(wait.report, "w2", emptyList(), true, true)
        assertFalse(review.accepted)
        assertEquals(FinishStatus.AWAITING_APPROVAL, review.terminal)
        val inc = r.gate.incomplete("[Incomplete] stalled")
        assertNull(WorkerEvidenceReview.review(inc.report, "w2", emptyList(), true, true).terminal)
    }

    @Test fun `missing planner criteria never means automatic acceptance`() {
        val wid = RunIdentity("run-nc", "w3", taskKind = TaskKind.IMPLEMENTATION)
        val r = Rig(wid, FinalizationPolicy(true, true, requireAction = true), acceptance = emptyList())
        assertTrue(r.gate.implicit("All done.") is GateResult.Reject)                  // nothing ran
        r.run("c1", "read_file", mapOf("path" to "/p/A.kt"), "x")
        assertTrue(r.gate.implicit("All done.") is GateResult.Reject)                  // only reads
        r.run("c2", "write_file", mapOf("path" to "/p/A.kt", "content" to "fixed"), "written")
        assertTrue(r.gate.implicit("All done.") is GateResult.Reject)                  // write has not been read back
        r.run("c3", "read_file", mapOf("path" to "/p/A.kt"), "fixed")
        val accepted = r.gate.implicit("All done.") as GateResult.Publish              // real action plus same-path read-back
        assertTrue(accepted.report.stats.implicit)
        assertEquals(3, accepted.report.stats.rejections)
    }
}
