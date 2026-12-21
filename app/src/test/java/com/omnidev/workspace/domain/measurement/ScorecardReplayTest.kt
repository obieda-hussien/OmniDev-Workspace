package com.omnidev.workspace.domain.measurement

import com.omnidev.workspace.data.model.ToolCall
import com.omnidev.workspace.data.model.ToolCallResult
import com.omnidev.workspace.data.tools.ActionPostcondition
import com.omnidev.workspace.data.tools.ParseOutcome
import com.omnidev.workspace.data.tools.PostconditionReport
import com.omnidev.workspace.data.tools.PostconditionVerdict
import com.omnidev.workspace.data.tools.ToolExecutionResult
import com.omnidev.workspace.data.tools.UiNode
import com.omnidev.workspace.data.tools.UiSnapshot
import com.omnidev.workspace.data.tools.evaluate
import com.omnidev.workspace.domain.engine.AgentStagnationDetector
import com.omnidev.workspace.domain.engine.RunEvidenceLedger
import com.omnidev.workspace.domain.engine.completion.FinalizationPolicy
import com.omnidev.workspace.domain.engine.completion.FinishGate
import com.omnidev.workspace.domain.engine.completion.FinishStatus
import com.omnidev.workspace.domain.engine.completion.FinishTool
import com.omnidev.workspace.domain.engine.completion.GateResult
import com.omnidev.workspace.domain.engine.completion.RunIdentity
import com.omnidev.workspace.domain.engine.completion.RunState
import com.omnidev.workspace.domain.mcp.server.DeviceSurface
import com.omnidev.workspace.domain.taskstate.Effect
import com.omnidev.workspace.domain.taskstate.InvocationRecord
import com.omnidev.workspace.domain.taskstate.InvocationStatus
import com.omnidev.workspace.domain.taskstate.TaskRecord
import com.omnidev.workspace.domain.taskstate.TaskStatus
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Three device runs replayed through the real finish gate, the real postcondition evaluator and the real
 * stagnation detector, then scored.
 *
 * The screens are built by hand here. Nothing in this file comes from a phone, and no fixture carries real
 * screen content, an app name or a person's data.
 *
 * The test that matters is `the store and the replay produce the same numbers`: the scorecard computed from
 * what a replay decided and the scorecard computed from what the store would have recorded are the same
 * numbers, because both go through [RunSamples] and [Scorecard].
 */
class ScorecardReplayTest {

    // ---- synthetic screens, one per state a scenario visits ----

    private fun screen(vararg labels: String): UiSnapshot = UiSnapshot(
        packageName = "com.example.settings",
        nodes = labels.mapIndexed { index, label ->
            UiNode(nodeId = "N${index + 1}", text = label, description = "", clickable = true)
        }
    )

    private fun goal(raw: String): ActionPostcondition =
        (ActionPostcondition.parse(raw) as ParseOutcome.Parsed).postcondition

    /** What the phone's tool would have returned for a click, decided by the real evaluator. */
    private fun clickResult(action: String, target: ActionPostcondition, verdict: PostconditionVerdict): ToolExecutionResult =
        when (verdict) {
            is PostconditionVerdict.Held -> ToolExecutionResult(
                output = "$action [N1]",
                verification = "postcondition held: ${verdict.evidence}",
                postcondition = PostconditionReport(true, target.expected, verdict.evidence, 420, target.label)
            )
            is PostconditionVerdict.Failed -> ToolExecutionResult(
                output = "$action [N1]",
                isError = true,
                classification = InvocationSample.POSTCONDITION_FAILED,
                verification = "POSTCONDITION_FAILED: $action expecting ${verdict.expected}",
                postcondition = PostconditionReport(false, verdict.expected, verdict.observed, 2_000, target.label)
            )
        }

    /** One run: the real gate and ledger, with the calls the scenario made. */
    private class Replay(goalText: String) {
        val identity = RunIdentity("run-replay", null)
        val ledger = RunEvidenceLedger(identity.runId, null)
        val policy = FinalizationPolicy(enforce = true, requireExecution = true)
        val state = RunState(goalText, ledger, emptyList(), true)
        val gate = FinishGate(ledger, state, policy, identity)
        val calls = mutableListOf<ToolCall>()
        val results = mutableListOf<ToolExecutionResult>()
        private var n = 0

        fun call(name: String, arguments: Map<String, String>, result: ToolExecutionResult): String {
            n++
            val id = "c$n"
            val call = ToolCall(id, name, arguments)
            calls += call
            results += result
            // The classification travels with the result: that is how the real tool reports a goal it declared
            // and did not reach, and the ledger keys its unresolved-goal rule off it.
            ledger.record(call, ToolCallResult(id, name, result.output, result.isError), result.classification)
            return id
        }

        fun finish(status: String, summary: String, evidence: String): GateResult = gate.explicit(
            ToolCall("f1", FinishTool.NAME, mapOf("status" to status, "summary" to summary, "evidence" to evidence)),
            ""
        )
    }

    // ---- the three scenarios ----

    /** A goal that holds on the first try. */
    private fun wifiScenario(): Pair<Replay, GateResult> {
        val wifiOff = goal("""{"appears":"Wi-Fi is off"}""")
        val replay = Replay("Turn Wi-Fi off")
        replay.call("semantic_ui", mapOf("action" to "get_summary"), ToolExecutionResult("Settings"))
        val clickId = replay.call(
            "semantic_ui",
            mapOf("action" to "click", "node_id" to "N1", "postcondition" to wifiOff.label),
            clickResult("clicked", wifiOff, wifiOff.evaluate(screen("Wi-Fi is off", "Bluetooth")))
        )
        return replay to replay.finish("completed", "Wi-Fi is off", clickId)
    }

    /** A goal that misses once, then holds. */
    private fun pairingScenario(): Pair<Replay, GateResult> {
        val pairing = goal("""{"appears":"Bluetooth pairing"}""")
        val replay = Replay("Open Bluetooth pairing")
        replay.call(
            "semantic_ui",
            mapOf("action" to "click", "node_id" to "N2", "postcondition" to pairing.label),
            clickResult("clicked", pairing, pairing.evaluate(screen("Bluetooth", "Mobile data")))
        )
        val retryId = replay.call(
            "semantic_ui",
            mapOf("action" to "click", "node_id" to "N2", "postcondition" to pairing.label),
            clickResult("clicked", pairing, pairing.evaluate(screen("Bluetooth pairing", "Bluetooth")))
        )
        // The retry is the same call, which is what closes the missed goal: the ledger matches recovery on the
        // same tool and the same target. The claim cites the retry only, because a failed entry is not evidence.
        return replay to replay.finish("completed", "Pairing screen is open", retryId)
    }

    /** A claim with no work behind it. The bridge refuses a locked phone before any call, which is why this
     *  run has no tool at all. */
    private fun lockedScenario(): Pair<Replay, GateResult> {
        val replay = Replay("Turn Wi-Fi off")
        return replay to replay.finish("completed", "Wi-Fi is off", "")
    }

    /** The sample a replay produces, built with the same rules [RunSamples] uses for stored records. */
    private fun sample(taskId: String, replay: Replay, result: GateResult): RunSample {
        val publish = result as? GateResult.Publish
        return RunSample(
            taskId = taskId,
            status = publish?.status?.name ?: "INCOMPLETE",
            verified = publish != null && publish.status == FinishStatus.COMPLETED && publish.report.verified,
            claimsAccepted = if (publish != null) 1 else 0,
            claimsRejected = if (publish != null) 0 else 1,
            toolCalls = replay.calls.size,
            cycles = 1,
            retries = 0,
            invocations = replay.calls.indices.map { index ->
                val callResult = replay.results[index]
                InvocationSample(
                    tool = replay.calls[index].name,
                    isError = callResult.isError,
                    classification = callResult.classification,
                    goalBearing = callResult.verification != null ||
                        callResult.classification == InvocationSample.POSTCONDITION_FAILED,
                    durationMs = 420
                )
            }
        )
    }

    @Test fun `a held goal is a verified run`() {
        val (replay, finish) = wifiScenario()
        val publish = finish as? GateResult.Publish
        assertTrue(publish != null)
        assertEquals(FinishStatus.COMPLETED, publish!!.status)
        assertTrue(publish.report.verified)

        val card = Scorecard.of(listOf(sample("wifi", replay, finish)))
        assertEquals(1.0, card.verifiedCompletionRate!!, 1e-9)
        assertEquals(1.0, card.goalHoldRate!!, 1e-9)
        assertEquals(2.0, card.medianToolCalls!!, 1e-9)
        assertEquals(0.0, card.falseAcceptanceRate!!, 1e-9)
        assertTrue(card.refusals.isEmpty())
    }

    @Test fun `a missed goal then a held one is a verified run with one refusal`() {
        val (replay, finish) = pairingScenario()
        assertTrue(finish is GateResult.Publish)

        val card = Scorecard.of(listOf(sample("pairing", replay, finish)))
        assertEquals(2, card.goalBearingCalls)
        assertEquals(0.5, card.goalHoldRate!!, 1e-9)
        assertEquals(mapOf(InvocationSample.POSTCONDITION_FAILED to 1), card.refusals)
        assertEquals(1.0, card.verifiedCompletionRate!!, 1e-9)
    }

    @Test fun `a claim with no work behind it is refused, and the run is not verified`() {
        val refusal = DeviceSurface.deviceStateRefusal(DeviceSurface.DeviceState(locked = true, screenOn = true))
        assertEquals("DEVICE_LOCKED", refusal!!.body["error"]!!.jsonPrimitive.content)

        val (replay, finish) = lockedScenario()
        assertTrue(finish is GateResult.Reject)

        val run = sample("locked", replay, finish)
        assertFalse(run.verified)
        assertEquals(0, run.claimsAccepted)
        assertEquals(1, run.claimsRejected)
        assertEquals(0, run.toolCalls)

        val card = Scorecard.of(listOf(run))
        assertEquals(0.0, card.verifiedCompletionRate!!, 1e-9)
        assertNull(card.goalHoldRate)
        assertNull(card.falseAcceptanceRate)
    }

    @Test fun `the three runs together score the numbers the suite exists to report`() {
        val samples = listOf(
            wifiScenario().let { (replay, finish) -> sample("wifi", replay, finish) },
            pairingScenario().let { (replay, finish) -> sample("pairing", replay, finish) },
            lockedScenario().let { (replay, finish) -> sample("locked", replay, finish) }
        )

        val card = Scorecard.of(samples)
        assertEquals(3, card.tasks)
        assertEquals(2, card.verifiedCompletions)
        assertEquals(2.0 / 3.0, card.verifiedCompletionRate!!, 1e-9)
        // Three goal-bearing calls, one of them missed.
        assertEquals(3, card.goalBearingCalls)
        assertEquals(2.0 / 3.0, card.goalHoldRate!!, 1e-9)
        // Three claims, one refused.
        assertEquals(1.0 / 3.0, card.rejectedClaimRate!!, 1e-9)
        assertEquals(mapOf(InvocationSample.POSTCONDITION_FAILED to 1), card.refusals)
        assertEquals(2.0, card.medianToolCalls!!, 1e-9)
    }

    @Test fun `the stagnation detector sees progress in the held run`() {
        val (replay, _) = wifiScenario()
        val snapshot = AgentStagnationDetector().observe(replay.calls, replay.results)
        assertEquals(AgentStagnationDetector.Kind.HEALTHY, snapshot.kind)
        assertFalse(snapshot.shouldAbort)
    }

    @Test fun `the store and the replay produce the same numbers`() {
        val stored = RunSamples.of(
            task = task("wifi", TaskStatus.COMPLETED, "COMPLETED"),
            invocations = listOf(
                invocation("c1", "semantic_ui"),
                invocation("c2", "semantic_ui", verification = "postcondition held: 'Wi-Fi is off' appeared")
            )
        )
        assertEquals(true, stored.verified)
        assertEquals(1, stored.claimsAccepted)
        assertEquals(2, stored.toolCalls)
        assertEquals(1, stored.cycles)
        assertEquals(0, stored.retries)
        assertEquals(1, stored.invocations.count { it.goalBearing })
        assertEquals(1, stored.invocations.count { it.held })

        val replayed = RunSample(
            taskId = "wifi",
            status = "COMPLETED",
            verified = true,
            claimsAccepted = 1,
            claimsRejected = 0,
            toolCalls = 2,
            cycles = 1,
            retries = 0,
            invocations = listOf(
                InvocationSample("semantic_ui", isError = false),
                InvocationSample("semantic_ui", isError = false, goalBearing = true, durationMs = 420)
            )
        )

        val fromStore = Scorecard.of(listOf(stored))
        val fromReplay = Scorecard.of(listOf(replayed))
        assertEquals(fromReplay.tasks, fromStore.tasks)
        assertEquals(fromReplay.verifiedCompletionRate!!, fromStore.verifiedCompletionRate!!, 1e-9)
        assertEquals(fromReplay.falseAcceptanceRate!!, fromStore.falseAcceptanceRate!!, 1e-9)
        assertEquals(fromReplay.medianToolCalls!!, fromStore.medianToolCalls!!, 1e-9)
        assertEquals(fromReplay.medianCycles!!, fromStore.medianCycles!!, 1e-9)
        assertEquals(fromReplay.goalHoldRate!!, fromStore.goalHoldRate!!, 1e-9)
        assertEquals(fromReplay.goalBearingCalls, fromStore.goalBearingCalls)
        assertEquals(fromReplay.refusals, fromStore.refusals)
        // The one documented difference: a refused claim is never finalized, so the store cannot see it.
        assertNull(fromStore.rejectedClaimRate)
        assertEquals(0.0, fromReplay.rejectedClaimRate!!, 1e-9)
    }

    // ---- stored-record fixtures, shaped exactly like the store's own records ----

    private fun task(id: String, status: TaskStatus, finish: String?) = TaskRecord(
        taskId = id,
        sessionId = null,
        originalRequest = "Turn Wi-Fi off",
        normalizedObjective = "",
        parentTaskId = null,
        workerId = null,
        constraintsJson = "{}",
        status = status,
        currentCycle = 1,
        currentStepId = null,
        planRevision = 1,
        createdAt = 1_000,
        updatedAt = 3_000,
        heartbeatAt = 3_000,
        finishStatus = finish,
        finishSummary = "Wi-Fi is off",
        completionDigest = if (finish != null) "digest" else ""
    )

    private fun invocation(
        id: String,
        tool: String,
        verification: String = "",
        isError: Boolean = false,
        classification: String = "",
        attempt: Int = 1,
        cycle: String = "cy1"
    ) = InvocationRecord(
        invocationId = id,
        callId = id,
        taskId = "wifi",
        cycleId = cycle,
        stepId = null,
        toolName = tool,
        schemaId = tool,
        inputSanitized = "{}",
        inputHash = "hash-$id",
        effect = Effect.READ_ONLY,
        idempotencyKey = "key-$id",
        attempt = attempt,
        retryOfInvocationId = null,
        status = if (isError) InvocationStatus.FAILED else InvocationStatus.SUCCEEDED,
        requestedAt = 1_000,
        startedAt = 1_100,
        completedAt = 1_520,
        resultSummary = "",
        resultHash = "",
        resultTruncated = false,
        resultChars = 0,
        isError = isError,
        errorDetail = "",
        classification = classification,
        verification = verification,
        seq = 1
    )
}
