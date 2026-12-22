package com.omnidev.workspace.data.autopilot

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import com.omnidev.workspace.data.background.BackgroundChatRun
import com.omnidev.workspace.domain.autopilot.NotificationLabelPolicy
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
            eventLine = eventLine(packageName, conversationLabel),
            // A preview: an app-wide grant is decided here, and a grant bound to one conversation is
            // decided when the run finishes, against that conversation's digest.
            replyDecision = when {
                state.instruction.isNullOrBlank() -> ReplyGate.Decision.NoInstruction
                ReplyGate.appWideGrant(state.instruction, packageName) -> ReplyGate.Decision.Allowed
                else -> ReplyGate.Decision.NotCovered
            },
        )
    }

    /**
     * What woke the run, in the identifiers the watch already holds: the app, the conversation and,
     * when the notification names someone different, the sender. Message text is never part of it.
     */
    internal fun eventLine(packageName: String, conversationLabel: String?, senderLabel: String? = null): String {
        val conversation = NotificationLabelPolicy.sanitize(conversationLabel)
        val sender = NotificationLabelPolicy.sanitize(senderLabel)
        return buildString {
            append("New notification from ").append(packageName)
            if (conversation != null) append(", conversation \"").append(conversation).append('"')
            if (sender != null && sender != conversation) append(", from ").append(sender)
        }
    }

    /**
     * The reply decision for a finished run, matched on the conversation's digest.
     *
     * A name that resolves to exactly one known conversation binds that conversation, so a later
     * rename keeps the grant. A name shared by two chats is never resolved by guessing.
     */
    suspend fun authorizeReply(
        context: Context,
        armedAtMs: Long,
        effect: WakeReplyEffect,
    ): WakeReplyPermit? {
        val controlFlow = AutopilotControl.state(context)
        val control = controlFlow.value
        if (!isSameReplyArm(control, armedAtMs) || !effect.isValid() ||
            !NotificationAutopilot.isWatchingReply(effect.recipient)) return null
        val known = AutopilotConversations.read(context).map {
            ReplyGate.Conversation(
                digest = it.digest,
                label = it.label,
                granted = it.granted,
                grantLabel = it.grantLabel,
            )
        }
        val recipient = effect.recipient
        val resolution = ReplyGate.resolve(control.instruction, recipient.packageName, recipient.conversationDigest, known)
        if (!isSameReplyArm(controlFlow.value, armedAtMs) || !NotificationAutopilot.isWatchingReply(recipient)) return null
        resolution.bind?.let { bind -> AutopilotConversations.grant(context, bind.digest, bind.label) }
        if (!isSameReplyArm(controlFlow.value, armedAtMs) || !NotificationAutopilot.isWatchingReply(recipient)) return null
        return WakeReplyPermit.bind(resolution.decision, effect)
    }

    internal fun isSameReplyArm(control: AutopilotControlState, armedAtMs: Long): Boolean =
        armedAtMs > 0 && control.enabled && control.armedAtMs == armedAtMs && !control.armedTaskPrompt.isNullOrBlank()

    suspend fun startBatch(
        context: Context,
        taskPrompt: String,
        events: List<NotificationWakeEvent>,
        armedAtMs: Long,
    ): String? {
        val event = events.first()
        val decision = BuildRepairTrigger.decide(taskPrompt)
        if (decision is BuildRepairTrigger.Decision.Repair) {
            val token = startRepair(context, decision) ?: return null
            AutopilotRunHistory.start(context, token, event.packageName, event.conversationLabel, event.lateByMs)
            return token
        }
        val token = HeadlessRunStarter.startWakeBatch(context, taskPrompt, events) { token ->
            // Freeze the reply destination before the worker can finish. If this write fails,
            // the wake can still produce its local result, but it cannot reply.
            runCatching {
                runEventStore(context).put(token, AutopilotRunEvent(
                    packageName = event.packageName,
                    conversationDigest = event.conversationDigest,
                    createdAtMs = event.timestampMs,
                    senderLabel = event.senderLabel,
                    conversationLabel = event.conversationLabel,
                    armedAtMs = armedAtMs,
                ))
            }
            AutopilotRunHistory.start(context, token, event.packageName, event.conversationLabel, event.lateByMs)
        } ?: return null
        runCatching {
            AutopilotControl.recordRun(context, token, BackgroundChatRun.STATE_RUNNING, System.currentTimeMillis())
        }
        runCatching {
            // The rung this device grants and the awake hold it could take, recorded with the run so a
            // dead run leaves both behind.
            val lease = com.omnidev.workspace.data.admin.DeviceCapabilityLadder.probe(context)
            val store = capabilityStore(context)
            store.recordStart(token, lease)
            val hold = com.omnidev.workspace.data.admin.unattendedAwakeHold(context, lease).begin(token)
            if (decision is BuildRepairTrigger.Decision.Skipped) {
                // A repair was asked for without a directory: today's behaviour, and the reason recorded.
                store.recordRepair(token, "skipped", decision.reason)
            }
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
        runCatching {
            AutopilotControl.recordRun(context, token, BackgroundChatRun.STATE_RUNNING, System.currentTimeMillis())
        }
        if (!BuildRepairWorker.enqueue(context, token, decision.directory)) {
            store.recordRepairOutcome(token, "failed: the repair run could not be scheduled", "")
            return null
        }
        return token
    }

    /** How long a repair with no recorded outcome is still treated as running. */
    private const val REPAIR_MAX_AGE_MS = 30 * 60 * 1000L
    private const val REPAIR_RECHECK_MS = 60 * 1000L
    internal const val REPAIR_TOKEN_PREFIX = "repair-"

    /**
     * How long to wait before looking at a repair run again, or null when [token] is not a repair
     * run still in progress. The notification queue uses this so a wake that arrives mid-repair
     * stays owed instead of being dropped or starting a second run.
     */
    internal fun repairRecheckDelayMs(context: Context, token: String, nowMs: Long): Long? {
        if (!token.startsWith(REPAIR_TOKEN_PREFIX)) return null
        return if (capabilityStore(context).repairRunning(token, nowMs, REPAIR_MAX_AGE_MS)) REPAIR_RECHECK_MS else null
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
