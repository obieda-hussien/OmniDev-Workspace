package com.omnidev.workspace.data.autopilot

import android.content.Context
import com.omnidev.workspace.data.background.BackgroundChatRun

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

    suspend fun onWake(context: Context, event: NotificationWakeEvent): String? {
        val state = AutopilotControl.state(context).value
        val plan = plan(state, event.packageName, conversationLabel = null, nowMs = System.currentTimeMillis())
        if (plan !is WakeRunPlan.Start) return null
        val token = HeadlessRunStarter.start(context, null, plan.taskPrompt, plan.eventLine) ?: return null
        AutopilotControl.recordRun(context, token, BackgroundChatRun.STATE_RUNNING, System.currentTimeMillis())
        return token
    }
}
