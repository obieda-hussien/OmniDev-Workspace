package com.omnidev.workspace.data.autopilot

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import com.omnidev.workspace.data.background.BackgroundChatRun
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException

internal sealed interface WakeRunPlan {
    data object NotEnabled : WakeRunPlan
    data object NoArmedTask : WakeRunPlan
    data object TooSoon : WakeRunPlan
    data class Start(
        val taskPrompt: String,
        val eventLine: String,
        val replyDecision: ReplyGate.Decision,
    ) : WakeRunPlan
}

internal object AutopilotWakeRun {
    private const val COALESCE_MS = 120_000L
    // Progress and recovery attempts refresh updatedAtMs in the background task store.
    internal const val INACTIVITY_LIMIT_MS = 90_000L
    // A recheck lands just after the window closes, so the answer is already decided when it runs.
    internal const val RECHECK_GRACE_MS = 5_000L
    private const val RUN_EVENT_FILE_NAME = "omni-autopilot-run-events-v1.json"

    internal fun isInactive(updatedAtMs: Long, nowMs: Long): Boolean =
        nowMs - updatedAtMs >= INACTIVITY_LIMIT_MS

    /** How long a presumed-live run may stay quiet before the queue looks at it again. */
    internal fun recheckDelayMs(updatedAtMs: Long, nowMs: Long): Long =
        (INACTIVITY_LIMIT_MS - (nowMs - updatedAtMs)).coerceAtLeast(0L) + RECHECK_GRACE_MS

    /** Wall-clock start of this process, so a run recorded before it cannot still be running here. */
    internal fun processStartedAtMs(): Long =
        System.currentTimeMillis() - (SystemClock.uptimeMillis() - Process.getStartUptimeMillis())

    /**
     * A wake run that predates this process died with the old one, even if it looks recent: a
     * notification run is never resumed across a restart, its backlog drains into a fresh run.
     * A run this process started is only interrupted once it stops recording activity.
     */
    internal fun resolveActiveRun(
        run: BackgroundChatRun?,
        nowMs: Long,
        processStartedAtMs: Long,
        failInterrupted: (BackgroundChatRun) -> BackgroundChatRun?,
        failInactive: (BackgroundChatRun) -> BackgroundChatRun?,
    ): BackgroundChatRun? {
        if (run == null || run.isTerminal) return run
        if (run.updatedAtMs < processStartedAtMs) return failInterrupted(run)
        if (!isInactive(run.updatedAtMs, nowMs)) return run
        return failInactive(run)
    }

    fun plan(
        state: AutopilotControlState,
        packageName: String,
        conversationLabel: String?,
        nowMs: Long,
    ): WakeRunPlan {
        if (!state.enabled) return WakeRunPlan.NotEnabled
        val taskPrompt = state.armedTaskPrompt
        if (taskPrompt.isNullOrBlank()) return WakeRunPlan.NoArmedTask
        if (state.lastRunAtMs > 0 && (nowMs < state.lastRunAtMs || nowMs - state.lastRunAtMs < COALESCE_MS)) {
            return WakeRunPlan.TooSoon
        }
        return WakeRunPlan.Start(
            taskPrompt = taskPrompt,
            eventLine = "New notification from $packageName",
            replyDecision = ReplyGate.decide(state.instruction, packageName, conversationLabel),
        )
    }

    fun replyDecision(control: AutopilotControlState, packageName: String, text: String?): ReplyGate.Decision? {
        if (!control.enabled) return null
        if (text.isNullOrBlank()) return null
        return ReplyGate.decide(control.instruction, packageName, conversationLabel = null)
    }

    suspend fun startBatch(
        context: Context,
        taskPrompt: String,
        events: List<NotificationWakeEvent>,
    ): String? {
        val event = events.first()
        val decision = BuildRepairTrigger.decide(taskPrompt)
        if (decision is BuildRepairTrigger.Decision.Repair) {
            return startRepair(context, decision)
        }
        val token = HeadlessRunStarter.startWakeBatch(context, taskPrompt, events) ?: return null
        try {
            runEventStore(context).put(
                token,
                AutopilotRunEvent(
                    packageName = event.packageName,
                    conversationDigest = event.conversationDigest,
                    createdAtMs = System.currentTimeMillis(),
                ),
            )
        } catch (_: Exception) {
            // The run is already started; a missing reply mapping must not fail the wake.
        }
        runCatching {
            AutopilotControl.recordRun(context, token, BackgroundChatRun.STATE_RUNNING, System.currentTimeMillis())
        }
        if (decision is BuildRepairTrigger.Decision.Skipped) {
            runCatching {
                // A repair was asked for without a directory: the run keeps today's behaviour and says why.
                capabilityStore(context).recordRepair(token, "skipped", decision.reason)
            }
        }
        runCatching {
            // The rung this device grants and the awake hold it could take, recorded with the run so a
            // dead run leaves both behind.
            val lease = com.omnidev.workspace.data.admin.DeviceCapabilityLadder.probe(context)
            val store = capabilityStore(context)
            store.recordStart(token, lease)
            val hold = com.omnidev.workspace.data.admin.unattendedAwakeHold(context, lease).begin(token)
            store.recordAwake(
                token,
                when (hold) {
                    is com.omnidev.workspace.data.admin.AwakeHold.Holding -> "holding_awake:${hold.previousValue}"
                    is com.omnidev.workspace.data.admin.AwakeHold.NotAvailable -> hold.reason
                }
            )
        }
        return token
    }

    /**
     * The build repair path: the loop is the run, not a step in a chat turn, because a tool call is
     * capped at sixty seconds. The trigger and the directory are recorded before any work starts,
     * so a run that dies still leaves what it was asked to do.
     */
    private suspend fun startRepair(context: Context, decision: BuildRepairTrigger.Decision.Repair): String? {
        val token = "repair-" + System.currentTimeMillis().toString(36)
        val store = capabilityStore(context)
        val lease = com.omnidev.workspace.data.admin.DeviceCapabilityLadder.probe(context)
        store.recordStart(token, lease)
        store.recordAwake(token, "not_applicable: repair run")
        store.recordRepair(token, decision.phrase, decision.directory)
        if (!BuildRepairWorker.enqueue(context, token, decision.directory)) {
            store.recordRepairOutcome(token, "failed: the repair run could not be scheduled", "")
            return null
        }
        return token
    }

    private const val CAPABILITY_FILE_NAME = "omni-autopilot-run-capabilities-v1.json"

    /** Which capability rung each unattended run used, kept beside the run-event snapshot. */
    internal fun capabilityStore(context: Context): com.omnidev.workspace.data.admin.RunCapabilityStore {
        check(!context.isDeviceProtectedStorage) { "Autopilot needs credential-protected storage" }
        val file = AtomicFile(File(context.noBackupFilesDir, CAPABILITY_FILE_NAME))
        return com.omnidev.workspace.data.admin.RunCapabilityStore(
            readSnapshot = {
                try {
                    file.readFully().toString(Charsets.UTF_8)
                } catch (_: FileNotFoundException) {
                    null
                } catch (_: IOException) {
                    null
                }
            },
            writeSnapshot = { payload -> persist(file, payload) }
        )
    }

    internal fun runEventStore(context: Context): AutopilotRunEventStore {
        check(!context.isDeviceProtectedStorage) { "Autopilot needs credential-protected storage" }
        val file = AtomicFile(File(context.noBackupFilesDir, RUN_EVENT_FILE_NAME))
        return AutopilotRunEventStore(
            readSnapshot = {
                try {
                    file.readFully().toString(Charsets.UTF_8)
                } catch (_: FileNotFoundException) {
                    null
                }
            },
            writeSnapshot = { persist(file, it) },
        )
    }

    private fun persist(file: AtomicFile, record: String) {
        val expected = record.toByteArray(Charsets.UTF_8)
        val stream = file.startWrite()
        try {
            stream.write(expected)
            stream.fd.sync()
            file.finishWrite(stream)
        } catch (failure: Exception) {
            file.failWrite(stream)
            throw failure
        }
        if (!file.readFully().contentEquals(expected)) throw IOException("Autopilot run event state not committed")
    }
}
